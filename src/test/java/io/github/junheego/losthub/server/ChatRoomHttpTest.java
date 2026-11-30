package io.github.junheego.losthub.server;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.junheego.losthub.config.ServerConfig;
import io.github.junheego.losthub.controller.ChatRoomController;
import io.github.junheego.losthub.controller.HealthController;
import io.github.junheego.losthub.controller.JsonResponseWriter;
import io.github.junheego.losthub.router.Router;
import io.github.junheego.losthub.session.SessionResolver;
import io.github.junheego.losthub.support.ChatRoomFixture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.junit.jupiter.api.Assertions.*;

class ChatRoomHttpTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private ChatRoomFixture fixture;
    private JettyServer server;
    private HttpClient client;
    private URI baseUri;

    @BeforeEach
    void start() throws Exception {
        fixture = new ChatRoomFixture();
        startServer(false);
        client = HttpClient.newHttpClient();
    }

    private void startServer(boolean unavailableAuthentication) throws Exception {
        var writer = new JsonResponseWriter(mapper);
        var service = unavailableAuthentication
                ? fixture.serviceWith(SessionResolver.unavailable()) : fixture.service;
        var controller = new ChatRoomController(service, writer);
        var router = new Router(new HealthController(writer), writer, controller);
        server = new JettyServer(new ServerConfig("127.0.0.1", 0), router);
        server.start();
        baseUri = URI.create("http://127.0.0.1:" + server.localPort());
    }

    @AfterEach
    void stop() throws Exception {
        try {
            server.close();
        } finally {
            fixture.close();
        }
    }

    @Test
    void createsWith201AndReusesWith200IgnoringClientSuppliedIdentity() throws Exception {
        HttpRequest request = HttpRequest.newBuilder(baseUri.resolve("/posts/10/chat-room"))
                .header("Authorization", "Bearer inquirer-session")
                .POST(HttpRequest.BodyPublishers.ofString("{\"inquirerId\":999,\"authorId\":999,"
                        + "\"authorUsername\":\"spoofed\",\"inquirerUsername\":\"spoofed\"}"))
                .build();
        var created = client.send(request, HttpResponse.BodyHandlers.ofString());
        var reused = send("POST", "/posts/10/chat-room", "bearer inquirer-session");

        assertEquals(201, created.statusCode());
        assertEquals(200, reused.statusCode());
        assertEquals(created.body(), reused.body());
        assertEquals(2, body(created).get("inquirerId").asLong());
        assertEquals(1, body(created).get("authorId").asLong());
        assertEquals("author", body(created).get("authorUsername").asText());
        assertEquals("inquirer", body(created).get("inquirerUsername").asText());
        assertFalse(created.body().contains("password"));
        assertEquals("application/json; charset=UTF-8", created.headers()
                .firstValue("Content-Type").orElseThrow());
        assertEquals(1, fixture.roomCount());
    }

    @Test
    void rejectsMissingMalformedDuplicateAndInvalidAuthentication() throws Exception {
        for (String header : new String[]{null, "Basic value", "Bearer expired-session", "Bearer 2", "Bearer invalid token"}) {
            var response = send("POST", "/posts/10/chat-room", header);
            assertError(response, 401, "UNAUTHORIZED");
            assertEquals("Bearer", response.headers().firstValue("WWW-Authenticate").orElseThrow());
        }
        var duplicate = HttpRequest.newBuilder(baseUri.resolve("/posts/10/chat-room"))
                .header("Authorization", "Bearer inquirer-session")
                .header("Authorization", "Bearer other-session")
                .POST(HttpRequest.BodyPublishers.noBody()).build();
        assertError(client.send(duplicate, HttpResponse.BodyHandlers.ofString()), 401, "UNAUTHORIZED");
        assertEquals(0, fixture.roomCount());
    }

    @Test
    void mapsValidationAuthorizationNotFoundAndConflict() throws Exception {
        assertError(send("POST", "/posts/no-id/chat-room", "Bearer inquirer-session"), 400, "INVALID_REQUEST");
        assertError(send("POST", "/posts/9223372036854775808/chat-room", "Bearer inquirer-session"), 400, "INVALID_REQUEST");
        assertError(send("POST", "/posts/0/chat-room", "Bearer inquirer-session"), 400, "INVALID_REQUEST");
        assertError(send("POST", "/posts/10/chat-room", "Bearer author-session"), 403, "SELF_CHAT_NOT_ALLOWED");
        assertError(send("POST", "/posts/999/chat-room", "Bearer inquirer-session"), 404, "POST_NOT_FOUND");
        fixture.execute("UPDATE posts SET status = 'COMPLETED' WHERE id = 10");
        assertError(send("POST", "/posts/10/chat-room", "Bearer inquirer-session"), 409, "POST_NOT_ACTIVE");
    }

    @Test
    void keepsMethodRoutingAndHealthWorking() throws Exception {
        var wrongMethod = send("GET", "/posts/10/chat-room", null);
        assertError(wrongMethod, 405, "METHOD_NOT_ALLOWED");
        assertEquals("POST", wrongMethod.headers().firstValue("Allow").orElseThrow());
        assertError(send("POST", "/posts/10/chat-room/extra", null), 404, "NOT_FOUND");
        assertEquals(200, send("GET", "/health", null).statusCode());
    }

    @Test
    void hidesDatabaseFailuresAndKeepsServerAlive() throws Exception {
        fixture.execute("DROP TABLE posts");
        var response = send("POST", "/posts/10/chat-room", "Bearer inquirer-session");
        assertError(response, 500, "INTERNAL_SERVER_ERROR");
        assertFalse(response.body().contains("SELECT"));
        assertFalse(response.body().contains("inquirer-session"));
        assertEquals(200, send("GET", "/health", null).statusCode());
    }

    @Test
    void bootstrapAuthenticationAdapterReturns503WithoutCreatingRooms() throws Exception {
        server.close();
        startServer(true);
        assertError(send("POST", "/posts/10/chat-room", "Bearer inquirer-session"),
                503, "AUTHENTICATION_UNAVAILABLE");
        assertError(send("POST", "/posts/10/chat-room", null), 401, "UNAUTHORIZED");
        assertEquals(0, fixture.roomCount());
    }

    private HttpResponse<String> send(String method, String path, String authorization) throws Exception {
        var builder = HttpRequest.newBuilder(baseUri.resolve(path))
                .method(method, HttpRequest.BodyPublishers.noBody());
        if (authorization != null) {
            builder.header("Authorization", authorization);
        }
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode body(HttpResponse<String> response) throws Exception {
        return mapper.readTree(response.body());
    }

    private void assertError(HttpResponse<String> response, int status, String code) throws Exception {
        assertEquals(status, response.statusCode(), response.body());
        assertEquals(code, body(response).get("code").asText());
        assertTrue(body(response).get("message").isTextual());
    }
}
