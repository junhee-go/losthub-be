package io.github.junheego.losthub.config;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ServerConfigTest {

    @Test
    void usesDefaultPortWhenEnvironmentVariableIsMissing() {
        ServerConfig config = ServerConfig.fromEnvironment(Map.of());

        assertEquals(ServerConfig.DEFAULT_HOST, config.host());
        assertEquals(ServerConfig.DEFAULT_PORT, config.port());
    }

    @Test
    void readsPortFromEnvironment() {
        ServerConfig config = ServerConfig.fromEnvironment(Map.of("PORT", "9090"));

        assertEquals(9090, config.port());
    }

    @Test
    void rejectsBlankPort() {
        assertThrows(
                IllegalArgumentException.class,
                () -> ServerConfig.fromEnvironment(Map.of("PORT", " "))
        );
    }

    @Test
    void rejectsNonNumericPort() {
        assertThrows(
                IllegalArgumentException.class,
                () -> ServerConfig.fromEnvironment(Map.of("PORT", "not-a-port"))
        );
    }

    @Test
    void rejectsPortOutsideNetworkRange() {
        assertThrows(
                IllegalArgumentException.class,
                () -> ServerConfig.fromEnvironment(Map.of("PORT", "65536"))
        );
        assertThrows(
                IllegalArgumentException.class,
                () -> ServerConfig.fromEnvironment(Map.of("PORT", "0"))
        );
    }
}
