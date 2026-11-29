package io.github.junheego.losthub.config;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ChatMessageMigrationTest {
    @Test
    void preservesLegacyMessagesAndAddsCaseSensitiveScopedRetryKeys() throws Exception {
        var config = new HikariConfig();
        config.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE");
        config.setUsername("sa");
        config.setPassword("");
        try (var source = new HikariDataSource(config)) {
            Flyway.configure().dataSource(source).locations("classpath:db/migration").target("2").load().migrate();
            try (var connection = source.getConnection(); var sql = connection.createStatement()) {
                sql.execute("INSERT INTO chat_rooms(id,post_id,inquirer_id) VALUES(42,10,2)");
                sql.execute("INSERT INTO chat_messages(room_id,sender_id,content) VALUES(42,2,'legacy')");
            }
            var flyway = Flyway.configure().dataSource(source).locations("classpath:db/migration").target("3").load();
            assertEquals(1, flyway.migrate().migrationsExecuted);
            assertEquals(0, flyway.migrate().migrationsExecuted);
            try (var connection = source.getConnection(); var sql = connection.createStatement()) {
                try (var row = sql.executeQuery("SELECT content,client_request_id FROM chat_messages")) {
                    assertTrue(row.next());
                    assertEquals("legacy", row.getString(1));
                    assertNull(row.getBytes(2));
                }
                sql.execute("INSERT INTO chat_messages(room_id,sender_id,content) VALUES(42,2,'legacy2')");
                try (var insert = connection.prepareStatement(
                        "INSERT INTO chat_messages(room_id,sender_id,content,client_request_id) VALUES(42,2,'new',?)")) {
                    insert.setBytes(1, new byte[]{65});
                    insert.executeUpdate();
                    assertThrows(SQLException.class, insert::executeUpdate);
                    insert.setBytes(1, new byte[]{97});
                    assertEquals(1, insert.executeUpdate());
                }
            }
        }
    }
}
