package io.github.junheego.losthub.repository;

import io.github.junheego.losthub.domain.ChatRoom;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;

/**
 * 채팅방 SQL 실행과 결과 매핑을 담당한다.
 */
public final class ChatRoomRepository {

    /** 기본 채팅방 저장소를 생성한다. */
    public ChatRoomRepository() {
    }

    /**
     * 방 ID로 저장된 채팅방을 조회한다.
     * @param connection 서비스 소유 연결
     * @param roomId 방 ID
     * @param lock 최신 상태 조회와 행 잠금이 필요하면 참
     * @return 채팅방, 없으면 빈 값
     * @throws SQLException 조회 실패 시
     */
    public Optional<ChatRoom> findById(Connection connection, long roomId, boolean lock) throws SQLException {
        String sql = "SELECT id, post_id, inquirer_id, created_at FROM chat_rooms WHERE id = ?"
                + (lock ? " FOR UPDATE" : "");
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, roomId);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() ? Optional.of(mapRoom(result)) : Optional.empty();
            }
        }
    }

    /**
     * 게시글과 문의자 조합의 기존 방을 최신 커밋 상태 기준으로 잠금 조회한다.
     *
     * @param connection 서비스가 소유하는 트랜잭션 연결
     * @param postId 게시글 ID
     * @param inquirerId 문의자 ID
     * @return 기존 채팅방, 없으면 빈 값
     * @throws SQLException 조회에 실패한 경우
     */
    public Optional<ChatRoom> findForUpdate(Connection connection, long postId, long inquirerId)
            throws SQLException {
        String sql = "SELECT id, post_id, inquirer_id, created_at FROM chat_rooms "
                + "WHERE post_id = ? AND inquirer_id = ? FOR UPDATE";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, postId);
            statement.setLong(2, inquirerId);
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next() ? Optional.of(mapRoom(resultSet)) : Optional.empty();
            }
        }
    }

    /**
     * 채팅방을 생성하고 데이터베이스가 부여한 ID와 시각을 읽는다.
     *
     * @param connection 서비스가 소유하는 트랜잭션 연결
     * @param postId 게시글 ID
     * @param inquirerId 문의자 ID
     * @return 저장된 채팅방
     * @throws SQLException 저장 또는 생성 결과 조회에 실패한 경우
     */
    public ChatRoom insert(Connection connection, long postId, long inquirerId) throws SQLException {
        String sql = "INSERT INTO chat_rooms (post_id, inquirer_id) VALUES (?, ?)";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, postId);
            statement.setLong(2, inquirerId);
            statement.executeUpdate();
        }
        return findForUpdate(connection, postId, inquirerId)
                .orElseThrow(() -> new SQLException("Inserted chat room could not be loaded."));
    }

    private static ChatRoom mapRoom(ResultSet resultSet) throws SQLException {
        return new ChatRoom(
                resultSet.getLong("id"),
                resultSet.getLong("post_id"),
                resultSet.getLong("inquirer_id"),
                resultSet.getTimestamp("created_at").toInstant()
        );
    }
}
