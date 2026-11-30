package io.github.junheego.losthub.support;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import io.github.junheego.losthub.repository.ChatRoomRepository;
import io.github.junheego.losthub.repository.PostChatRepository;
import io.github.junheego.losthub.repository.UserRepository;
import io.github.junheego.losthub.service.ChatRoomService;
import io.github.junheego.losthub.session.SessionResolver;
import org.flywaydb.core.Flyway;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.OptionalLong;
import java.util.UUID;

public final class ChatRoomFixture implements AutoCloseable {

    public final HikariDataSource dataSource;
    public final ChatRoomService service;

    public ChatRoomFixture() throws SQLException {
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;LOCK_TIMEOUT=10000");
        config.setUsername("sa");
        config.setPassword("");
        config.setMaximumPoolSize(8);
        config.setMinimumIdle(1);
        dataSource = new HikariDataSource(config);
        Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").target("4").load().migrate();
        execute("CREATE TABLE users (id BIGINT PRIMARY KEY, username VARCHAR(20) NOT NULL)");
        execute("INSERT INTO users (id, username) VALUES (1, 'author'), (2, 'inquirer'), (3, 'other')");
        execute("CREATE TABLE posts (id BIGINT PRIMARY KEY, author_id BIGINT NOT NULL, "
                + "status VARCHAR(20) NOT NULL, deleted_at TIMESTAMP NULL)");
        execute("INSERT INTO posts (id, author_id, status) VALUES (10, 1, 'ACTIVE'), (20, 1, 'ACTIVE')");
        service = serviceWith(sessionId -> switch (sessionId) {
            case "author-session" -> OptionalLong.of(1);
            case "inquirer-session" -> OptionalLong.of(2);
            case "other-session" -> OptionalLong.of(3);
            default -> OptionalLong.empty();
        });
    }

    public ChatRoomService serviceWith(SessionResolver resolver) {
        return new ChatRoomService(dataSource, resolver, new PostChatRepository(), new ChatRoomRepository(),
                new UserRepository());
    }

    public void execute(String sql) throws SQLException {
        try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    public long roomCount() throws SQLException {
        try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement();
             var resultSet = statement.executeQuery("SELECT COUNT(*) FROM chat_rooms")) {
            resultSet.next();
            return resultSet.getLong(1);
        }
    }

    @Override
    public void close() {
        dataSource.close();
    }
}
