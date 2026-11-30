package io.github.junheego.losthub.service;

import io.github.junheego.losthub.domain.ChatPost;
import io.github.junheego.losthub.domain.PostImage;
import io.github.junheego.losthub.dto.PostImageResponse;
import io.github.junheego.losthub.exception.ApplicationException;
import io.github.junheego.losthub.repository.PostChatRepository;
import io.github.junheego.losthub.repository.PostImageRepository;
import io.github.junheego.losthub.session.SessionResolver;
import io.github.junheego.losthub.storage.ObjectStorage;

import javax.sql.DataSource;
import java.io.IOException;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import static io.github.junheego.losthub.exception.ApplicationException.Reason.*;

/** 작성자 검증·이미지 슬롯·비공개 저장 및 실패 업로드의 지속 가능한 정리를 조정한다. */
public final class PostImageService implements AutoCloseable {
    private final DataSource source;
    private final SessionAuthenticationService authentication;
    private final ObjectStorage storage;
    private final PostChatRepository posts = new PostChatRepository();
    private final PostImageRepository images = new PostImageRepository();
    private ScheduledExecutorService cleaner;
    private boolean closed;

    /**
     * 이미지 서비스를 구성한다. 생성만으로 외부 접속이나 정리 스레드를 시작하지 않는다.
     * @param source JDBC 풀
     * @param sessions 서버 세션 검증기
     * @param storage 비공개 객체 저장소
     */
    public PostImageService(DataSource source, SessionResolver sessions, ObjectStorage storage) {
        this.source = Objects.requireNonNull(source, "source");
        this.authentication = new SessionAuthenticationService(sessions);
        this.storage = Objects.requireNonNull(storage, "storage");
    }

    /**
     * 큰 본문을 읽기 전에 작성자와 게시글 변경 가능 여부를 검사한다.
     * @param sessionId 비밀 서버 세션
     * @param postId 양수 게시글 ID
     * @throws SQLException DB 오류 시
     * @throws ApplicationException 인증·작성자·상태 검사 실패 시
     */
    public void authorizeUpload(String sessionId, long postId) throws SQLException {
        long user = authentication.requireUserId(sessionId);
        transaction(c -> { writable(c, postId, user); return null; });
        if (!storage.configured()) throw unavailable();
    }

    /**
     * 한 이미지를 검증하고 게시글당 세 개의 슬롯 중 하나에 저장한다.
     *
     * <p>PENDING 예약을 먼저 커밋한다. 저장 시에는 게시글·이미지 잠금을 잡고 제한 시간 있는
     * 객체 쓰기를 수행해 완료·삭제·정리 작업과 충돌을 막는다. READY 커밋 후에만 성공을 반환한다.
     * 실패한 PENDING은 DELETING으로 전환해 객체 삭제를 재시도한다. 커밋 결과가 불명확할 때
     * 이미 READY인 객체는 보상 삭제하지 않는다.</p>
     * @param sessionId 비밀 서버 세션
     * @param postId 게시글 ID
     * @param filename 확장자를 포함한 파일명
     * @param contentType 요청 MIME 유형
     * @param bytes 최대 5 MiB의 본문
     * @return 내부 키가 없는 이미지 정보
     * @throws SQLException 메타데이터 처리 실패 시
     * @throws ApplicationException 권한·형식·수량·상태·저장소 오류 시
     */
    public PostImageResponse upload(String sessionId, long postId, String filename, String contentType, byte[] bytes)
            throws SQLException {
        authorizeUpload(sessionId, postId);
        var data = ImageValidator.validate(filename, contentType, bytes);
        long user = authentication.requireUserId(sessionId);
        String key = "post-images/" + UUID.randomUUID() + (data.contentType().equals("image/png") ? ".png" : ".jpg");
        try {
            PostImage image = transaction(c -> {
                writable(c, postId, user);
                int slot = images.freeSlot(c, postId);
                if (slot == 0) throw new ApplicationException(IMAGE_LIMIT_EXCEEDED, "게시글당 최대 3개의 이미지만 저장할 수 있습니다.");
                return images.reserve(c, postId, slot, key, data.contentType(), data.bytes().length);
            });
            return transaction(c -> {
                long current = authentication.requireUserId(sessionId);
                writable(c, postId, current);
                if (current != user) throw new ApplicationException(UNAUTHORIZED, "세션을 다시 확인해 주세요.");
                var locked = images.find(c, image.id(), true).orElseThrow(PostImageService::unavailable);
                if (!locked.state().equals("PENDING")) throw unavailable();
                try { storage.put(key, data.contentType(), data.bytes()); }
                catch (IOException failure) { throw unavailable(); }
                images.state(c, image.id(), "READY");
                return response(image);
            });
        } catch (SQLException | RuntimeException failure) {
            try {
                PostImage pending;
                try (var c = source.getConnection()) { pending = images.findKey(c, key).orElse(null); }
                if (pending != null) cleanup(pending.id());
            } catch (Exception deferred) { System.err.println("Image cleanup deferred; stored metadata will be retried."); }
            throw failure;
        }
    }

