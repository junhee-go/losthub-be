package io.github.junheego.losthub.service;

import io.github.junheego.losthub.domain.ChatPost;
import io.github.junheego.losthub.domain.ChatRoom;
import io.github.junheego.losthub.dto.ChatRoomResponse;
import io.github.junheego.losthub.exception.ApplicationException;
import io.github.junheego.losthub.repository.ChatRoomRepository;
import io.github.junheego.losthub.repository.PostChatRepository;
import io.github.junheego.losthub.session.SessionResolver;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;

import static io.github.junheego.losthub.exception.ApplicationException.Reason.*;

/**
 * 세션 인증과 게시글 상태를 확인해 문의 채팅방을 생성하거나 재사용한다.
 */
public final class ChatRoomService {

    private final DataSource dataSource;
    private final SessionResolver sessionResolver;
    private final PostChatRepository posts;
    private final ChatRoomRepository rooms;

    /**
     * 데이터베이스와 실제 로그인 시스템의 세션 조회를 사용하는 서비스를 생성한다.
     *
     * @param dataSource JDBC 연결 풀
     * @param sessionResolver 로그인 담당 코드가 제공하는 세션 검증 연결 지점
     * @param posts 게시글 상태 조회 저장소
     * @param rooms 채팅방 저장소
     */
    public ChatRoomService(DataSource dataSource, SessionResolver sessionResolver,
                           PostChatRepository posts, ChatRoomRepository rooms) {
        this.dataSource = Objects.requireNonNull(dataSource, "dataSource");
        this.sessionResolver = Objects.requireNonNull(sessionResolver, "sessionResolver");
        this.posts = Objects.requireNonNull(posts, "posts");
        this.rooms = Objects.requireNonNull(rooms, "rooms");
    }

    /**
     * 인증된 문의자의 게시글 채팅방을 반환한다.
     *
     * <p>게시글 행을 잠가 동시 생성과 상태 변경을 직렬화한다. 기존 방은 완료·삭제 후에도
     * 읽기 전용으로 반환하며, 새 방은 정상 게시글에만 생성한다. 커밋한 후에만 결과를 반환한다.</p>
     *
     * @param sessionId 서버가 발급한 비밀 세션 ID
     * @param postId 양수 게시글 ID
     * @return 새 방이면 {@code created}가 참인 결과, 기존 방이면 거짓인 결과
     * @throws ApplicationException 인증 미연결·미인증·잘못된 ID·본인 문의·게시글 없음·생성 불가 상태인 경우
     * @throws SQLException 데이터베이스 연결·조회·쓰기·커밋에 실패한 경우
     */
    public OpenResult openRoom(String sessionId, long postId) throws SQLException {
        long inquirerId = authenticate(sessionId);
        if (postId <= 0) {
            throw new ApplicationException(INVALID_REQUEST, "게시글 ID는 양수여야 합니다.");
        }

        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try {
                ChatPost post = posts.findForUpdate(connection, postId)
                        .orElseThrow(() -> new ApplicationException(POST_NOT_FOUND, "게시글을 찾을 수 없습니다."));
                if (post.authorId() == inquirerId) {
                    throw new ApplicationException(SELF_CHAT_NOT_ALLOWED, "자신의 게시글에는 문의할 수 없습니다.");
                }
                Optional<ChatRoom> existing = rooms.findForUpdate(connection, postId, inquirerId);
                ChatRoom room;
                boolean created = existing.isEmpty();
                if (existing.isPresent()) {
                    room = existing.get();
                } else {
                    if (!post.allowsNewRoom()) {
                        throw new ApplicationException(POST_NOT_ACTIVE, "완료되거나 삭제된 게시글에는 새 채팅방을 만들 수 없습니다.");
                    }
                    room = rooms.insert(connection, postId, inquirerId);
                }
                connection.commit();
                return new OpenResult(new ChatRoomResponse(
                        room.id(), room.postId(), post.authorId(), room.inquirerId(),
                        room.createdAt().toString(), !post.allowsNewRoom()
                ), created);
            } catch (SQLException | RuntimeException failure) {
                try {
                    connection.rollback();
                } catch (SQLException rollbackFailure) {
                    failure.addSuppressed(rollbackFailure);
                }
                throw failure;
            }
        }
    }

    private long authenticate(String sessionId) {
        if (sessionId == null || !sessionId.matches("[A-Za-z0-9._~+/-]{1,512}={0,2}")) {
            throw new ApplicationException(UNAUTHORIZED, "유효한 로그인 세션이 필요합니다.");
        }
        OptionalLong userId = sessionResolver.resolveUserId(sessionId);
        if (userId.isEmpty() || userId.getAsLong() <= 0) {
            throw new ApplicationException(UNAUTHORIZED, "유효한 로그인 세션이 필요합니다.");
        }
        return userId.getAsLong();
    }

    /**
     * 채팅방과 신규 생성 여부를 묶은 결과다.
     *
     * @param room 채팅방 응답 값
     * @param created 새 채팅방을 생성했으면 {@code true}
     */
    public record OpenResult(ChatRoomResponse room, boolean created) {
    }
}
