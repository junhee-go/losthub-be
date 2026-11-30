package io.github.junheego.losthub.service;

import io.github.junheego.losthub.exception.ApplicationException;
import io.github.junheego.losthub.support.PostImageFixture;
import org.junit.jupiter.api.Test;
import javax.sql.DataSource;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.OptionalLong;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static io.github.junheego.losthub.exception.ApplicationException.Reason.*;
import static org.junit.jupiter.api.Assertions.*;

class PostImageServiceTest {
    @Test void authorDeletesOnlySelectedImageAndReusesReleasedSlot() throws Exception {
        try (var f = new PostImageFixture()) {
            var first = f.service.upload("author", 10, "a.png", "image/png", PostImageFixture.image("png"));
            var second = f.service.upload("author", 10, "b.png", "image/png", PostImageFixture.image("png"));
            var third = f.service.upload("author", 10, "c.png", "image/png", PostImageFixture.image("png"));
            assertTrue(f.service.delete("author", 10, second.imageId()));
            assertEquals(java.util.List.of(first.imageId(), third.imageId()),
                    f.service.list("viewer", 10).stream().map(i -> i.imageId()).toList());
            reason(IMAGE_NOT_FOUND, () -> f.service.read("viewer", 10, second.imageId()));
            reason(IMAGE_NOT_FOUND, () -> f.service.delete("author", 10, second.imageId()));
            assertEquals(2, f.rows());
            assertEquals(2, f.storage.objects.size());
            f.service.upload("author", 10, "replacement.png", "image/png", PostImageFixture.image("png"));
            assertEquals(3, f.rows());
            assertEquals(3, f.storage.objects.size());
            assertEquals(0, f.rooms.dataSource.getHikariPoolMXBean().getActiveConnections());
        }
    }

    @Test void deletionRejectsInvalidSessionsOwnersStatesAndForeignImagesWithoutSideEffects() throws Exception {
        try (var f = new PostImageFixture()) {
            var image = f.service.upload("author", 10, "p.png", "image/png", PostImageFixture.image("png"));
            reason(UNAUTHORIZED, () -> f.service.delete(null, 10, image.imageId()));
            reason(POST_ACCESS_DENIED, () -> f.service.delete("viewer", 10, image.imageId()));
            reason(INVALID_REQUEST, () -> f.service.delete("author", 10, 0));
            reason(INVALID_REQUEST, () -> f.service.delete("author", 0, image.imageId()));
            reason(IMAGE_NOT_FOUND, () -> f.service.delete("author", 20, image.imageId()));
            reason(IMAGE_NOT_FOUND, () -> f.service.delete("author", 10, Long.MAX_VALUE));
            f.rooms.execute("UPDATE posts SET status='COMPLETED' WHERE id=10");
            reason(POST_NOT_ACTIVE, () -> f.service.delete("author", 10, image.imageId()));
            f.rooms.execute("UPDATE posts SET deleted_at=CURRENT_TIMESTAMP WHERE id=10");
            reason(POST_NOT_FOUND, () -> f.service.delete("author", 10, image.imageId()));
            f.service.cleanupExpired();
            assertEquals(1, f.rows());
            assertEquals(1, f.storage.objects.size());
        }
    }