    /**
     * 로그인 사용자에게 삭제되지 않은 게시글의 READY 이미지 목록을 반환한다.
     * @param sessionId 서버 세션
     * @param postId 게시글 ID
     * @return ID 순 이미지 목록, 완료 게시글도 조회 가능
     * @throws SQLException 조회 실패 시
     * @throws ApplicationException 미인증·없는 게시글·삭제 게시글인 경우
     */
    public List<PostImageResponse> list(String sessionId, long postId) throws SQLException {
        authentication.requireUserId(sessionId);
        return transaction(c -> {
            readable(c, postId);
            return images.list(c, postId, true).stream().map(PostImageService::response).toList();
        });
    }

    /**
     * 공개 가능한 메타데이터를 확인한 뒤 실제 이미지 바이트를 반환한다.
     * @param sessionId 서버 세션
     * @param postId 게시글 ID
     * @param imageId 이미지 ID
     * @return 검증한 MIME과 이미지 바이트
     * @throws SQLException 조회 실패 시
     * @throws ApplicationException 권한·조회·저장소 오류 시
     */
    public ImageValidator.ImageData read(String sessionId, long postId, long imageId) throws SQLException {
        authentication.requireUserId(sessionId);
        PostImage image = transaction(c -> {
            readable(c, postId);
            var row = images.find(c, imageId, false).orElseThrow(PostImageService::missingImage);
            if (row.postId() != postId || !row.state().equals("READY")) throw missingImage();
            return row;
        });
        try {
            byte[] bytes = storage.get(image.key());
            if (bytes.length != image.byteSize()) throw unavailable();
            return new ImageValidator.ImageData(image.contentType(), bytes);
        } catch (IOException failure) { throw unavailable(); }
    }

    /**
     * 작성자가 진행 중인 게시글의 기존 이미지를 삭제한다.
     *
     * <p>게시글 다음 이미지 순으로 잠근 뒤 READY를 DELETING으로 바꾸고 먼저 커밋한다.
     * 이후 목록과 신규 조회에서 숨기고 객체를 삭제한다. 객체와 메타데이터 정리가 끝나야
     * 슬롯을 반환하며, 실패하면 DELETING을 보존해 주기 정리 또는 동일 요청으로 재시도한다.
     * 진행 중 업로드인 PENDING은 삭제하지 않는다. 이미 정리된 이미지는 없는 이미지로 처리한다.</p>
     * @param sessionId 비밀 서버 세션
     * @param postId 양수 게시글 ID
     * @param imageId 해당 게시글의 양수 이미지 ID
     * @return 객체와 메타데이터 정리가 완료되면 참, 정리 대기 중이면 거짓
     * @throws SQLException 삭제 의도를 저장하기 전 DB 처리 또는 커밋 실패 시
     * @throws ApplicationException 인증·작성자·게시글 상태·이미지·저장소 설정 검사 실패 시
     */
    public boolean delete(String sessionId, long postId, long imageId) throws SQLException {
        long user = authentication.requireUserId(sessionId);
        if (imageId <= 0) throw new ApplicationException(INVALID_REQUEST, "이미지 ID는 양수여야 합니다.");
        transaction(c -> {
            writable(c, postId, user, "삭제");
            var image = images.find(c, imageId, true).orElseThrow(PostImageService::missingImage);
            if (image.postId() != postId || !(image.state().equals("READY") || image.state().equals("DELETING"))) {
                throw missingImage();
            }
            if (!storage.configured()) throw unavailable();
            images.state(c, imageId, "DELETING");
            return null;
        });
        try {
            cleanup(imageId);
            return true;
        } catch (IOException | SQLException deferred) {
            System.err.println("Image deletion deferred; stored metadata will be retried.");
            return false;
        }
    }

