package io.github.junheego.losthub.config;

import java.util.Map;
import java.util.Objects;

/**
 * MySQL 연결에 필요한 JDBC 설정을 나타낸다.
 *
 * <p>비밀번호는 외부에 공개하지 않으며 Railway MySQL 서비스가 제공하는 개별 환경변수로
 * JDBC URL을 구성한다.</p>
 */
public final class DatabaseConfig {

    private static final String HOST_VARIABLE = "MYSQLHOST";
    private static final String PORT_VARIABLE = "MYSQLPORT";
    private static final String DATABASE_VARIABLE = "MYSQLDATABASE";
    private static final String USER_VARIABLE = "MYSQLUSER";
    private static final String PASSWORD_VARIABLE = "MYSQLPASSWORD";

    private final String jdbcUrl;
    private final String username;
    private final String password;

    /**
     * JDBC 연결 설정을 생성한다. 비밀번호의 빈 문자열은 허용하지만 null은 거부한다.
     * @param jdbcUrl 비어 있지 않은 JDBC URL
     * @param username 비어 있지 않은 데이터베이스 사용자 이름
     * @param password 데이터베이스 비밀번호, 로그나 외부 응답에 노출하지 않아야 한다
     * @throws IllegalArgumentException URL 또는 사용자 이름이 없거나 공백인 경우
     * @throws NullPointerException 비밀번호가 null인 경우
     */
    DatabaseConfig(String jdbcUrl, String username, String password) {
        this.jdbcUrl = requireNonBlank(jdbcUrl, "JDBC URL");
        this.username = requireNonBlank(username, "Database username");
        this.password = Objects.requireNonNull(password, "password");
    }

    /**
     * 현재 프로세스의 환경변수에서 MySQL 연결 설정을 읽는다.
     *
     * @return Railway MySQL 환경변수가 반영된 데이터베이스 설정
     * @throws IllegalArgumentException 필수 환경변수가 없거나 비어 있거나 포트가 유효하지 않은 경우
     */
    public static DatabaseConfig fromEnvironment() {
        return fromEnvironment(System.getenv());
    }

    /**
     * 주입된 환경변수에서 필수 MySQL 설정과 유효한 포트를 읽어 JDBC URL을 구성한다.
     * @param environment MYSQLHOST, MYSQLPORT, MYSQLDATABASE, MYSQLUSER, MYSQLPASSWORD를 가진 환경변수
     * @return MySQL 연결 설정
     * @throws NullPointerException 환경변수 맵이 null인 경우
     * @throws IllegalArgumentException 필수 값이 없거나 공백이거나 포트가 1~65535 정수가 아닌 경우
     */
    static DatabaseConfig fromEnvironment(Map<String, String> environment) {
        Objects.requireNonNull(environment, "environment");
        String host = requireEnvironmentVariable(environment, HOST_VARIABLE);
        int port = parsePort(requireEnvironmentVariable(environment, PORT_VARIABLE));
        String database = requireEnvironmentVariable(environment, DATABASE_VARIABLE);
        String username = requireEnvironmentVariable(environment, USER_VARIABLE);
        String password = requireEnvironmentVariable(environment, PASSWORD_VARIABLE);

        String jdbcUrl = "jdbc:mysql://%s:%d/%s".formatted(host, port, database);
        return new DatabaseConfig(jdbcUrl, username, password);
    }

    /**
     * 연결 풀에 전달할 JDBC URL을 반환한다.
     * @return JDBC 연결 URL
     */
    String jdbcUrl() {
        return jdbcUrl;
    }

    /**
     * 연결 풀에 전달할 데이터베이스 사용자 이름을 반환한다.
     * @return 데이터베이스 사용자 이름
     */
    String username() {
        return username;
    }

    /**
     * 연결 풀에 전달할 비밀번호를 반환한다. 반환값을 로그나 외부 응답에 노출하지 않아야 한다.
     * @return 데이터베이스 비밀번호
     */
    String password() {
        return password;
    }

    private static String requireEnvironmentVariable(Map<String, String> environment, String name) {
        String value = environment.get(name);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be missing or blank.");
        }
        return value;
    }

    private static String requireNonBlank(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank.");
        }
        return value;
    }

    private static int parsePort(String rawPort) {
        final int port;
        try {
            port = Integer.parseInt(rawPort);
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException(PORT_VARIABLE + " must be an integer.", exception);
        }
        if (port < 1 || port > 65_535) {
            throw new IllegalArgumentException(PORT_VARIABLE + " must be between 1 and 65535.");
        }
        return port;
    }
}