    @Test void deferredDeletionIsHiddenRetainsSlotAndSurvivesRestart() throws Exception {
        try (var f = new PostImageFixture()) {
            var image = f.service.upload("author", 10, "p.png", "image/png", PostImageFixture.image("png"));
            f.service.upload("author", 10, "b.png", "image/png", PostImageFixture.image("png"));
            f.service.upload("author", 10, "c.png", "image/png", PostImageFixture.image("png"));
            f.storage.failDelete = true;
            assertFalse(f.service.delete("author", 10, image.imageId()));
            assertFalse(f.service.delete("author", 10, image.imageId()));
            assertEquals(2, f.service.list("viewer", 10).size());
            reason(IMAGE_NOT_FOUND, () -> f.service.read("viewer", 10, image.imageId()));
            reason(IMAGE_LIMIT_EXCEEDED, () -> f.service.upload("author", 10, "d.png", "image/png", PostImageFixture.image("png")));
            assertEquals(3, f.rows());
            assertEquals(3, f.storage.objects.size());
            f.storage.failDelete = false;
            // Accepted deletion remains cleanup-owned even if the post is later completed/deleted.
            f.rooms.execute("UPDATE posts SET status='COMPLETED',deleted_at=CURRENT_TIMESTAMP WHERE id=10");
            try (var restarted = new PostImageService(f.rooms.dataSource, token -> OptionalLong.of(1), f.storage)) {
                restarted.cleanupExpired();
            }
            assertEquals(2, f.rows());
            assertEquals(2, f.storage.objects.size());
        }
    }

    @Test void deletionRetryFinishesPendingCleanupAndPendingUploadsCannotBeDeleted() throws Exception {
        try (var f = new PostImageFixture()) {
            var image = f.service.upload("author", 10, "p.png", "image/png", PostImageFixture.image("png"));
            f.storage.failDelete = true;
            assertFalse(f.service.delete("author", 10, image.imageId()));
            f.storage.failDelete = false;
            assertTrue(f.service.delete("author", 10, image.imageId()));
            assertEquals(0, f.rows());
            f.rooms.execute("INSERT INTO post_images(id,post_id,slot_no,object_key,content_type,byte_size,state) "
                    + "VALUES(1000,10,1,'post-images/in-flight.png','image/png',1,'PENDING')");
            reason(IMAGE_NOT_FOUND, () -> f.service.delete("author", 10, 1000));
            assertEquals(1, f.rows());
        }
    }

    @Test void deletionCommitFailureNeverDeletesObjectBeforeDurableIntent() throws Exception {
        for (boolean alreadyCommitted : new boolean[]{false, true}) {
            try (var f = new PostImageFixture()) {
                var image = f.service.upload("author", 10, "p.png", "image/png", PostImageFixture.image("png"));
                var count = new AtomicInteger();
                var source = wrapped(f.rooms.dataSource, (connection, method) -> {
                    if (method.equals("commit") && count.incrementAndGet() == 1) {
                        if (alreadyCommitted) connection.commit();
                        throw new SQLException("Injected deletion intent commit failure");
                    }
                });
                try (var service = new PostImageService(source, token -> OptionalLong.of(1), f.storage)) {
                    assertThrows(SQLException.class, () -> service.delete("author", 10, image.imageId()));
                }
                assertEquals(1, f.storage.objects.size());
                assertEquals(alreadyCommitted ? 0 : 1, f.service.list("viewer", 10).size());
                f.service.cleanupExpired();
                assertEquals(alreadyCommitted ? 0 : 1, f.rows());
                assertEquals(alreadyCommitted ? 0 : 1, f.storage.objects.size());
                assertEquals(0, f.rooms.dataSource.getHikariPoolMXBean().getActiveConnections());
            }
        }
    }

    @Test void metadataDeleteFailureAfterObjectRemovalRemainsRetryable() throws Exception {
        try (var f = new PostImageFixture()) {
            var image = f.service.upload("author", 10, "p.png", "image/png", PostImageFixture.image("png"));
            var commits = new AtomicInteger();
            var source = wrapped(f.rooms.dataSource, (connection, method) -> {
                if (method.equals("commit")) commits.incrementAndGet();
                if (method.equals("prepareStatement") && commits.get() >= 2) {
                    throw new SQLException("Injected metadata deletion failure");
                }
            });
            try (var service = new PostImageService(source, token -> OptionalLong.of(1), f.storage)) {
                assertFalse(service.delete("author", 10, image.imageId()));
            }
            assertEquals(1, f.rows());
            assertTrue(f.storage.objects.isEmpty());
            assertTrue(f.service.list("viewer", 10).isEmpty());
            f.service.cleanupExpired();
            assertEquals(0, f.rows());
            assertEquals(0, f.rooms.dataSource.getHikariPoolMXBean().getActiveConnections());
        }
    }

