package io.github.junheego.losthub.config;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DatabaseConfigTest {

    private static final Map<String, String> VALID_ENVIRONMENT = Map.of(
            "MYSQLHOST", "mysql.railway.internal",
            "MYSQLPORT", "3306",
            "MYSQLDATABASE", "railway",
            "MYSQLUSER", "root",
            "MYSQLPASSWORD", "secret-password"
    );

    @Test
    void createsJdbcConfigurationFromRailwayEnvironment() {
        DatabaseConfig config = DatabaseConfig.fromEnvironment(VALID_ENVIRONMENT);

        assertEquals("jdbc:mysql://mysql.railway.internal:3306/railway", config.jdbcUrl());
        assertEquals("root", config.username());
        assertEquals("secret-password", config.password());
        assertFalse(config.toString().contains("secret-password"));
    }

    @Test
    void rejectsMissingOrBlankRequiredEnvironmentVariables() {
        for (String variable : VALID_ENVIRONMENT.keySet()) {
            Map<String, String> missingEnvironment = new HashMap<>(VALID_ENVIRONMENT);
            missingEnvironment.remove(variable);
            assertThrows(
                    IllegalArgumentException.class,
                    () -> DatabaseConfig.fromEnvironment(missingEnvironment),
                    variable
            );

            Map<String, String> blankEnvironment = new HashMap<>(VALID_ENVIRONMENT);
            blankEnvironment.put(variable, " ");
            assertThrows(
                    IllegalArgumentException.class,
                    () -> DatabaseConfig.fromEnvironment(blankEnvironment),
                    variable
            );
        }
    }

    @Test
    void rejectsInvalidMysqlPort() {
        assertInvalidPort("not-a-port");
        assertInvalidPort("0");
        assertInvalidPort("65536");
    }

    private static void assertInvalidPort(String port) {
        Map<String, String> environment = new HashMap<>(VALID_ENVIRONMENT);
        environment.put("MYSQLPORT", port);

        assertThrows(
                IllegalArgumentException.class,
                () -> DatabaseConfig.fromEnvironment(environment)
        );
    }
}
