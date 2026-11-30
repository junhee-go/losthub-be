package io.github.junheego.losthub.repository;

import io.github.junheego.losthub.domain.User;
import java.sql.*;
import java.util.*;

/** 서비스가 소유하는 연결로 회원 SQL을 실행한다. */
public final class UserRepository {
    /** 회원 저장소를 생성한다. */
    public UserRepository() { }

    /**
     * 표시용 회원 아이디만 조회하며 비밀번호 해시는 읽지 않는다.
     *
     * @param connection 서비스 소유 연결
     * @param id 회원 ID
     * @return 표시용 회원 아이디, 회원 정보가 없으면 빈 값
     * @throws SQLException 조회 실패 시
     */
    public Optional<String> findUsernameById(Connection connection, long id) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT username FROM users WHERE id = ?")) {
            statement.setLong(1, id);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() ? Optional.of(result.getString("username")) : Optional.empty();
            }
        }
    }

    /**
     * 정규화한 아이디로 조회한다.
     *
     * @param connection 서비스 소유 연결
     *
     * @param username 정규화한 아이디
     *
     * @return 회원 또는 빈 값
     *
     * @throws SQLException 조회 실패
     */
    public Optional<User> findByUsername(Connection connection, String username) throws SQLException {
        return find(connection, "username", username);
    }

    /**
     * 회원 ID로 조회한다.
     *
     * @param connection 서비스 소유 연결
     *
     * @param id 회원 ID
     *
     * @return 회원 또는 빈 값
     *
     * @throws SQLException 조회 실패
     */
    public Optional<User> findById(Connection connection, long id) throws SQLException {
        return find(connection, "id", id);
    }

    /**
     * 회원 ID별 표시용 아이디를 묶어서 조회한다. 비밀번호 해시는 조회하지 않는다.
     *
     * <p>중복 ID는 한 번만 조회하고 최대 500개씩 나누어 실행한다. 빈 입력은 SQL 없이
     * 빈 맵을 반환하며 존재하지 않는 회원은 결과에서 제외한다. 연결과 트랜잭션은 호출자가 소유한다.</p>
     * @param connection 서비스 소유 연결
     * @param ids 조회할 양수 회원 ID 모음, null이 아님
     * @return 회원 ID와 정규화된 아이디의 수정 불가 맵
     * @throws IllegalArgumentException ID가 null이거나 양수가 아닌 경우
     * @throws NullPointerException ID 모음이 null인 경우
     * @throws SQLException 조회 실패
     */
    public Map<Long, String> findUsernamesByIds(Connection connection, Collection<Long> ids) throws SQLException {
        var unique = new LinkedHashSet<>(Objects.requireNonNull(ids, "ids"));
        if (unique.stream().anyMatch(id -> id == null || id <= 0)) {
            throw new IllegalArgumentException("회원 ID는 양수여야 합니다.");
        }
        var values = new ArrayList<>(unique);
        Map<Long, String> names = new HashMap<>();
        for (int start = 0; start < values.size(); start += 500) {
            var batch = values.subList(start, Math.min(start + 500, values.size()));
            String placeholders = String.join(",", Collections.nCopies(batch.size(), "?"));
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT id, username FROM users WHERE id IN (" + placeholders + ")")) {
                for (int i = 0; i < batch.size(); i++) statement.setLong(i + 1, batch.get(i));
                try (ResultSet result = statement.executeQuery()) {
                    while (result.next()) names.put(result.getLong("id"), result.getString("username"));
                }
            }
        }
        return Map.copyOf(names);
    }

    private Optional<User> find(Connection connection, String column, Object value) throws SQLException {
        // 열 이름은 위 두 메서드에서 전달하는 고정값뿐이다.
        try (PreparedStatement statement = connection.prepareStatement("SELECT * FROM users WHERE " + column + " = ?")) {
            statement.setObject(1, value);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() ? Optional.of(new User(result.getLong("id"), result.getString("username"),
                        result.getString("password_hash"), result.getTimestamp("created_at", utcCalendar()).toInstant().atOffset(java.time.ZoneOffset.UTC).toLocalDateTime())) : Optional.empty();
            }
        }
    }

    /**
     * 회원을 저장하고 자동 생성 ID를 포함해 반환한다. 커밋은 서비스가 담당한다.
     *
     * @param connection 서비스 소유 트랜잭션 연결
     *
     * @param user 저장할 회원
     *
     * @return 저장된 회원
     *
     * @throws SQLException 저장·번호 조회 실패
     */
    public User save(Connection connection, User user) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO users(username,password_hash,created_at) VALUES(?,?,?)", Statement.RETURN_GENERATED_KEYS)) {
            statement.setString(1, user.getUsername());
            statement.setString(2, user.getPasswordHash());
            statement.setTimestamp(3, Timestamp.from(user.getCreatedAt().toInstant(java.time.ZoneOffset.UTC)), utcCalendar());
            if (statement.executeUpdate() != 1) throw new SQLException("회원 저장 실패");
            try (ResultSet keys = statement.getGeneratedKeys()) {
                if (!keys.next()) throw new SQLException("회원 ID 조회 실패");
                return new User(keys.getLong(1), user.getUsername(), user.getPasswordHash(), user.getCreatedAt());
            }
        }
    }
    private static java.util.Calendar utcCalendar() {
        return java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"));
    }
}
