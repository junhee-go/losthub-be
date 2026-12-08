package io.github.junheego.losthub.config;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.flywaydb.core.Flyway;

import javax.sql.DataSource;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * LostHub의 JDBC 연결 풀과 Flyway 마이그레이션 생명주기를 관리한다.
 */
public final class Database implements AutoCloseable {

    private static final String DEFAULT_MIGRATION_LOCATION = "classpath:db/migration";
    private static final int MAXIMUM_POOL_SIZE = 5;
    private static final long CONNECTION_TIMEOUT_MILLIS = 10_000L;

    private final HikariDataSource dataSource;
    private final AtomicBoolean closed = new AtomicBoolean();

    private Database(HikariDataSource dataSource) {
        this.dataSource = dataSource;
    }

    /**
     * JDBC 연결 풀을 열고 기본 위치의 Flyway 마이그레이션을 적용한다.
     *
     * <p>연결 또는 마이그레이션에 실패하면 생성한 풀을 즉시 닫고 예외를 전달한다.</p>
     *
     * @param config 데이터베이스 연결 설정
     * @return 마이그레이션을 완료한 데이터베이스 생명주기 객체
     * @throws RuntimeException 연결 풀 생성 또는 마이그레이션에 실패한 경우
     */
    public static Database open(DatabaseConfig config) {
        return open(config, DEFAULT_MIGRATION_LOCATION);
    }

    /**
     * 지정한 위치의 마이그레이션을 적용한 연결 풀을 연다. 실패 시 생성한 풀을 닫는다.
     * @param config 데이터베이스 연결 설정
     * @param migrationLocation Flyway 마이그레이션 위치
     * @return 마이그레이션을 완료한 데이터베이스 생명주기 객체
     * @throws NullPointerException config가 null인 경우
     * @throws IllegalArgumentException 마이그레이션 위치가 없거나 공백인 경우
     * @throws RuntimeException 연결 풀 생성 또는 마이그레이션에 실패한 경우
     */
    static Database open(DatabaseConfig config, String migrationLocation) {
        Objects.requireNonNull(config, "config");
        if (migrationLocation == null || migrationLocation.isBlank()) {
            throw new IllegalArgumentException("Migration location must not be blank.");
        }

        HikariDataSource dataSource = new HikariDataSource(createHikariConfig(config));
        try {
            Flyway.configure()
                    .dataSource(dataSource)
                    .locations(migrationLocation)
                    .load()
                    .migrate();
            return new Database(dataSource);
        } catch (RuntimeException exception) {
            dataSource.close();
            throw exception;
        }
    }

    /**
     * 저장소 계층에서 사용할 JDBC 데이터 소스를 반환한다.
     *
     * @return HikariCP가 관리하는 데이터 소스
     * @throws IllegalStateException 데이터베이스가 이미 종료된 경우
     */
    public DataSource dataSource() {
        if (closed.get()) {
            throw new IllegalStateException("Database is already closed.");
        }
        return dataSource;
    }

    /**
     * JDBC 연결 풀을 닫는다.
     *
     * <p>여러 번 호출해도 실제 종료는 한 번만 수행한다.</p>
     */
    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            dataSource.close();
        }
    }

    private static HikariConfig createHikariConfig(DatabaseConfig config) {
        HikariConfig hikariConfig = new HikariConfig();
        hikariConfig.setPoolName("losthub-database");
        hikariConfig.setJdbcUrl(config.jdbcUrl());
        hikariConfig.setUsername(config.username());
        hikariConfig.setPassword(config.password());
        hikariConfig.setMaximumPoolSize(MAXIMUM_POOL_SIZE);
        hikariConfig.setMinimumIdle(1);
        hikariConfig.setConnectionTimeout(CONNECTION_TIMEOUT_MILLIS);
        hikariConfig.setInitializationFailTimeout(CONNECTION_TIMEOUT_MILLIS);
        return hikariConfig;
    }
}
