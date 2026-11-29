package io.github.junheego.losthub.config;

import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DatabaseTest {

    @Test
    void opensPoolAndAppliesFlywayMigration() throws Exception {
        DatabaseConfig config = new DatabaseConfig(
                "jdbc:h2:mem:losthub;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
                "sa",
                ""
        );

        Database database = Database.open(config, "classpath:db/test-migration");
        try (Connection connection = database.dataSource().getConnection();
             Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery("SELECT message FROM database_probe")) {
            assertTrue(resultSet.next());
            assertEquals("migration-applied", resultSet.getString("message"));
        } finally {
            database.close();
        }

        assertThrows(IllegalStateException.class, database::dataSource);
        database.close();
    }
}