    @Test void acceptedDeletionFinishesEvenWhenPostCompletesBeforePhysicalCleanup() throws Exception {
        try (var f = new PostImageFixture()) {
            var image = f.service.upload("author", 10, "p.png", "image/png", PostImageFixture.image("png"));
            var commits = new AtomicInteger();
            var source = wrapped(f.rooms.dataSource, (connection, method) -> {
                if (method.equals("commit") && commits.incrementAndGet() == 1) {
                    connection.commit();
                    f.rooms.execute("UPDATE posts SET status='COMPLETED' WHERE id=10");
                }
            });
            try (var service = new PostImageService(source, token -> OptionalLong.of(1), f.storage)) {
                assertTrue(service.delete("author", 10, image.imageId()));
            }
            assertEquals(0, f.rows());
            assertTrue(f.storage.objects.isEmpty());
        }
    }

    @Test void metadataFailureAfterPutDeletesObjectAndReleasesConnection() throws Exception {
        try (var f = new PostImageFixture()) {
            f.rooms.execute("ALTER TABLE post_images ADD CONSTRAINT fail_ready CHECK(state <> 'READY')");
            assertThrows(SQLException.class, () -> f.service.upload("author", 10, "p.png", "image/png", PostImageFixture.image("png")));
            assertEquals(1, f.storage.writes.get());
            assertEquals(0, f.rows());
            assertTrue(f.storage.objects.isEmpty());
            assertEquals(0, f.rooms.dataSource.getHikariPoolMXBean().getActiveConnections());
        }
    }

    @Test void missingStorageAndExpiredSessionsFailClosedAndCleanupStops() throws Exception {
        try (var f = new PostImageFixture()) {
            var missing = new io.github.junheego.losthub.storage.ObjectStorage() {
                @Override public boolean configured() { return false; }
                @Override public void put(String key, String type, byte[] bytes) { fail("No storage calls expected"); }
                @Override public byte[] get(String key) { fail("No storage calls expected"); return null; }
                @Override public void delete(String key) { fail("No storage calls expected"); }
            };
            try (var service = new PostImageService(f.rooms.dataSource, token -> OptionalLong.of(1), missing)) {
                reason(STORAGE_UNAVAILABLE, () -> service.upload("author", 10, "p.png", "image/png", PostImageFixture.image("png")));
                service.startCleanup();
            }
            try (var service = new PostImageService(f.rooms.dataSource, io.github.junheego.losthub.session.SessionResolver.unavailable(), f.storage)) {
                reason(AUTHENTICATION_UNAVAILABLE, () -> service.list("valid-token", 10));
            }
            reason(UNAUTHORIZED, () -> f.service.read("expired", 10, 1));
            f.service.startCleanup();
            f.service.close();
            assertTrue(Thread.getAllStackTraces().keySet().stream()
                    .noneMatch(t -> t.isAlive() && t.getName().equals("post-image-cleanup")));
            assertEquals(0, f.rows());
        }
    }
    @Test void storesNormalizedImageWithoutLeakingKeysAndRestrictsUpdates() throws Exception {
        try (var f = new PostImageFixture()) {
            var result = f.service.upload("author", 10, "photo.PNG", "image/png", PostImageFixture.image("png"));
            assertTrue(result.imageId() > 0);
            assertEquals("/posts/10/images/" + result.imageId(), result.url());
            assertEquals(1, f.storage.objects.size());
            assertEquals(1, f.service.list("viewer", 10).size());
            assertEquals(result.byteSize(), f.service.read("viewer", 10, result.imageId()).bytes().length);
            reason(POST_ACCESS_DENIED, () -> f.service.upload("viewer", 10, "p.png", "image/png", PostImageFixture.image("png")));
            reason(UNAUTHORIZED, () -> f.service.list(null, 10));
            reason(IMAGE_NOT_FOUND, () -> f.service.read("author", 20, result.imageId()));
            f.rooms.execute("UPDATE posts SET status='COMPLETED' WHERE id=10");
            assertEquals(1, f.service.list("viewer", 10).size());
            reason(POST_NOT_ACTIVE, () -> f.service.upload("author", 10, "p.png", "image/png", PostImageFixture.image("png")));
            f.rooms.execute("UPDATE posts SET deleted_at=CURRENT_TIMESTAMP WHERE id=10");
            reason(POST_NOT_FOUND, () -> f.service.list("author", 10));
            reason(POST_NOT_FOUND, () -> f.service.read("author", 10, result.imageId()));
            assertEquals(1, f.rows());
        }
    }

