package io.github.junheego.losthub.config;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ChatHistoryMigrationTest {

    @Test
    void upgradesExistingV1RoomsWithoutUsersOrPostsAndPreservesData() throws Exception {
        var config = new HikariConfig();
        config.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE");
        config.setUsername("sa");
        config.setPassword("");
        try (var dataSource = new HikariDataSource(config)) {
            Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").target("1").load().migrate();
            try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
                statement.execute("INSERT INTO chat_rooms (id, post_id, inquirer_id) VALUES (42, 10, 2)");
            }

            var flyway = Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").target("2").load();
            assertEquals(1, flyway.migrate().migrationsExecuted);
            assertEquals("2", flyway.info().current().getVersion().getVersion());
            assertEquals(0, flyway.migrate().migrationsExecuted);
            try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
                try (var result = statement.executeQuery("SELECT post_id, inquirer_id FROM chat_rooms WHERE id = 42")) {
                    assertTrue(result.next());
                    assertEquals(10, result.getLong("post_id"));
                    assertEquals(2, result.getLong("inquirer_id"));
                }
                statement.execute("INSERT INTO chat_messages (room_id, sender_id, content) VALUES (42, 2, 'preserved room')");
                try (var result = statement.executeQuery("SELECT COUNT(*) FROM chat_messages WHERE room_id = 42")) {
                    assertTrue(result.next());
                    assertEquals(1, result.getLong(1));
                }
            }
        }
    }
}
