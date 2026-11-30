package io.github.junheego.losthub.repository;

import io.github.junheego.losthub.domain.ChatMessage;
import io.github.junheego.losthub.domain.ChatRoom;
import io.github.junheego.losthub.domain.ChatRoomOverview;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** 참여 채팅방과 기존 메시지를 매개변수 SQL로 조회한다. */
public final class ChatHistoryRepository {

    private static final String ROOM_SELECT = """
            SELECT r.id, r.post_id, r.inquirer_id, r.created_at,
                   p.author_id, p.status, p.deleted_at,
                   author.username AS author_username, inquirer.username AS inquirer_username,
                   m.id AS last_id, m.sender_id AS last_sender_id,
                   m.content AS last_content, m.created_at AS last_created_at
            FROM chat_rooms r JOIN posts p ON p.id = r.post_id
            LEFT JOIN users author ON author.id = p.author_id
            LEFT JOIN users inquirer ON inquirer.id = r.inquirer_id
            LEFT JOIN chat_messages m ON m.id = (
                SELECT MAX(latest.id) FROM chat_messages latest WHERE latest.room_id = r.id
            )
            """;

    /** 기본 조회 저장소를 생성한다. */
    public ChatHistoryRepository() {
    }

    /**
     * 작성자 또는 문의자로 참여한 방을 방 ID 내림차순으로 제한 조회한다.
     *
     * @param connection 서비스 소유 연결
     * @param userId 인증된 사용자 ID
     * @param beforeRoomId 이 값보다 작은 방 ID만 조회, 첫 페이지면 {@code null}
     * @param fetchSize 다음 페이지 판별용 한 건을 포함한 최대 조회 수
     * @return 참여 채팅방과 마지막 메시지
     * @throws SQLException 조회 실패 시
     */
    public List<ChatRoomOverview> findRooms(Connection connection, long userId, Long beforeRoomId, int fetchSize)
            throws SQLException {
        String sql = ROOM_SELECT + " WHERE (p.author_id = ? OR r.inquirer_id = ?)"
                + (beforeRoomId == null ? "" : " AND r.id < ?") + " ORDER BY r.id DESC LIMIT ?";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, userId);
            statement.setLong(2, userId);
            int index = 3;
            if (beforeRoomId != null) {
                statement.setLong(index++, beforeRoomId);
            }
            statement.setInt(index, fetchSize);
            try (ResultSet resultSet = statement.executeQuery()) {
                List<ChatRoomOverview> result = new ArrayList<>();
                while (resultSet.next()) {
                    result.add(mapRoom(resultSet));
                }
                return result;
            }
        }
    }

    /**
     * 참여자 검사를 위한 채팅방과 게시글 정보를 조회한다.
     *
     * @param connection 서비스 소유 연결
     * @param roomId 채팅방 ID
     * @return 채팅방 스냅샷, 방 또는 연결된 게시글이 없으면 빈 값
     * @throws SQLException 조회 실패 시
     */
    public Optional<ChatRoomOverview> findRoom(Connection connection, long roomId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(ROOM_SELECT + " WHERE r.id = ?")) {
            statement.setLong(1, roomId);
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next() ? Optional.of(mapRoom(resultSet)) : Optional.empty();
            }
        }
    }

    /**
     * 서비스에서 참여 권한을 확인한 방의 메시지를 ID 내림차순으로 조회한다.
     *
     * @param connection 서비스 소유 연결
     * @param roomId 권한 검사가 완료된 방 ID
     * @param beforeMessageId 이 값보다 작은 메시지 ID만 조회, 첫 페이지면 {@code null}
     * @param fetchSize 최대 조회 수
     * @return 저장된 메시지 목록
     * @throws SQLException 조회 실패 시
     */
    public List<ChatMessage> findMessages(Connection connection, long roomId, Long beforeMessageId, int fetchSize)
            throws SQLException {
        return selectMessages(connection, roomId, beforeMessageId, fetchSize, false);
    }

    /**
     * 참여 권한을 확인한 방에서 커서보다 큰 메시지를 ID 오름차순으로 조회한다.
     * @param connection 서비스 소유 연결
     * @param roomId 권한 검사를 마친 방 ID
     * @param afterMessageId 배타적 복구 커서, 전체 복구 시작은 0
     * @param fetchSize 다음 페이지 판별용 한 건을 포함한 최대 조회 수
     * @return 복구할 메시지 목록
     * @throws SQLException 조회 실패 시
     */
    public List<ChatMessage> findMessagesAfter(Connection connection, long roomId, long afterMessageId, int fetchSize)
            throws SQLException {
        return selectMessages(connection, roomId, afterMessageId, fetchSize, true);
    }

    private List<ChatMessage> selectMessages(Connection connection, long roomId, Long cursor, int fetchSize,
                                             boolean ascending) throws SQLException {
        String sql = "SELECT id, room_id, sender_id, content, created_at FROM chat_messages WHERE room_id = ?"
                + (cursor == null ? "" : ascending ? " AND id > ?" : " AND id < ?")
                + (ascending ? " ORDER BY id ASC LIMIT ?" : " ORDER BY id DESC LIMIT ?");
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, roomId);
            int index = 2;
            if (cursor != null) {
                statement.setLong(index++, cursor);
            }
            statement.setInt(index, fetchSize);
            try (ResultSet resultSet = statement.executeQuery()) {
                List<ChatMessage> result = new ArrayList<>();
                while (resultSet.next()) {
                    result.add(new ChatMessage(resultSet.getLong("id"), resultSet.getLong("room_id"),
                            resultSet.getLong("sender_id"), resultSet.getString("content"),
                            resultSet.getTimestamp("created_at").toInstant()));
                }
                return result;
            }
        }
    }

    private static ChatRoomOverview mapRoom(ResultSet resultSet) throws SQLException {
        var room = new ChatRoom(resultSet.getLong("id"), resultSet.getLong("post_id"),
                resultSet.getLong("inquirer_id"), resultSet.getTimestamp("created_at").toInstant());
        long lastId = resultSet.getLong("last_id");
        ChatMessage last = resultSet.wasNull() ? null : new ChatMessage(lastId, room.id(),
                resultSet.getLong("last_sender_id"), resultSet.getString("last_content"),
                resultSet.getTimestamp("last_created_at").toInstant());
        boolean readOnly = !"ACTIVE".equals(resultSet.getString("status"))
                || resultSet.getTimestamp("deleted_at") != null;
        return new ChatRoomOverview(room, resultSet.getLong("author_id"), readOnly, last,
                resultSet.getString("author_username"), resultSet.getString("inquirer_username"));
    }
}