    /**
     * 미완료 15분 경과 예약과 업로드 보상·사용자 삭제 대기를 최대 30개씩 정리한다. READY는 삭제하지 않는다.
     * @throws SQLException 정리 대상 조회 실패 시
     */
    public void cleanupExpired() throws SQLException {
        if (!storage.configured()) return;
        List<PostImage> candidates;
        try (var c = source.getConnection()) {
            candidates = images.cleanupCandidates(c, Instant.now().minus(Duration.ofMinutes(15)));
        }
        for (var image : candidates) {
            try { cleanup(image.id()); }
            catch (Exception deferred) { System.err.println("Image cleanup deferred; stored metadata will be retried."); }
        }
    }

    private void cleanup(long id) throws SQLException, IOException {
        PostImage row = transaction(c -> {
            var current = images.find(c, id, true).orElse(null);
            if (current == null || current.state().equals("READY")) return null;
            images.state(c, id, "DELETING");
            return current;
        });
        if (row == null) return;
        storage.delete(row.key());
        try (var c = source.getConnection()) { images.removeDeleting(c, id); }
    }

    /** 구성된 저장소의 실패 정리를 서버 수명 동안 1분 간격으로 실행한다. */
    public synchronized void startCleanup() {
        if (closed || cleaner != null || !storage.configured()) return;
        cleaner = Executors.newSingleThreadScheduledExecutor(r -> new Thread(r, "post-image-cleanup"));
        cleaner.scheduleWithFixedDelay(() -> {
            try { cleanupExpired(); }
            catch (Exception failure) { System.err.println("Image cleanup scan deferred."); }
        }, 0, 1, TimeUnit.MINUTES);
    }

    /** 정리 작업을 중지하고 진행 중인 작업을 최대 35초 기다린다. 저장소와 DB는 호출자가 닫는다. */
    @Override public synchronized void close() {
        closed = true;
        if (cleaner == null) return;
        cleaner.shutdownNow();
        try { cleaner.awaitTermination(35, TimeUnit.SECONDS); }
        catch (InterruptedException failure) { Thread.currentThread().interrupt(); }
    }

    private ChatPost readable(Connection c, long id) throws SQLException {
        if (id <= 0) throw new ApplicationException(INVALID_REQUEST, "게시글 ID는 양수여야 합니다.");
        var post = posts.findForUpdate(c, id).orElseThrow(() -> new ApplicationException(POST_NOT_FOUND, "게시글을 찾을 수 없습니다."));
        if (post.deleted()) throw new ApplicationException(POST_NOT_FOUND, "게시글을 찾을 수 없습니다.");
        return post;
    }

    private void writable(Connection c, long id, long user) throws SQLException {
        writable(c, id, user, "추가");
    }

    private void writable(Connection c, long id, long user, String operation) throws SQLException {
        var post = readable(c, id);
        if (post.authorId() != user) throw new ApplicationException(POST_ACCESS_DENIED, "게시글 작성자만 이미지를 " + operation + "할 수 있습니다.");
        if (!post.allowsNewRoom()) throw new ApplicationException(POST_NOT_ACTIVE, "완료된 게시글에는 이미지를 " + operation + "할 수 없습니다.");
    }

    private <T> T transaction(Work<T> work) throws SQLException {
        try (var c = source.getConnection()) {
            c.setAutoCommit(false);
            try {
                T result = work.run(c);
                c.commit();
                return result;
            } catch (SQLException | RuntimeException failure) {
                try { c.rollback(); } catch (SQLException rollback) { failure.addSuppressed(rollback); }
                throw failure;
            }
        }
    }

    @FunctionalInterface private interface Work<T> { T run(Connection c) throws SQLException; }
    private static PostImageResponse response(PostImage image) {
        return new PostImageResponse(image.id(), image.postId(), image.contentType(), image.byteSize(),
                "/posts/" + image.postId() + "/images/" + image.id());
    }
    private static ApplicationException missingImage() { return new ApplicationException(IMAGE_NOT_FOUND, "이미지를 찾을 수 없습니다."); }
    private static ApplicationException unavailable() { return new ApplicationException(STORAGE_UNAVAILABLE, "이미지 저장소를 사용할 수 없습니다."); }
}
