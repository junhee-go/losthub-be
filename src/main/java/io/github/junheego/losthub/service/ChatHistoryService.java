package io.github.junheego.losthub.service;

import io.github.junheego.losthub.domain.ChatMessage;
import io.github.junheego.losthub.domain.ChatRoomOverview;
import io.github.junheego.losthub.dto.ChatMessagePageResponse;
import io.github.junheego.losthub.dto.ChatMessageResponse;
import io.github.junheego.losthub.dto.ChatRoomPageResponse;
import io.github.junheego.losthub.dto.ChatRoomResponse;
import io.github.junheego.losthub.dto.ChatRoomSummaryResponse;
import io.github.junheego.losthub.exception.ApplicationException;
import io.github.junheego.losthub.repository.ChatHistoryRepository;
import io.github.junheego.losthub.session.SessionResolver;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Objects;

/** 인증과 참여 권한을 확인해 채팅방 목록과 기존 메시지 페이지를 제공한다. */
public final class ChatHistoryService {

    private final DataSource dataSource;
    private final SessionAuthenticationService authentication;
    private final ChatHistoryRepository repository;

    /**
     * 기존 서버 세션과 JDBC 저장소를 사용하는 조회 서비스를 생성한다.
     *
     * @param dataSource 연결 풀
     * @param sessionResolver 실제 로그인 시스템의 세션 검증 구현
     * @param repository 채팅 내역 조회 저장소
     */
    public ChatHistoryService(DataSource dataSource, SessionResolver sessionResolver, ChatHistoryRepository repository) {
        this.dataSource = Objects.requireNonNull(dataSource, "dataSource");
        this.authentication = new SessionAuthenticationService(sessionResolver);
        this.repository = Objects.requireNonNull(repository, "repository");
    }

    /**
     * 작성자 또는 문의자로 참여한 방만 ID 내림차순 페이지로 조회한다.
     *
     * @param sessionId 비밀 서버 세션 ID
     * @param beforeRoomId 배타적 방 ID 커서, 첫 페이지면 {@code null}
     * @param limit 페이지 크기로 1부터 100까지
     * @return 방 목록과 마지막 메시지 및 다음 페이지 정보
     * @throws ApplicationException 인증 실패 또는 페이지 값이 잘못된 경우
     * @throws SQLException DB 조회 실패 시
     */
    public ChatRoomPageResponse listRooms(String sessionId, Long beforeRoomId, int limit) throws SQLException {
        long userId = authentication.requireUserId(sessionId);
        validatePage(beforeRoomId, limit);
        try (Connection connection = dataSource.getConnection()) {
            var found = repository.findRooms(connection, userId, beforeRoomId, limit + 1);
            boolean hasMore = found.size() > limit;
            var page = found.stream().limit(limit).map(view -> new ChatRoomSummaryResponse(
                    roomResponse(view), messageResponse(view.lastMessage())
            )).toList();
            Long next = hasMore ? page.get(page.size() - 1).room().roomId() : null;
            return new ChatRoomPageResponse(page, next, hasMore);
        }
    }

    /**
     * 참여자만 기존 메시지를 조회한다. 완료·삭제된 게시글의 방도 기록을 보존해 반환한다.
     *
     * <p>권한 검사와 메시지 조회는 같은 repeatable-read 트랜잭션에서 수행한다.
     * 조회는 읽음 상태를 변경하지 않으며, 다른 방의 메시지를 포함하지 않는다.</p>
     *
     * @param sessionId 비밀 서버 세션 ID
     * @param roomId 양수 채팅방 ID
     * @param beforeMessageId 배타적 메시지 ID 커서, 첫 페이지면 {@code null}
     * @param limit 페이지 크기로 1부터 100까지
     * @return 최신 ID 내림차순 메시지와 다음 커서 및 읽기 전용 상태
     * @throws ApplicationException 미인증·잘못된 입력·없는 방·참여자가 아닌 경우
     * @throws SQLException DB 연결·조회·트랜잭션 처리 실패 시
     */
    public ChatMessagePageResponse listMessages(String sessionId, long roomId, Long beforeMessageId, int limit)
            throws SQLException {
        long userId = authentication.requireUserId(sessionId);
        validatePage(beforeMessageId, limit);
        if (roomId <= 0) {
            throw invalidPage();
        }
        try (Connection connection = dataSource.getConnection()) {
            connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            connection.setAutoCommit(false);
            try {
                ChatRoomOverview room = repository.findRoom(connection, roomId).orElseThrow(() ->
                        new ApplicationException(ApplicationException.Reason.CHAT_ROOM_NOT_FOUND,
                                "채팅방을 찾을 수 없습니다."));
                if (room.authorId() != userId && room.room().inquirerId() != userId) {
                    throw new ApplicationException(ApplicationException.Reason.CHAT_ROOM_ACCESS_DENIED,
                            "참여한 채팅방만 조회할 수 있습니다.");
                }
                var found = repository.findMessages(connection, roomId, beforeMessageId, limit + 1);
                boolean hasMore = found.size() > limit;
                var messages = found.stream().limit(limit).map(ChatHistoryService::messageResponse).toList();
                Long next = hasMore ? messages.get(messages.size() - 1).messageId() : null;
                var response = new ChatMessagePageResponse(messages, next, hasMore, room.readOnly());
                connection.commit();
                return response;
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

    private static void validatePage(Long cursor, int limit) {
        if (limit < 1 || limit > 100 || (cursor != null && cursor <= 0)) {
            throw invalidPage();
        }
    }

    private static ApplicationException invalidPage() {
        return new ApplicationException(ApplicationException.Reason.INVALID_REQUEST,
                "ID는 양수여야 하고 limit은 1부터 100까지여야 합니다.");
    }

    private static ChatRoomResponse roomResponse(ChatRoomOverview view) {
        var room = view.room();
        return new ChatRoomResponse(room.id(), room.postId(), view.authorId(), room.inquirerId(),
                room.createdAt().toString(), view.readOnly());
    }

    private static ChatMessageResponse messageResponse(ChatMessage message) {
        return message == null ? null : new ChatMessageResponse(message.id(), message.roomId(),
                message.senderId(), message.content(), message.createdAt().toString());
    }
}
