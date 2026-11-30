package io.github.junheego.losthub.repository;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class UserRepositoryTest {
    @Test void loadsDisplayNamesAcrossBatchesAndHandlesEmptyDuplicateAndMissingIds() throws Exception {
        var config = new HikariConfig();
        config.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID());
        config.setUsername("sa"); config.setPassword("");
        try (var source = new HikariDataSource(config); var c = source.getConnection()) {
            try (var statement = c.createStatement()) {
                statement.execute("CREATE TABLE users(id BIGINT PRIMARY KEY, username VARCHAR(32) NOT NULL)");
            }
            List<Long> ids = new ArrayList<>();
            try (var statement = c.prepareStatement("INSERT INTO users(id,username) VALUES(?,?)")) {
                for (long id = 1; id <= 501; id++) {
                    ids.add(id); statement.setLong(1, id); statement.setString(2, "user_" + id); statement.addBatch();
                }
                statement.executeBatch();
            }
            ids.add(1L); ids.add(999L);
            var users = new UserRepository();
            var names = users.findUsernamesByIds(c, ids);
            assertEquals(501, names.size());
            assertEquals("user_1", names.get(1L));
            assertEquals("user_501", names.get(501L));
            assertFalse(names.containsKey(999L));
            assertTrue(users.findUsernamesByIds(c, List.of()).isEmpty());
            assertThrows(IllegalArgumentException.class, () -> users.findUsernamesByIds(c, List.of(0L)));
        }
    }
}
