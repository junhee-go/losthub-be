package io.github.junheego.losthub.repository;

import io.github.junheego.losthub.domain.ChatPost;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;

/**
 * 게시글 담당 테이블에서 채팅에 필요한 상태만 조회한다.
 */
public final class PostChatRepository {

    /** 기본 게시글 채팅 조회 저장소를 생성한다. */
    public PostChatRepository() {
    }

    /**
     * 트랜잭션이 끝날 때까지 게시글 행을 잠그고 작성자·상태·삭제 여부를 조회한다.
     *
     * @param connection 서비스가 트랜잭션을 시작한 JDBC 연결
     * @param postId 조회할 게시글 ID
     * @return 게시글 스냅샷, 없으면 빈 값
     * @throws SQLException 게시글 조회에 실패한 경우
     */
    public Optional<ChatPost> findForUpdate(Connection connection, long postId) throws SQLException {
        String sql = "SELECT id, author_id, status, deleted_at FROM posts WHERE id = ? FOR UPDATE";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, postId);
            try (ResultSet resultSet = statement.executeQuery()) {
                if (!resultSet.next()) {
                    return Optional.empty();
                }
                return Optional.of(new ChatPost(
                        resultSet.getLong("id"),
                        resultSet.getLong("author_id"),
                        resultSet.getString("status"),
                        resultSet.getTimestamp("deleted_at") != null
                ));
            }
        }
    }
}
