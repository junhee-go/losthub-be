package io.github.junheego.losthub.service;

import io.github.junheego.losthub.exception.ApplicationException;
import io.github.junheego.losthub.session.SessionResolver;
import io.github.junheego.losthub.repository.ChatRoomRepository;
import io.github.junheego.losthub.repository.PostChatRepository;
import io.github.junheego.losthub.repository.UserRepository;
import io.github.junheego.losthub.support.ChatRoomFixture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.sql.Connection;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import javax.sql.DataSource;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalLong;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

class ChatRoomServiceTest {

    private ChatRoomFixture fixture;

    @BeforeEach
    void setUp() throws Exception {
        fixture = new ChatRoomFixture();
    }

    @AfterEach
    void tearDown() {
        fixture.close();
    }

    @Test
    void createsAndReusesRoomWithServerGeneratedIdentity() throws Exception {
        Instant before = Instant.now().minusSeconds(1);
        var created = fixture.service.openRoom("inquirer-session", 10);
        var reused = fixture.service.openRoom("inquirer-session", 10);

        assertTrue(created.created());
        assertFalse(reused.created());
        assertEquals(created.room(), reused.room());
        assertTrue(created.room().roomId() > 0);
        assertEquals(10, created.room().postId());
        assertEquals(1, created.room().authorId());
        assertEquals(2, created.room().inquirerId());
        assertEquals("author", created.room().authorUsername());
        assertEquals("inquirer", created.room().inquirerUsername());
        assertFalse(created.room().readOnly());
        assertFalse(Instant.parse(created.room().createdAt()).isBefore(before));
        assertFalse(Instant.parse(created.room().createdAt()).isAfter(Instant.now().plusSeconds(1)));
        assertEquals(1, fixture.roomCount());
    }

    @Test
    void reusedReadonlyRoomLoadsCurrentNamesAndPreservesMissingLegacyUser() throws Exception {
        long roomId = fixture.service.openRoom("inquirer-session", 10).room().roomId();
        fixture.execute("UPDATE users SET username = '새이름' WHERE id = 1");
        fixture.execute("DELETE FROM users WHERE id = 2");
        fixture.execute("UPDATE posts SET status = 'COMPLETED' WHERE id = 10");
        var room = fixture.service.openRoom("inquirer-session", 10).room();
        assertEquals(roomId, room.roomId());
        assertEquals("새이름", room.authorUsername());
        assertNull(room.inquirerUsername());
        assertTrue(room.readOnly());
    }

    @Test
    void usernameLookupFailureRollsBackNewRoom() throws Exception {
        fixture.execute("DROP TABLE users");
        assertThrows(SQLException.class, () -> fixture.service.openRoom("inquirer-session", 10));
        assertEquals(0, fixture.roomCount());
        assertEquals(0, fixture.dataSource.getHikariPoolMXBean().getActiveConnections());
    }

    @Test
    void separatesRoomsByPostAndAuthenticatedInquirer() throws Exception {
        var first = fixture.service.openRoom("inquirer-session", 10);
        var otherUser = fixture.service.openRoom("other-session", 10);
        var otherPost = fixture.service.openRoom("inquirer-session", 20);

        assertNotEquals(first.room().roomId(), otherUser.room().roomId());
        assertNotEquals(first.room().roomId(), otherPost.room().roomId());
        assertEquals(3, fixture.roomCount());
    }

    @Test
    void rejectsMissingInvalidExpiredAndLoggedOutSessions() throws Exception {
        for (String session : new String[]{null, "", " ", "expired-session", "logged-out-session", "1 OR 1=1"}) {
            assertReason(ApplicationException.Reason.UNAUTHORIZED, session, 10);
        }
        assertEquals(0, fixture.roomCount());
    }