    @Test void validatesActualFormatExtensionMimeSizeAndPixelBounds() throws Exception {
        byte[] png = PostImageFixture.image("png");
        assertEquals("image/jpeg", ImageValidator.validate("p.jpeg", "image/jpeg", PostImageFixture.image("jpeg")).contentType());
        for (String name : new String[]{"p.gif", "../p.png", "p.jpg", "p.png.exe"}) {
            reason(INVALID_IMAGE, () -> ImageValidator.validate(name, "image/png", png));
        }
        reason(INVALID_IMAGE, () -> ImageValidator.validate("p.png", "image/jpeg", png));
        reason(INVALID_IMAGE, () -> ImageValidator.validate("p.png", null, png));
        reason(INVALID_IMAGE, () -> ImageValidator.validate("p.png", "image/png", new byte[]{1, 2, 3}));
        reason(IMAGE_TOO_LARGE, () -> ImageValidator.validate("p.png", "image/png", new byte[ImageValidator.MAX_BYTES + 1]));
        byte[] enormous = png.clone();
        java.nio.ByteBuffer.wrap(enormous).putInt(16, 5000).putInt(20, 5000);
        reason(INVALID_IMAGE, () -> ImageValidator.validate("p.png", "image/png", enormous));
        byte[] appended = java.util.Arrays.copyOf(png, png.length + 100);
        var clean = ImageValidator.validate("p.png", "image/png", appended);
        assertTrue(clean.bytes().length < appended.length);
        byte[] copy = clean.bytes(); copy[0] = 0;
        assertNotEquals(0, clean.bytes()[0]);
    }

    @Test void concurrentRequestsCannotExceedThreeSlots() throws Exception {
        try (var f = new PostImageFixture()) {
            var pool = Executors.newFixedThreadPool(8);
            try {
                var jobs = new ArrayList<Callable<Boolean>>();
                for (int i = 0; i < 8; i++) jobs.add(() -> {
                    try { f.service.upload("author", 10, "p.png", "image/png", PostImageFixture.image("png")); return true; }
                    catch (ApplicationException failure) { assertEquals(IMAGE_LIMIT_EXCEEDED, failure.reason()); return false; }
                });
                int succeeded = 0;
                for (var result : pool.invokeAll(jobs)) if (result.get()) succeeded++;
                assertEquals(3, succeeded);
                assertEquals(3, f.rows());
                assertEquals(3, f.storage.objects.size());
            } finally { pool.shutdownNow(); }
        }
    }

    @Test void failedUploadIsDeletedAndFailedCleanupRemainsDurable() throws Exception {
        try (var f = new PostImageFixture()) {
            f.storage.failPut = true;
            reason(STORAGE_UNAVAILABLE, () -> f.service.upload("author", 10, "p.png", "image/png", PostImageFixture.image("png")));
            assertEquals(0, f.rows());
            assertTrue(f.storage.objects.isEmpty());
            f.storage.failDelete = true;
            reason(STORAGE_UNAVAILABLE, () -> f.service.upload("author", 10, "p.png", "image/png", PostImageFixture.image("png")));
            assertEquals(1, f.rows());
            assertTrue(f.service.list("viewer", 10).isEmpty());
            f.storage.failDelete = false;
            try (var restarted = new PostImageService(f.rooms.dataSource, token -> OptionalLong.of(1), f.storage)) {
                restarted.cleanupExpired();
            }
            assertEquals(0, f.rows());
            assertTrue(f.storage.objects.isEmpty());
        }
    }

