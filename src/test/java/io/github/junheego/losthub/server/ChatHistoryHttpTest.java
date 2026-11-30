package io.github.junheego.losthub.server;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.junheego.losthub.config.ServerConfig;
import io.github.junheego.losthub.controller.ChatHistoryController;
import io.github.junheego.losthub.controller.ChatRoomController;
import io.github.junheego.losthub.controller.HealthController;
import io.github.junheego.losthub.controller.JsonResponseWriter;
import io.github.junheego.losthub.router.Router;
import io.github.junheego.losthub.session.SessionResolver;
import io.github.junheego.losthub.support.ChatHistoryFixture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.junit.jupiter.api.Assertions.*;

class ChatHistoryHttpTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private ChatHistoryFixture fixture;
    private JettyServer server;
    private URI baseUri;
    private HttpClient client;

    @BeforeEach
    void start() throws Exception {
        fixture = new ChatHistoryFixture();
        startServer(false);
        client = HttpClient.newHttpClient();
    }

    private void startServer(boolean unavailable) throws Exception {
        var writer = new JsonResponseWriter(mapper);
        var history = unavailable ? fixture.serviceWith(SessionResolver.unavailable()) : fixture.history;
        var router = new Router(new HealthController(writer), writer,
                new ChatRoomController(fixture.rooms.service, writer), new ChatHistoryController(history, writer));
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
    void listsOnlyCallerRoomsAndPagesWithEncodedCursor() throws Exception {
        fixture.message(fixture.firstRoom, 1, "마지막 메시지 😀");
        var response = send("GET", "/chat-rooms?limit=1", "Bearer inquirer-session");
        assertEquals(200, response.statusCode());
        assertEquals("application/json; charset=UTF-8", response.headers().firstValue("Content-Type").orElseThrow());
        assertEquals("no-store", response.headers().firstValue("Cache-Control").orElseThrow());
        JsonNode page = body(response);
        assertEquals(1, page.get("rooms").size());
        assertEquals(fixture.newestRoom, page.at("/rooms/0/room/roomId").asLong());
        assertEquals("author", page.at("/rooms/0/room/authorUsername").asText());
        assertEquals("inquirer", page.at("/rooms/0/room/inquirerUsername").asText());
        assertFalse(response.body().contains("password"));
        assertTrue(page.at("/rooms/0/lastMessage").isNull());
        assertTrue(page.get("hasMore").asBoolean());
        String cursor = Long.toString(page.get("nextBeforeRoomId").asLong());
        String encodedCursor = "%" + Integer.toHexString(cursor.charAt(0)) + cursor.substring(1);
        var second = body(send("GET", "/chat-rooms?beforeRoomId=" + encodedCursor + "&limit=1", "Bearer inquirer-session"));
        assertEquals(fixture.firstRoom, second.at("/rooms/0/room/roomId").asLong());
        assertEquals("마지막 메시지 😀", second.at("/rooms/0/lastMessage/content").asText());
        assertFalse(second.get("hasMore").asBoolean());
        assertTrue(second.get("nextBeforeRoomId").isNull());
    }

    @Test
    void authorSeesEachInquirersNameAndUnrelatedCallerGetsNoParticipantNames() throws Exception {
        var author = body(send("GET", "/chat-rooms", "Bearer author-session"));
        assertEquals("other", author.at("/rooms/1/room/inquirerUsername").asText());
        assertEquals("inquirer", author.at("/rooms/2/room/inquirerUsername").asText());
        var outsider = body(send("GET", "/chat-rooms", "Bearer outsider-session"));
        assertEquals(0, outsider.get("rooms").size());
    }

    @Test
    void messagePagesReturnSavedTextAndExclusiveNextCursor() throws Exception {
        long firstId = fixture.message(fixture.firstRoom, 2, "처음\n\"메시지\"");
        long lastId = fixture.message(fixture.firstRoom, 1, "나중");
        fixture.message(fixture.otherRoom, 3, "another room");
        String path = messagesPath(fixture.firstRoom);
        var response = send("GET", path + "?limit=1", "Bearer author-session");
        assertEquals(200, response.statusCode());
        JsonNode first = body(response);
        assertEquals(lastId, first.at("/messages/0/messageId").asLong());
        assertEquals(fixture.firstRoom, first.at("/messages/0/roomId").asLong());
        assertEquals(1, first.at("/messages/0/senderId").asLong());
        assertTrue(first.get("hasMore").asBoolean());
        assertFalse(first.get("readOnly").asBoolean());
        var second = body(send("GET", path + "?limit=1&beforeMessageId=" + first.get("nextBeforeMessageId").asLong(),
                "Bearer inquirer-session"));
        assertEquals(firstId, second.at("/messages/0/messageId").asLong());
        assertEquals("처음\n\"메시지\"", second.at("/messages/0/content").asText());
        assertFalse(second.get("hasMore").asBoolean());
        assertTrue(second.get("nextBeforeMessageId").isNull());
    }

    @Test
    void defaultsAreTwentyRoomsAndFiftyMessagesAndMaximumIsOneHundred() throws Exception {
        for (int index = 0; index < 51; index++) {
            fixture.message(fixture.firstRoom, 1, "message-" + index);
        }
        for (int index = 0; index < 21; index++) {
            fixture.rooms.execute("INSERT INTO posts (id, author_id, status) VALUES (" + (100 + index) + ", 1, 'ACTIVE')");
            fixture.rooms.service.openRoom("inquirer-session", 100 + index);
        }
        assertEquals(20, body(send("GET", "/chat-rooms", "Bearer author-session")).get("rooms").size());
        assertEquals(50, body(send("GET", messagesPath(fixture.firstRoom), "Bearer author-session")).get("messages").size());
        var max = body(send("GET", messagesPath(fixture.firstRoom) + "?limit=100", "Bearer author-session"));
        assertEquals(51, max.get("messages").size());
        assertFalse(max.get("hasMore").asBoolean());
        var recovery = body(send("GET", messagesPath(fixture.firstRoom) + "?afterMessageId=0", "Bearer author-session"));
        assertEquals(50, recovery.get("messages").size());
        assertTrue(recovery.get("hasMore").asBoolean());
        var recoveryMax = body(send("GET", messagesPath(fixture.firstRoom) + "?afterMessageId=0&limit=100",
                "Bearer author-session"));
        assertEquals(51, recoveryMax.get("messages").size());
        assertFalse(recoveryMax.get("hasMore").asBoolean());
    }

    @Test
    void returnsEmptyResultsAndReadsCompletedDeletedHistory() throws Exception {
        var empty = body(send("GET", "/chat-rooms", "Bearer outsider-session"));
        assertEquals(0, empty.get("rooms").size());
        assertFalse(empty.get("hasMore").asBoolean());
        assertTrue(empty.get("nextBeforeRoomId").isNull());
        assertEquals(0, body(send("GET", messagesPath(fixture.firstRoom), "Bearer author-session")).get("messages").size());
        fixture.message(fixture.firstRoom, 1, "saved");
        fixture.rooms.execute("UPDATE posts SET status = 'COMPLETED', deleted_at = CURRENT_TIMESTAMP WHERE id = 10");
        var history = body(send("GET", messagesPath(fixture.firstRoom), "Bearer inquirer-session"));
        assertTrue(history.get("readOnly").asBoolean());
        assertEquals("saved", history.at("/messages/0/content").asText());
    }

    @Test
    void deniesUnrelatedUsersAndDistinguishesMissingRoom() throws Exception {
        fixture.message(fixture.firstRoom, 1, "secret-message");
        var denied = send("GET", messagesPath(fixture.firstRoom), "Bearer other-session");
        assertError(denied, 403, "CHAT_ROOM_ACCESS_DENIED");
        assertFalse(denied.body().contains("secret-message"));
        assertError(send("GET", messagesPath(Long.MAX_VALUE), "Bearer author-session"), 404, "CHAT_ROOM_NOT_FOUND");
    }

    @Test
    void rejectsMissingInvalidDuplicateAndUnconnectedSessions() throws Exception {
        for (String path : new String[]{"/chat-rooms", messagesPath(fixture.firstRoom)}) {
            for (String header : new String[]{null, "Basic value", "Bearer expired-session", "Bearer bad token"}) {
                var response = send("GET", path, header);
                assertError(response, 401, "UNAUTHORIZED");
                assertEquals("Bearer", response.headers().firstValue("WWW-Authenticate").orElseThrow());
            }
            var request = HttpRequest.newBuilder(baseUri.resolve(path))
                    .header("Authorization", "Bearer author-session")
                    .header("Authorization", "Bearer other-session").GET().build();
            assertError(client.send(request, HttpResponse.BodyHandlers.ofString()), 401, "UNAUTHORIZED");
        }
        server.close();
        startServer(true);
        assertError(send("GET", "/chat-rooms", "Bearer author-session"), 503, "AUTHENTICATION_UNAVAILABLE");
        assertError(send("GET", messagesPath(fixture.firstRoom), "Bearer author-session"), 503, "AUTHENTICATION_UNAVAILABLE");
    }

    @Test
    void rejectsInvalidLimitsCursorsUnknownAndDuplicateQueryParameters() throws Exception {
        for (String query : new String[]{"limit=0", "limit=-1", "limit=101", "limit=9223372036854775808",
                "limit=1&limit=2", "limit=", "limit=1.5", "beforeRoomId=0", "beforeRoomId=-1",
                "beforeRoomId=abc", "beforeRoomId=1&beforeRoomId=2", "beforeRoomId=", "userId=1",
                "beforeRoomId=1%20OR%201=1", "limit=1&", "unknown=1"}) {
            assertError(send("GET", "/chat-rooms?" + query, "Bearer author-session"), 400, "INVALID_REQUEST");
        }
        for (String value : new String[]{"0", "-1", "NaN", "9223372036854775808"}) {
            assertError(send("GET", "/chat-rooms/" + value + "/messages", "Bearer author-session"), 400, "INVALID_REQUEST");
            assertError(send("GET", messagesPath(fixture.firstRoom) + "?beforeMessageId=" + value,
                    "Bearer author-session"), 400, "INVALID_REQUEST");
        }
        assertError(send("GET", messagesPath(fixture.firstRoom) + "?beforeRoomId=1", "Bearer author-session"), 400, "INVALID_REQUEST");
        assertEquals(200, send("GET", "/health", null).statusCode());
    }

    @Test
    void enforcesMethodsAndPathRoutingWithoutBreakingRoomCreation() throws Exception {
        for (String path : new String[]{"/chat-rooms", messagesPath(fixture.firstRoom)}) {
            var wrongMethod = send("POST", path, "Bearer author-session");
            assertError(wrongMethod, 405, "METHOD_NOT_ALLOWED");
            assertEquals("GET", wrongMethod.headers().firstValue("Allow").orElseThrow());
        }
        assertError(send("GET", "/chat-rooms/1/messages/extra", "Bearer author-session"), 404, "NOT_FOUND");
        assertEquals(200, send("POST", "/posts/10/chat-room", "Bearer inquirer-session").statusCode());
        assertEquals(200, send("GET", "/health", null).statusCode());
    }

    @Test
    void recoversAfterCursorWithStableEmptyCursorAndUnchangedLegacyContract() throws Exception {
        long first = fixture.message(fixture.firstRoom, 1, "first");
        long second = fixture.message(fixture.firstRoom, 2, "second");
        String path = messagesPath(fixture.firstRoom);
        var response = send("GET", path + "?afterMessageId=%30&limit=1", "Bearer inquirer-session");
        assertEquals(200, response.statusCode());
        assertEquals("no-store", response.headers().firstValue("Cache-Control").orElseThrow());
        var page = body(response);
        assertEquals(first, page.at("/messages/0/messageId").asLong());
        assertEquals(first, page.get("nextAfterMessageId").asLong());
        assertTrue(page.get("hasMore").asBoolean());
        assertFalse(page.has("nextBeforeMessageId"));
        var next = body(send("GET", path + "?afterMessageId=" + first, "Bearer author-session"));
        assertEquals(second, next.at("/messages/0/messageId").asLong());
        assertEquals(second, next.get("nextAfterMessageId").asLong());
        assertFalse(next.get("hasMore").asBoolean());
        var empty = body(send("GET", path + "?afterMessageId=" + second, "Bearer author-session"));
        assertTrue(empty.get("messages").isEmpty());
        assertEquals(second, empty.get("nextAfterMessageId").asLong());
        assertEquals(second, body(send("GET", path, "Bearer author-session")).at("/messages/0/messageId").asLong());
        assertTrue(body(send("GET", path, "Bearer author-session")).has("nextBeforeMessageId"));
    }

    @Test
    void rejectsInvalidRecoveryQueriesAndDeniesUnauthorizedRecovery() throws Exception {
        String path = messagesPath(fixture.firstRoom);
        for (String query : new String[]{"afterMessageId=-1", "afterMessageId=", "afterMessageId=NaN",
                "afterMessageId=9223372036854775808", "afterMessageId=0&afterMessageId=1",
                "afterMessageId=0&beforeMessageId=1", "afterMessageId=0&limit=101",
                "afterMessageId=0&limit=0", "afterMessageId=0&unknown=1"}) {
            assertError(send("GET", path + "?" + query, "Bearer author-session"), 400, "INVALID_REQUEST");
        }
        assertError(send("GET", "/chat-rooms?afterMessageId=0", "Bearer author-session"), 400, "INVALID_REQUEST");
        assertError(send("GET", path + "?afterMessageId=0", null), 401, "UNAUTHORIZED");
        assertError(send("GET", path + "?afterMessageId=0", "Bearer other-session"), 403, "CHAT_ROOM_ACCESS_DENIED");
        assertError(send("GET", messagesPath(Long.MAX_VALUE) + "?afterMessageId=0", "Bearer author-session"),
                404, "CHAT_ROOM_NOT_FOUND");
        server.close();
        startServer(true);
        assertError(send("GET", path + "?afterMessageId=0", "Bearer author-session"),
                503, "AUTHENTICATION_UNAVAILABLE");
    }

    @Test
    void hidesSqlFailuresWithoutLeakingSessionOrTerminatingServer() throws Exception {
        fixture.rooms.execute("DROP TABLE chat_messages");
        for (String path : new String[]{"/chat-rooms", messagesPath(fixture.firstRoom),
                messagesPath(fixture.firstRoom) + "?afterMessageId=0"}) {
            var failure = send("GET", path, "Bearer author-session");
            assertError(failure, 500, "INTERNAL_SERVER_ERROR");
            assertFalse(failure.body().contains("SELECT"));
            assertFalse(failure.body().contains("author-session"));
        }
        assertEquals(200, send("GET", "/health", null).statusCode());
    }

    private String messagesPath(long roomId) {
        return "/chat-rooms/" + roomId + "/messages";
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
    }
}
