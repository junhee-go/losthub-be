package io.github.junheego.losthub.server;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.junheego.losthub.config.ServerConfig;
import io.github.junheego.losthub.controller.HealthController;
import io.github.junheego.losthub.controller.JsonResponseWriter;
import io.github.junheego.losthub.dto.HealthResponse;
import io.github.junheego.losthub.router.Router;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JettyServerTest {

    private JettyServer server;
    private HttpClient httpClient;
    private URI baseUri;

    @BeforeEach
    void startServer() throws Exception {
        startServer(new ObjectMapper());
    }

    private void startServer(ObjectMapper objectMapper) throws Exception {
        JsonResponseWriter responseWriter = new JsonResponseWriter(objectMapper);
        Router router = new Router(new HealthController(responseWriter), responseWriter);
        server = new JettyServer(new ServerConfig("127.0.0.1", 0), router);
        server.start();

        httpClient = HttpClient.newHttpClient();
        baseUri = URI.create("http://127.0.0.1:" + server.localPort());
    }

    @AfterEach
    void stopServer() throws Exception {
        server.stop();
    }

    @Test
    void startsOnDynamicPortAndStopsCleanly() throws Exception {
        assertTrue(server.isStarted());
        assertTrue(server.localPort() > 0);

        server.stop();

        assertFalse(server.isStarted());
    }

    @Test
    void returnsHealthStatusAsJson() throws Exception {
        HttpResponse<String> response = sendGet("/health");

        assertEquals(200, response.statusCode());
        assertEquals("application/json; charset=UTF-8", response.headers()
                .firstValue("Content-Type")
                .orElseThrow());
        assertEquals("{\"status\":\"UP\"}", response.body());
    }

    @Test
    void ignoresQueryStringWhenRoutingHealthRequest() throws Exception {
        HttpResponse<String> response = sendGet("/health?source=test");

        assertEquals(200, response.statusCode());
        assertEquals("{\"status\":\"UP\"}", response.body());
    }

    @Test
    void returnsJsonNotFoundWithoutStoppingServer() throws Exception {
        HttpResponse<String> notFoundResponse = sendGet("/missing");

        assertEquals(404, notFoundResponse.statusCode());
        assertEquals("{\"code\":\"NOT_FOUND\",\"message\":\"요청한 경로를 찾을 수 없습니다.\"}",
                notFoundResponse.body());

        HttpResponse<String> healthResponse = sendGet("/health");
        assertEquals(200, healthResponse.statusCode());
    }

    @Test
    void rejectsUnsupportedHealthMethod() throws Exception {
        HttpRequest request = HttpRequest.newBuilder(baseUri.resolve("/health"))
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

        assertEquals(405, response.statusCode());
        assertEquals("GET", response.headers().firstValue("Allow").orElseThrow());
        assertEquals("{\"code\":\"METHOD_NOT_ALLOWED\",\"message\":\"허용되지 않은 HTTP method입니다.\"}",
                response.body());
    }

    @Test
    void returnsJsonInternalServerErrorWithoutStoppingServer() throws Exception {
        server.stop();
        ObjectMapper failingMapper = new ObjectMapper() {
            @Override
            public byte[] writeValueAsBytes(Object value) throws JsonProcessingException {
                if (value instanceof HealthResponse) {
                    throw new JsonProcessingException("forced health serialization failure") {
                    };
                }
                return super.writeValueAsBytes(value);
            }
        };
        startServer(failingMapper);

        HttpResponse<String> errorResponse = sendGet("/health");

        assertEquals(500, errorResponse.statusCode());
        assertEquals("application/json; charset=UTF-8", errorResponse.headers()
                .firstValue("Content-Type")
                .orElseThrow());
        assertEquals(
                "{\"code\":\"INTERNAL_SERVER_ERROR\",\"message\":\"서버가 요청을 처리하지 못했습니다.\"}",
                errorResponse.body()
        );

        HttpResponse<String> nextResponse = sendGet("/missing");
        assertEquals(404, nextResponse.statusCode());
    }

    private HttpResponse<String> sendGet(String path) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(baseUri.resolve(path)).GET().build();
        return httpClient.send(request, HttpResponse.BodyHandlers.ofString());
    }
}