    @Test
    void unavailableAuthenticationFailsClosed() throws Exception {
        ChatRoomService service = fixture.serviceWith(SessionResolver.unavailable());
        ApplicationException failure = assertThrows(ApplicationException.class,
                () -> service.openRoom("any-session", 10));
        assertEquals(ApplicationException.Reason.AUTHENTICATION_UNAVAILABLE, failure.reason());
        assertEquals(0, fixture.roomCount());
    }

    @Test
    void rejectsInvalidPostMissingPostAndSelfInquiry() throws Exception {
        assertReason(ApplicationException.Reason.INVALID_REQUEST, "inquirer-session", 0);
        assertReason(ApplicationException.Reason.INVALID_REQUEST, "inquirer-session", -1);
        assertReason(ApplicationException.Reason.POST_NOT_FOUND, "inquirer-session", 999);
        assertReason(ApplicationException.Reason.SELF_CHAT_NOT_ALLOWED, "author-session", 10);
        assertEquals(0, fixture.roomCount());
        assertTrue(fixture.service.openRoom("inquirer-session", 10).created());
    }

    @Test
    void blocksNewRoomsForCompletedDeletedAndUnrecognizedPostStates() throws Exception {
        fixture.execute("UPDATE posts SET status = 'COMPLETED' WHERE id = 10");
        assertReason(ApplicationException.Reason.POST_NOT_ACTIVE, "inquirer-session", 10);
        fixture.execute("UPDATE posts SET status = 'ACTIVE', deleted_at = CURRENT_TIMESTAMP WHERE id = 10");
        assertReason(ApplicationException.Reason.POST_NOT_ACTIVE, "inquirer-session", 10);
        fixture.execute("UPDATE posts SET status = 'UNKNOWN', deleted_at = NULL WHERE id = 10");
        assertReason(ApplicationException.Reason.POST_NOT_ACTIVE, "inquirer-session", 10);
        assertEquals(0, fixture.roomCount());
    }

    @Test
    void reusesCompletedAndDeletedRoomAsReadOnlyOnlyForItsInquirer() throws Exception {
        long roomId = fixture.service.openRoom("inquirer-session", 10).room().roomId();
        fixture.execute("UPDATE posts SET status = 'COMPLETED' WHERE id = 10");
        var completed = fixture.service.openRoom("inquirer-session", 10);
        assertEquals(roomId, completed.room().roomId());
        assertFalse(completed.created());
        assertTrue(completed.room().readOnly());
        assertReason(ApplicationException.Reason.POST_NOT_ACTIVE, "other-session", 10);

        fixture.execute("UPDATE posts SET deleted_at = CURRENT_TIMESTAMP WHERE id = 10");
        var deleted = fixture.service.openRoom("inquirer-session", 10);
        assertEquals(roomId, deleted.room().roomId());
        assertTrue(deleted.room().readOnly());
        assertReason(ApplicationException.Reason.SELF_CHAT_NOT_ALLOWED, "author-session", 10);
        assertEquals(1, fixture.roomCount());
    }