    @Test void staleReservationsAreCleanedButReadyImagesSurvive() throws Exception {
        try (var f = new PostImageFixture()) {
            var saved = f.service.upload("author", 10, "p.png", "image/png", PostImageFixture.image("png"));
            f.rooms.execute("INSERT INTO post_images(post_id,slot_no,object_key,content_type,byte_size,state,created_at) "
                    + "VALUES(10,2,'post-images/stale.png','image/png',1,'PENDING','2020-01-01 00:00:00')");
            f.storage.objects.put("post-images/stale.png", new byte[]{1});
            f.service.cleanupExpired();
            assertEquals(1, f.rows());
            assertEquals(saved.imageId(), f.service.list("viewer", 10).get(0).imageId());
            assertEquals(1, f.storage.objects.size());
        }
    }

    @Test void commitFailuresCompensateOnlyUncommittedUploads() throws Exception {
        for (boolean alreadyCommitted : new boolean[]{false, true}) {
            try (var f = new PostImageFixture()) {
                var count = new AtomicInteger();
                var source = wrapped(f.rooms.dataSource, (connection, method) -> {
                    if (method.equals("commit") && count.incrementAndGet() == 3) {
                        if (alreadyCommitted) connection.commit();
                        throw new SQLException("Injected final commit failure");
                    }
                });
                try (var service = new PostImageService(source, token -> OptionalLong.of(1), f.storage)) {
                    assertThrows(SQLException.class, () -> service.upload("author", 10, "p.png", "image/png", PostImageFixture.image("png")));
                    assertEquals(alreadyCommitted ? 1 : 0, f.rows());
                    assertEquals(alreadyCommitted ? 1 : 0, f.storage.objects.size());
                }
                assertEquals(0, f.rooms.dataSource.getHikariPoolMXBean().getActiveConnections());
            }
        }
    }

    @Test void completionBetweenReservationAndPublishRejectsAndCleansReservation() throws Exception {
        try (var f = new PostImageFixture()) {
            var commits = new AtomicInteger();
            var source = wrapped(f.rooms.dataSource, (connection, method) -> {
                if (method.equals("commit") && commits.incrementAndGet() == 2) {
                    connection.commit();
                    f.rooms.execute("UPDATE posts SET status='COMPLETED' WHERE id=10");
                }
            });
            try (var service = new PostImageService(source, token -> OptionalLong.of(1), f.storage)) {
                reason(POST_NOT_ACTIVE, () -> service.upload("author", 10, "p.png", "image/png", PostImageFixture.image("png")));
            }
            assertEquals(0, f.rows());
            assertEquals(0, f.storage.writes.get());
        }
    }

    private DataSource wrapped(DataSource source, Before before) {
        return (DataSource) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{DataSource.class}, (p,m,a) -> {
            try {
                Object value = m.invoke(source, a);
                if (!(value instanceof Connection c)) return value;
                return Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Connection.class}, (p2,m2,a2) -> {
                    before.run(c, m2.getName());
                    try { return m2.invoke(c,a2); } catch (InvocationTargetException e) { throw e.getCause(); }
                });
            } catch (InvocationTargetException e) { throw e.getCause(); }
        });
    }
    private interface Before { void run(Connection connection, String method) throws Exception; }
    private static void reason(ApplicationException.Reason expected, org.junit.jupiter.api.function.Executable action) {
        assertEquals(expected, assertThrows(ApplicationException.class, action).reason());
    }
}
