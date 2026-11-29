package io.github.junheego.losthub.repository;

import io.github.junheego.losthub.domain.ChatMessage;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;

/** 메시지를 저장하고 요청 ID에 해당하는 기존 저장 결과를 조회한다. */
public final class ChatMessageRepository {

    /** 메시지 저장소를 생성한다. */
    public ChatMessageRepository() {
    }

    /**
     * 같은 방·발신자·요청 ID로 저장한 메시지를 최신 상태로 조회한다.
     * @param connection 트랜잭션 연결
     * @param roomId 방 ID
     * @param senderId 인증된 발신자 ID
     * @param requestId 클라이언트 요청 ID
     * @return 기존 메시지, 없으면 빈 값
     * @throws SQLException 조회 실패 시
     */
    public Optional<ChatMessage> findRequest(Connection connection, long roomId, long senderId, String requestId)
            throws SQLException {
        String sql = "SELECT id, room_id, sender_id, content, created_at FROM chat_messages "
                + "WHERE room_id = ? AND sender_id = ? AND client_request_id = ? FOR UPDATE";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, roomId);
            statement.setLong(2, senderId);
            statement.setBytes(3, requestId.getBytes(StandardCharsets.US_ASCII));
            try (ResultSet result = statement.executeQuery()) {
                return result.next() ? Optional.of(new ChatMessage(result.getLong("id"), result.getLong("room_id"),
                        result.getLong("sender_id"), result.getString("content"),
                        result.getTimestamp("created_at").toInstant())) : Optional.empty();
            }
        }
    }

    /**
     * 서버가 ID·시각을 부여하는 메시지를 저장한다. 커밋은 서비스가 수행한다.
     * @param connection 트랜잭션 연결
     * @param roomId 방 ID
     * @param senderId 세션에서 확인한 발신자
     * @param requestId 재시도 중복 방지 ID
     * @param content 검증한 메시지 내용
     * @return 저장한 메시지
     * @throws SQLException 쓰기 또는 결과 조회 실패 시
     */
    public ChatMessage insert(Connection connection, long roomId, long senderId, String requestId, String content)
            throws SQLException {
        String sql = "INSERT INTO chat_messages (room_id, sender_id, client_request_id, content) VALUES (?, ?, ?, ?)";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, roomId);
            statement.setLong(2, senderId);
            statement.setBytes(3, requestId.getBytes(StandardCharsets.US_ASCII));
            statement.setString(4, content);
            statement.executeUpdate();
        }
        return findRequest(connection, roomId, senderId, requestId)
                .orElseThrow(() -> new SQLException("Saved chat message could not be loaded."));
    }
}
