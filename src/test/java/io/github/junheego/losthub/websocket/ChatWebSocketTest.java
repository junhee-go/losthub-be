package io.github.junheego.losthub.websocket;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.junheego.losthub.config.ServerConfig;
import io.github.junheego.losthub.controller.HealthController;
import io.github.junheego.losthub.controller.JsonResponseWriter;
import io.github.junheego.losthub.router.Router;
import io.github.junheego.losthub.server.JettyServer;
import io.github.junheego.losthub.service.ChatMessageService;
import io.github.junheego.losthub.support.ChatHistoryFixture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.lang.reflect.Proxy;
import java.lang.reflect.InvocationTargetException;
import java.sql.Connection;
import java.sql.SQLException;
import javax.sql.DataSource;
import java.nio.ByteBuffer;
import java.util.OptionalLong;
import java.util.Set;
import java.util.HashSet;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

class ChatWebSocketTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final ConcurrentHashMap<String, Long> sessions = new ConcurrentHashMap<>();
    private final HttpClient http = HttpClient.newHttpClient();
    private ChatHistoryFixture fixture;
    private JettyServer server;
    private volatile boolean failCommit;
    private volatile CountDownLatch commitEntered;
    private volatile CountDownLatch releaseCommit;

    @BeforeEach
    void start() throws Exception {
        fixture = new ChatHistoryFixture();
        sessions.put("author", 1L);
        sessions.put("inquirer", 2L);
        sessions.put("outsider", 5L);
        var writer = new JsonResponseWriter(mapper);
        var service = new ChatMessageService(controlledDataSource(), token -> {
            Long user = sessions.get(token);
            return user == null ? OptionalLong.empty() : OptionalLong.of(user);
        });
        var handler = new ChatWebSocketHandler(service, mapper, writer);
        server = new JettyServer(new ServerConfig("127.0.0.1", 0),
                new Router(new HealthController(writer), writer), handler);
        server.start();
    }

    @AfterEach
    void stop() throws Exception {
        if (server != null) server.close();
        if (fixture != null) fixture.close();
    }

    @Test
    void broadcastsCommittedMessageOnlyToRoomAndRetryOnlyToSender() throws Exception {
        var sender = connect("inquirer", fixture.firstRoom);
        var author = connect("author", fixture.firstRoom);
        var otherRoom = connect("author", fixture.newestRoom);
        sender.send("r1", "hello");
        JsonNode sent = sender.next();
        assertEquals("MESSAGE_CREATED", sent.path("type").asText());
        assertEquals(sent, author.next());
        assertEquals(1, fixture.messageCount());
        assertTrue(sent.path("message").path("messageId").asLong() > 0);
        assertNull(otherRoom.events.poll(150, TimeUnit.MILLISECONDS));
        sender.send("r1", "hello");
        assertEquals(sent, sender.next());
        assertNull(author.events.poll(150, TimeUnit.MILLISECONDS));
        sender.send("r1", "changed");
        assertEquals("MESSAGE_REQUEST_CONFLICT", sender.next().path("code").asText());
        assertEquals(1, fixture.messageCount());
    }

    @Test
    void rejectsUnauthenticatedAndNonparticipantHandshakes() throws Exception {
        assertHandshake(null, fixture.firstRoom, "", 401);
        assertHandshake("outsider", fixture.firstRoom, "", 403);
        assertHandshake("author", Long.MAX_VALUE, "", 404);
        assertHandshake("author", fixture.firstRoom, "?session=secret", 400);
    }

    @Test
    void rejectsMalformedAndForgedPayloadsAndReadonlyWrites() throws Exception {
        var client = connect("inquirer", fixture.firstRoom);
        for (String text : new String[]{"not json", "{}", "{\"type\":\"SEND_MESSAGE\",\"requestId\":\"x\",\"content\":\"a\",\"senderId\":1}",
                "{\"type\":\"SEND_MESSAGE\",\"requestId\":\"x\",\"content\":\"a\",\"content\":\"b\"}",
                "{\"type\":\"SEND_MESSAGE\",\"requestId\":\"x\",\"content\":\"a\"} {}"}) {
            client.socket.sendText(text, true).get(5, TimeUnit.SECONDS);
            assertEquals("INVALID_REQUEST", client.next().path("code").asText());
        }
        fixture.rooms.execute("UPDATE posts SET status='COMPLETED' WHERE id=10");
        client.send("readonly", "no");
        assertEquals("POST_NOT_ACTIVE", client.next().path("code").asText());
        connect("author", fixture.firstRoom);
        assertEquals(0, fixture.messageCount());
    }

    @Test
    void revokesRecipientAndSenderBeforeFurtherDeliveryOrWrites() throws Exception {
        var sender = connect("inquirer", fixture.firstRoom);
        var recipient = connect("author", fixture.firstRoom);
        sessions.remove("author");
        sender.send("first", "hello");
        sender.next();
        assertEquals(1008, recipient.closed.get(5, TimeUnit.SECONDS));
        assertTrue(recipient.events.isEmpty());
        sessions.remove("inquirer");
        sender.send("second", "denied");
        assertEquals(1008, sender.closed.get(5, TimeUnit.SECONDS));
        assertEquals(1, fixture.messageCount());
    }

    @Test
    void databaseFailureNeverBroadcastsAndSubsequentRequestCanRecover() throws Exception {
        var sender = connect("inquirer", fixture.firstRoom);
        var recipient = connect("author", fixture.firstRoom);
        fixture.rooms.execute("ALTER TABLE chat_messages ADD CONSTRAINT forced_failure CHECK (sender_id <> 2)");
        sender.send("fail", "not saved");
        assertEquals("INTERNAL_SERVER_ERROR", sender.next().path("code").asText());
        assertEquals(0, fixture.messageCount());
        assertNull(recipient.events.poll(150, TimeUnit.MILLISECONDS));
        fixture.rooms.execute("ALTER TABLE chat_messages DROP CONSTRAINT forced_failure");
        sender.send("fail", "not saved");
        assertEquals(sender.next(), recipient.next());
        assertEquals(1, fixture.messageCount());
    }

    @Test
    void noAcknowledgementBeforeCommitAndCommitFailureRollsBack() throws Exception {
        var sender = connect("inquirer", fixture.firstRoom);
        var recipient = connect("author", fixture.firstRoom);
        commitEntered = new CountDownLatch(1);
        releaseCommit = new CountDownLatch(1);
        failCommit = true;
        sender.send("commit", "pending");
        try {
            assertTrue(commitEntered.await(5, TimeUnit.SECONDS));
            assertTrue(sender.events.isEmpty());
            assertTrue(recipient.events.isEmpty());
            assertEquals(0, fixture.messageCount());
        } finally {
            releaseCommit.countDown();
        }
        assertEquals("INTERNAL_SERVER_ERROR", sender.next().path("code").asText());
        assertEquals(0, fixture.messageCount());
        assertNull(recipient.events.poll(150, TimeUnit.MILLISECONDS));
        failCommit = false;
        sender.send("commit", "pending");
        assertEquals(sender.next(), recipient.next());
        assertEquals(1, fixture.messageCount());
    }

    @Test
    void concurrentSendersUseSerializedOutputsWithoutLosingMessages() throws Exception {
        var one = connect("author", fixture.firstRoom);
        var two = connect("inquirer", fixture.firstRoom);
        for (int i = 0; i < 12; i++) {
            one.send("one" + i, "one");
            two.send("two" + i, "two");
        }
        Set<Long> ids = new HashSet<>();
        Set<Long> otherIds = new HashSet<>();
        for (int i = 0; i < 24; i++) {
            ids.add(one.next().path("message").path("messageId").asLong());
            otherIds.add(two.next().path("message").path("messageId").asLong());
        }
        assertEquals(24, ids.size());
        assertEquals(ids, otherIds);
        assertEquals(24, fixture.messageCount());
    }

    @Test
    void closesBinaryOversizedAndShutdownConnections() throws Exception {
        var binary = connect("author", fixture.firstRoom);
        binary.socket.sendBinary(ByteBuffer.wrap(new byte[]{1}), true).get(5, TimeUnit.SECONDS);
        assertEquals(1003, binary.closed.get(5, TimeUnit.SECONDS));
        var large = connect("author", fixture.firstRoom);
        large.socket.sendText("x".repeat(33_000), true).get(5, TimeUnit.SECONDS);
        assertEquals(1009, large.closed.get(5, TimeUnit.SECONDS));
        var normal = connect("author", fixture.firstRoom);
        server.stop();
        assertEquals(1001, normal.closed.get(5, TimeUnit.SECONDS));
        assertEquals(0, fixture.messageCount());
    }

    private Client connect(String token, long room) throws Exception {
        var client = new Client();
        client.socket = http.newWebSocketBuilder().header("Authorization", "Bearer " + token)
                .buildAsync(uri(room, ""), client).get(5, TimeUnit.SECONDS);
        return client;
    }

    private DataSource controlledDataSource() {
        return (DataSource) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{DataSource.class},
                (proxy, method, args) -> {
                    try {
                        Object result = method.invoke(fixture.rooms.dataSource, args);
                        if (!(result instanceof Connection connection)) return result;
                        return Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Connection.class},
                                (connectionProxy, operation, parameters) -> {
                                    if (operation.getName().equals("commit")) {
                                        if (commitEntered != null) {
                                            commitEntered.countDown();
                                            if (!releaseCommit.await(5, TimeUnit.SECONDS)) {
                                                throw new SQLException("Test commit timed out");
                                            }
                                        }
                                        if (failCommit) throw new SQLException("Test commit failure");
                                    }
                                    try {
                                        return operation.invoke(connection, parameters);
                                    } catch (InvocationTargetException failure) {
                                        throw failure.getCause();
                                    }
                                });
                    } catch (InvocationTargetException failure) {
                        throw failure.getCause();
                    }
                });
    }

    private URI uri(long room, String suffix) {
        return URI.create("ws://127.0.0.1:" + server.localPort() + "/ws/chat-rooms/" + room + suffix);
    }

    private void assertHandshake(String token, long room, String suffix, int status) {
        var builder = http.newWebSocketBuilder();
        if (token != null) builder.header("Authorization", "Bearer " + token);
        var failure = assertThrows(ExecutionException.class,
                () -> builder.buildAsync(uri(room, suffix), new Client()).get(5, TimeUnit.SECONDS));
        var handshake = assertInstanceOf(WebSocketHandshakeException.class, failure.getCause());
        assertEquals(status, handshake.getResponse().statusCode());
    }

    private final class Client implements WebSocket.Listener {
        private final BlockingQueue<String> events = new LinkedBlockingQueue<>();
        private final CompletableFuture<Integer> closed = new CompletableFuture<>();
        private final StringBuilder fragments = new StringBuilder();
        private WebSocket socket;

        @Override
        public void onOpen(WebSocket socket) { socket.request(1); }

        @Override
        public CompletionStage<?> onText(WebSocket socket, CharSequence data, boolean last) {
            fragments.append(data);
            if (last) {
                events.add(fragments.toString());
                fragments.setLength(0);
            }
            socket.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket socket, int status, String reason) {
            closed.complete(status);
            return null;
        }

        void send(String requestId, String content) throws Exception {
            socket.sendText(mapper.writeValueAsString(java.util.Map.of("type", "SEND_MESSAGE",
                    "requestId", requestId, "content", content)), true).get(5, TimeUnit.SECONDS);
        }

        JsonNode next() throws Exception {
            String event = events.poll(5, TimeUnit.SECONDS);
            assertNotNull(event, "Expected WebSocket event");
            return mapper.readTree(event);
        }
    }
}
