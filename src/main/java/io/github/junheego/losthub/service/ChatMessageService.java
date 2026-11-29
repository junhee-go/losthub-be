package io.github.junheego.losthub.service;

import io.github.junheego.losthub.domain.ChatPost;
import io.github.junheego.losthub.domain.ChatRoom;
import io.github.junheego.losthub.dto.ChatMessageResponse;
import io.github.junheego.losthub.exception.ApplicationException;
import io.github.junheego.losthub.repository.ChatHistoryRepository;
import io.github.junheego.losthub.repository.ChatMessageRepository;
import io.github.junheego.losthub.repository.ChatRoomRepository;
import io.github.junheego.losthub.repository.PostChatRepository;
import io.github.junheego.losthub.session.SessionResolver;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Objects;

import static io.github.junheego.losthub.exception.ApplicationException.Reason.*;

/** 실시간 메시지의 세션·참여자·게시글 상태를 검증하고 커밋된 결과만 반환한다. */
public final class ChatMessageService {
    private final DataSource dataSource;
    private final SessionAuthenticationService authentication;
    private final ChatRoomRepository rooms = new ChatRoomRepository();
    private final PostChatRepository posts = new PostChatRepository();
    private final ChatMessageRepository messages = new ChatMessageRepository();
    private final ChatHistoryRepository history = new ChatHistoryRepository();

    /**
     * 기존 DB와 로그인 검증 구현을 연결한다.
     * @param dataSource JDBC 연결 풀
     * @param resolver 실제 서버 세션 검증기
     */
    public ChatMessageService(DataSource dataSource, SessionResolver resolver) {
        this.dataSource = Objects.requireNonNull(dataSource, "dataSource");
        this.authentication = new SessionAuthenticationService(resolver);
    }

    /**
     * 연결 및 실시간 전달 전에 현재 세션과 방 참여 권한을 검사한다.
     * @param sessionId 비밀 세션 ID
     * @param roomId 대상 방 ID
     * @return 인증된 참여자 ID
     * @throws ApplicationException 미인증·없는 방·참여자가 아닌 경우
     * @throws SQLException DB 조회 실패 시
     */
    public long authorize(String sessionId, long roomId) throws SQLException {
        long userId = authentication.requireUserId(sessionId);
        if (roomId <= 0) {
            throw invalid();
        }
        try (Connection connection = dataSource.getConnection()) {
            var view = history.findRoom(connection, roomId).orElseThrow(ChatMessageService::missingRoom);
            checkParticipant(userId, view.authorId(), view.room().inquirerId());
        }
        return userId;
    }

    /**
     * 인증된 참여자의 메시지를 트랜잭션으로 저장한다.
     *
     * <p>게시글 행 다음 방 행 순서로 잠가 생성·완료·삭제와 충돌을 조정한다. 같은 요청 ID와
     * 같은 본문 재시도는 기존 결과를 반환하며, 다른 본문은 거부한다. 커밋 후에만 결과를 반환한다.
     * 기존 요청 재확인은 완료·삭제 후에도 가능하지만 새 메시지는 생성하지 않는다.</p>
     * @param sessionId 비밀 세션 ID
     * @param roomId 방 ID
     * @param requestId 1~64자의 영문·숫자·밑줄·하이픈 요청 ID
     * @param content 공백뿐이지 않은 최대 4,000 유니코드 코드 포인트의 본문
     * @return 저장된 메시지 및 신규 저장 여부
     * @throws ApplicationException 인증·권한·입력·게시글 상태·요청 ID 충돌 오류 시
     * @throws SQLException 저장 또는 커밋 실패 시
     */
    public SendResult send(String sessionId, long roomId, String requestId, String content) throws SQLException {
        long senderId = authentication.requireUserId(sessionId);
        if (roomId <= 0 || requestId == null || !requestId.matches("[A-Za-z0-9_-]{1,64}")
                || content == null || content.isBlank() || content.codePointCount(0, content.length()) > 4000) {
            throw invalid();
        }
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try {
                ChatRoom initial = rooms.findById(connection, roomId, false).orElseThrow(ChatMessageService::missingRoom);
                ChatPost post = posts.findForUpdate(connection, initial.postId())
                        .orElseThrow(() -> new ApplicationException(POST_NOT_FOUND, "게시글을 찾을 수 없습니다."));
                ChatRoom room = rooms.findById(connection, roomId, true).orElseThrow(ChatMessageService::missingRoom);
                checkParticipant(senderId, post.authorId(), room.inquirerId());
                var previous = messages.findRequest(connection, roomId, senderId, requestId);
                boolean created = previous.isEmpty();
                var message = previous.orElse(null);
                if (message != null) {
                    if (!message.content().equals(content)) {
                        throw new ApplicationException(MESSAGE_REQUEST_CONFLICT, "같은 요청 ID에 다른 내용을 보낼 수 없습니다.");
                    }
                } else {
                    if (!post.allowsNewRoom()) {
                        throw new ApplicationException(POST_NOT_ACTIVE, "완료되거나 삭제된 게시글에는 메시지를 보낼 수 없습니다.");
                    }
                    message = messages.insert(connection, roomId, senderId, requestId, content);
                }
                var response = new ChatMessageResponse(message.id(), message.roomId(), message.senderId(),
                        message.content(), message.createdAt().toString());
                connection.commit();
                return new SendResult(response, created);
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

    private static void checkParticipant(long userId, long authorId, long inquirerId) {
        if (userId != authorId && userId != inquirerId) {
            throw new ApplicationException(CHAT_ROOM_ACCESS_DENIED, "참여한 채팅방만 이용할 수 있습니다.");
        }
    }

    private static ApplicationException missingRoom() {
        return new ApplicationException(CHAT_ROOM_NOT_FOUND, "채팅방을 찾을 수 없습니다.");
    }

    private static ApplicationException invalid() {
        return new ApplicationException(INVALID_REQUEST, "방 ID, 요청 ID 또는 메시지 내용이 올바르지 않습니다.");
    }

    /**
     * 커밋된 메시지 처리 결과다.
     * @param message 서버 ID와 생성 시각을 담은 메시지
     * @param created 이번 요청에서 새로 저장했으면 참
     */
    public record SendResult(ChatMessageResponse message, boolean created) {
    }
}