    @Test
    void concurrentRequestsCreateExactlyOneRoom() throws Exception {
        var executor = Executors.newFixedThreadPool(12);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger creations = new AtomicInteger();
        try {
            List<Callable<Long>> requests = new ArrayList<>();
            for (int index = 0; index < 12; index++) {
                requests.add(() -> {
                    assertTrue(start.await(10, TimeUnit.SECONDS));
                    var result = fixture.service.openRoom("inquirer-session", 10);
                    if (result.created()) {
                        creations.incrementAndGet();
                    }
                    return result.room().roomId();
                });
            }
            var futures = requests.stream().map(executor::submit).toList();
            start.countDown();
            long expectedId = futures.get(0).get(15, TimeUnit.SECONDS);
            for (var future : futures) {
                assertEquals(expectedId, future.get(15, TimeUnit.SECONDS));
            }
            assertEquals(1, creations.get());
            assertEquals(1, fixture.roomCount());
        } finally {
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));
        }
    }

    @Test
    void databaseUniqueConstraintAlsoRejectsDirectDuplicateInsert() throws Exception {
        fixture.service.openRoom("inquirer-session", 10);
        assertThrows(SQLException.class,
                () -> fixture.execute("INSERT INTO chat_rooms (post_id, inquirer_id) VALUES (10, 2)"));
        assertEquals(1, fixture.roomCount());
    }

    @Test
    void databaseFailureDoesNotReturnSuccessAndReleasesConnectionAndLock() throws Exception {
        fixture.execute("ALTER TABLE chat_rooms ADD CONSTRAINT forced_failure CHECK (inquirer_id <> 2)");
        assertThrows(SQLException.class, () -> fixture.service.openRoom("inquirer-session", 10));
        assertEquals(0, fixture.roomCount());
        assertEquals(0, fixture.dataSource.getHikariPoolMXBean().getActiveConnections());

        fixture.execute("ALTER TABLE chat_rooms DROP CONSTRAINT forced_failure");
        assertTrue(fixture.service.openRoom("inquirer-session", 10).created());
    }

    @Test
    void commitFailureRollsBackInsertedRoomAndNeverReturnsSuccess() throws Exception {
        AtomicBoolean rolledBack = new AtomicBoolean();
        DataSource failingDataSource = (DataSource) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[]{DataSource.class}, (proxy, method, arguments) -> {
                    try {
                        Object result = method.invoke(fixture.dataSource, arguments);
                        if (result instanceof Connection connection) {
                            return Proxy.newProxyInstance(getClass().getClassLoader(),
                                    new Class<?>[]{Connection.class}, (connectionProxy, connectionMethod, connectionArguments) -> {
                                        if (connectionMethod.getName().equals("commit")) {
                                            throw new SQLException("forced commit failure");
                                        }
                                        if (connectionMethod.getName().equals("rollback")) {
                                            rolledBack.set(true);
                                        }
                                        try {
                                            return connectionMethod.invoke(connection, connectionArguments);
                                        } catch (InvocationTargetException failure) {
                                            throw failure.getCause();
                                        }
                                    });
                        }
                        return result;
                    } catch (InvocationTargetException failure) {
                        throw failure.getCause();
                    }
                });
        var service = new ChatRoomService(failingDataSource, session -> OptionalLong.of(2),
                new PostChatRepository(), new ChatRoomRepository(), new UserRepository());

        assertThrows(SQLException.class, () -> service.openRoom("inquirer-session", 10));
        assertTrue(rolledBack.get());
        assertEquals(0, fixture.roomCount());
        assertEquals(0, fixture.dataSource.getHikariPoolMXBean().getActiveConnections());
        assertTrue(fixture.service.openRoom("inquirer-session", 10).created());
    }

    @Test
    void rechecksStateAfterConcurrentPostCompletionCommits() throws Exception {
        var executor = Executors.newSingleThreadExecutor();
        CountDownLatch requestStarted = new CountDownLatch(1);
        try (Connection completingPost = fixture.dataSource.getConnection()) {
            completingPost.setAutoCommit(false);
            try (var statement = completingPost.prepareStatement("UPDATE posts SET status = 'COMPLETED' WHERE id = 10")) {
                statement.executeUpdate();
            }
            var future = executor.submit(() -> {
                requestStarted.countDown();
                return assertThrows(ApplicationException.class,
                        () -> fixture.service.openRoom("inquirer-session", 10)).reason();
            });
            assertTrue(requestStarted.await(10, TimeUnit.SECONDS));
            completingPost.commit();

            assertEquals(ApplicationException.Reason.POST_NOT_ACTIVE, future.get(15, TimeUnit.SECONDS));
            assertEquals(0, fixture.roomCount());
        } finally {
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));
        }
    }

    private void assertReason(ApplicationException.Reason reason, String session, long postId) {
        ApplicationException failure = assertThrows(ApplicationException.class,
                () -> fixture.service.openRoom(session, postId));
        assertEquals(reason, failure.reason());
    }
}
