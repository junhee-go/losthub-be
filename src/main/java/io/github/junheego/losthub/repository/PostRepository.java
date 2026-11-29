package io.github.junheego.losthub.repository;

import io.github.junheego.losthub.domain.*;
import io.github.junheego.losthub.dto.PostSearchRequest;
import java.sql.*;
import java.util.*;

/** 서비스 소유 연결로 게시글을 저장·조회한다. 공통 posts.id와 author_id를 사용한다. */
public final class PostRepository {
    /** 게시글 저장소를 생성한다. */
    public PostRepository() { }

    /**
     * 삭제 상태도 포함해 내부 게시글을 조회한다.
     *
     * @param connection 서비스 소유 연결
     *
     * @param id 게시글 ID
     *
     * @return 게시글 또는 빈 값
     *
     * @throws SQLException 조회 실패
     */
    public Optional<Post> findById(Connection connection, long id) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT * FROM posts WHERE id=?")) {
            statement.setLong(1, id);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() ? Optional.of(read(result)) : Optional.empty();
            }
        }
    }

    /**
     * 게시글을 저장한다. 자동 생성 ID를 반환하고 서비스가 커밋한다.
     *
     * @param connection 트랜잭션 연결
     *
     * @param post 저장할 글
     *
     * @return ID가 포함된 글
     *
     * @throws SQLException 저장 실패
     */
    public Post save(Connection connection, Post post) throws SQLException {
        String sql = "INSERT INTO posts(author_id,type,item_name,category,location,event_date,features,description,status,created_at,deleted_at,version) VALUES(?,?,?,?,?,?,?,?,?,?,?,?)";
        try (PreparedStatement statement = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            statement.setLong(1, post.getAuthorId());
            bind(statement, post, 2);
            statement.setLong(12, post.getVersion());
            if (statement.executeUpdate() != 1) throw new SQLException("게시글 저장 실패");
            try (ResultSet keys = statement.getGeneratedKeys()) {
                if (!keys.next()) throw new SQLException("게시글 ID 조회 실패");
                return new Post(keys.getLong(1), post.getAuthorId(), post.getType(), post.getItemName(),
                        post.getCategory(), post.getLocation(), post.getEventDate(), post.getFeatures(),
                        post.getDescription(), post.getStatus(), post.getCreatedAt(), post.getDeletedAt(), post.getVersion());
            }
        }
    }

    /**
     * 같은 version일 때만 갱신해 오래된 요청의 덮어쓰기를 막는다.
     *
     * @param connection 트랜잭션 연결
     *
     * @param post 변경 스냅샷
     *
     * @return 갱신 성공 여부
     *
     * @throws SQLException 갱신 실패
     */
    public boolean update(Connection connection, Post post) throws SQLException {
        String sql = "UPDATE posts SET type=?,item_name=?,category=?,location=?,event_date=?,features=?,description=?,status=?,created_at=?,deleted_at=?,version=version+1 WHERE id=? AND version=?";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            bind(statement, post, 1);
            statement.setLong(11, post.getPostId());
            statement.setLong(12, post.getVersion());
            return statement.executeUpdate() == 1;
        }
    }

    /**
     * 진행 중 미삭제 글을 검색한다.
     *
     * @param connection 서비스 연결
     *
     * @param query 검색 조건
     *
     * @return 최신순 결과
     *
     * @throws SQLException 조회 실패
     */
    public List<Post> search(Connection connection, PostSearchRequest query) throws SQLException {
        return select(connection, query, null);
    }

    /**
     * 작성자의 미삭제 글을 완료 포함 조회한다.
     *
     * @param connection 서비스 연결
     *
     * @param authorId 작성자 ID
     *
     * @return 최신순 결과
     *
     * @throws SQLException 조회 실패
     */
    public List<Post> findByAuthorId(Connection connection, long authorId) throws SQLException {
        return select(connection, null, authorId);
    }

    private List<Post> select(Connection connection, PostSearchRequest query, Long authorId) throws SQLException {
        StringBuilder sql = new StringBuilder("SELECT * FROM posts WHERE deleted_at IS NULL");
        List<Object> values = new ArrayList<>();
        if (authorId != null) {
            sql.append(" AND author_id=?"); values.add(authorId);
        } else {
            sql.append(" AND status='ACTIVE'");
            if (query.getType() != null) { sql.append(" AND type=?"); values.add(query.getType().name()); }
            filter(sql, values, "category", query.getCategory());
            filter(sql, values, "location", query.getLocation());
            if (query.getStartDate() != null) { sql.append(" AND event_date>=?"); values.add(query.getStartDate()); }
            if (query.getEndDate() != null) { sql.append(" AND event_date<=?"); values.add(query.getEndDate()); }
            if (query.getKeyword() != null && !query.getKeyword().isBlank()) {
                sql.append(" AND (LOWER(item_name) LIKE ? ESCAPE '!' OR LOWER(features) LIKE ? ESCAPE '!' OR LOWER(description) LIKE ? ESCAPE '!')");
                String keyword = "%" + query.getKeyword().toLowerCase(Locale.ROOT)
                        .replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
                values.add(keyword); values.add(keyword); values.add(keyword);
            }
        }
        sql.append(" ORDER BY created_at DESC,id DESC");
        try (PreparedStatement statement = connection.prepareStatement(sql.toString())) {
            for (int i = 0; i < values.size(); i++) statement.setObject(i + 1, values.get(i));
            try (ResultSet result = statement.executeQuery()) {
                List<Post> rows = new ArrayList<>();
                while (result.next()) rows.add(read(result));
                return rows;
            }
        }
    }

    private static void filter(StringBuilder sql, List<Object> values, String column, String value) {
        if (value != null && !value.isBlank()) { sql.append(" AND ").append(column).append("=?"); values.add(value); }
    }

    private static void bind(PreparedStatement statement, Post post, int index) throws SQLException {
        statement.setString(index++, post.getType().name());
        statement.setString(index++, post.getItemName());
        statement.setString(index++, post.getCategory());
        statement.setString(index++, post.getLocation());
        statement.setObject(index++, post.getEventDate());
        statement.setString(index++, post.getFeatures());
        statement.setString(index++, post.getDescription());
        statement.setString(index++, post.getStatus().name());
        statement.setTimestamp(index++, Timestamp.from(post.getCreatedAt().toInstant(java.time.ZoneOffset.UTC)), utcCalendar());
        statement.setTimestamp(index, post.getDeletedAt() == null ? null : Timestamp.from(post.getDeletedAt().toInstant(java.time.ZoneOffset.UTC)), utcCalendar());
    }

    private static Post read(ResultSet result) throws SQLException {
        java.sql.Date eventDate = result.getDate("event_date");
        Timestamp deletedAt = result.getTimestamp("deleted_at", utcCalendar());
        return new Post(result.getLong("id"), result.getLong("author_id"), PostType.valueOf(result.getString("type")),
                result.getString("item_name"), result.getString("category"), result.getString("location"),
                eventDate == null ? null : eventDate.toLocalDate(), result.getString("features"), result.getString("description"),
                PostStatus.valueOf(result.getString("status")), result.getTimestamp("created_at", utcCalendar()).toInstant().atOffset(java.time.ZoneOffset.UTC).toLocalDateTime(),
                deletedAt == null ? null : deletedAt.toInstant().atOffset(java.time.ZoneOffset.UTC).toLocalDateTime(), result.getLong("version"));
    }
    private static java.util.Calendar utcCalendar() {
        return java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"));
    }
}
