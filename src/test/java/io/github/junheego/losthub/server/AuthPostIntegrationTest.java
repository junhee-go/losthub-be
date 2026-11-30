package io.github.junheego.losthub.server;

import com.fasterxml.jackson.databind.*;
import com.zaxxer.hikari.*;
import io.github.junheego.losthub.config.ServerConfig;
import io.github.junheego.losthub.controller.*;
import io.github.junheego.losthub.dto.*;
import io.github.junheego.losthub.domain.*;
import io.github.junheego.losthub.exception.ApplicationException;
import io.github.junheego.losthub.repository.*;
import io.github.junheego.losthub.router.Router;
import io.github.junheego.losthub.service.*;
import io.github.junheego.losthub.session.*;
import io.github.junheego.losthub.websocket.ChatWebSocketHandler;
import java.util.concurrent.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import java.net.*;
import java.net.http.*;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

class AuthPostIntegrationTest {
    ObjectMapper mapper = new ObjectMapper();
    HikariDataSource db;
    JettyServer server;
    URI base;
    HttpClient client = HttpClient.newHttpClient();
    SessionManager sessions;
    SessionResolver resolver;
    UserRepository users = new UserRepository();
    PostRepository posts = new PostRepository();
    PostImageService imageService;
    io.github.junheego.losthub.support.PostImageFixture.MemoryStorage imageStorage;
    Clock clock = Clock.fixed(Instant.parse("2026-11-28T18:00:00Z"), ZoneId.of("Asia/Seoul"));

    @BeforeEach void start() throws Exception {
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;LOCK_TIMEOUT=10000");
        config.setUsername("sa"); config.setPassword(""); config.setMaximumPoolSize(8);
        db = new HikariDataSource(config);
        Flyway.configure().dataSource(db).locations("classpath:db/migration").load().migrate();
        sessions = new SessionManager(clock, Duration.ofHours(2));
        resolver = new UserSessionResolver(sessions, db, users);
        var writer = new JsonResponseWriter(mapper);
        var reader = new JsonRequestReader(mapper);
        var auth = new AuthController(new AuthService(db, users, sessions, resolver, new PasswordHasher(), clock), reader, writer);
        var post = new PostController(new PostService(db, posts, resolver, clock), reader, writer, clock);
        var chat = new ChatRoomController(new ChatRoomService(db, resolver, new PostChatRepository(), new ChatRoomRepository(), users), writer);
        var history = new ChatHistoryController(new ChatHistoryService(db, resolver, new ChatHistoryRepository()), writer);
        imageStorage = new io.github.junheego.losthub.support.PostImageFixture.MemoryStorage();
        imageService = new PostImageService(db, resolver, imageStorage);
        server = new JettyServer(new ServerConfig("127.0.0.1", 0), new Router(new HealthController(writer), writer, chat, history, new PostImageController(imageService, writer), auth, post),
                new ChatWebSocketHandler(new ChatMessageService(db, resolver), mapper, writer));
        server.start(); base = URI.create("http://127.0.0.1:" + server.localPort());
    }
    @AfterEach void stop() throws Exception { try { server.close(); } finally { imageService.close(); db.close(); } }
    HttpResponse<String> send(String method, String path, String body, String session) throws Exception {
        var request = HttpRequest.newBuilder(base.resolve(path)).header("Content-Type", "application/json");
        if (session != null) request.header("Authorization", "Bearer " + session);
        request.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
    JsonNode json(HttpResponse<String> r) throws Exception { return mapper.readTree(r.body()); }
    void error(HttpResponse<String> r, int status, String code) throws Exception {
        assertEquals(status, r.statusCode(), r.body()); assertEquals(code, json(r).get("code").asText()); assertEquals(2, json(r).size());
    }
    String account(String name) throws Exception {
        var signup = send("POST", "/auth/signup", "{\"username\":\"" + name + "\",\"password\":\"example123\"}", null);
        assertEquals(201, signup.statusCode(), signup.body());
        var login = send("POST", "/auth/login", "{\"username\":\"" + name.toUpperCase(Locale.ROOT) + "\",\"password\":\"example123\"}", null);
        assertEquals(200, login.statusCode(), login.body()); return json(login).get("sessionId").asText();
    }
    long create(String sid, String body) throws Exception {
        var result = send("POST", "/posts", body, sid); assertEquals(201, result.statusCode(), result.body()); return json(result).get("postId").asLong();
    }
    @Test void signupValidationNormalizationHashAndLogout() throws Exception {
        String sid = account("Junseo");
        try (Connection c = db.getConnection()) {
            User user = users.findByUsername(c, "junseo").orElseThrow();
            assertTrue(user.getUserId() > 0); assertNotEquals("example123", user.getPasswordHash());
            assertTrue(new PasswordHasher().matches("example123", user.getPasswordHash()));
        }
        error(send("POST", "/auth/signup", "{\"username\":\"JUNSEO\",\"password\":\"example123\"}", null), 409, "USERNAME_ALREADY_EXISTS");
        error(send("POST", "/auth/signup", "{\"username\":\"a!\",\"password\":\"example123\"}", null), 400, "INVALID_REQUEST");
        error(send("POST", "/auth/signup", "{\"username\":\"valid\",\"password\":\"has space\"}", null), 400, "INVALID_REQUEST");
        error(send("POST", "/auth/login", "{\"username\":\"junseo\",\"password\":\"wrong123\"}", null), 401, "UNAUTHORIZED");
        assertEquals(200, send("POST", "/auth/logout", null, sid).statusCode());
        error(send("GET", "/posts", null, sid), 401, "UNAUTHORIZED");
        error(send("GET", "/chat-rooms", null, sid), 401, "UNAUTHORIZED");
    }
    @Test void postResponsesShowTheAuthorsUsernameInsteadOfTheViewers() throws Exception {
        String author = account("Junseo"), viewer = account("junhee");
        var created = send("POST", "/posts", "{\"itemName\":\"지갑\"}", author);
        assertEquals(201, created.statusCode(), created.body());
        JsonNode own = json(created);
        long id = own.get("postId").asLong();
        assertEquals("junseo", own.path("authorUsername").asText());
        long other = create(viewer, "{\"itemName\":\"우산\"}");
        JsonNode detail = json(send("GET", "/posts/" + id, null, viewer));
        assertEquals("junseo", detail.path("authorUsername").asText());
        assertEquals(own.get("authorId"), detail.get("authorId"));
        assertFalse(detail.has("password")); assertFalse(detail.has("passwordHash"));
        JsonNode found = json(send("GET", "/posts", null, viewer));
        assertEquals("junhee", found.get(0).path("authorUsername").asText());
        assertEquals(other, found.get(0).path("postId").asLong());
        assertEquals("junseo", found.get(1).path("authorUsername").asText());
        assertEquals("junseo", json(send("GET", "/posts/mine", null, author)).get(0).path("authorUsername").asText());
        assertTrue(json(send("GET", "/posts?keyword=notfound", null, viewer)).isEmpty());
        var updated = send("PUT", "/posts/" + id, "{\"itemName\":\"갈색 지갑\"}", author);
        assertEquals(200, updated.statusCode(), updated.body());
        assertEquals("junseo", json(updated).path("authorUsername").asText());
        error(send("POST", "/posts", "{\"itemName\":\"가짜\",\"authorUsername\":\"junhee\"}", author), 400, "INVALID_REQUEST");
        assertEquals(200, send("POST", "/posts/" + id + "/complete", null, author).statusCode());
        assertEquals("junseo", json(send("GET", "/posts/" + id, null, viewer)).path("authorUsername").asText());
        error(send("GET", "/posts/" + id, null, null), 401, "UNAUTHORIZED");
        assertEquals(200, send("DELETE", "/posts/" + id, null, author).statusCode());
        error(send("GET", "/posts/" + id, null, viewer), 404, "POST_NOT_FOUND");
    }
    @Test void defaultsExplicitClearedDateAndIsoTimestamp() throws Exception {
        String sid = account("junseo");
        long first = create(sid, "{\"itemName\":\"에어팟\"}");
        JsonNode p = json(send("GET", "/posts/" + first, null, sid));
        assertEquals("2026-11-29", p.get("eventDate").asText()); assertEquals("FOUND", p.get("type").asText());
        assertEquals("미지정", p.get("category").asText()); assertEquals("2026-11-28T18:00:00Z", p.get("createdAt").asText());
        assertTrue(p.get("imageUrls").isEmpty()); assertFalse(p.has("version"));
        long cleared = create(sid, "{\"itemName\":\"지갑\",\"eventDate\":null}");
        assertTrue(json(send("GET", "/posts/" + cleared, null, sid)).get("eventDate").isNull());
        assertEquals(1, json(send("GET", "/posts?startDate=2026-11-29&endDate=2026-11-29", null, sid)).size());
    }
    @Test void allFiltersKeywordAndStableLatestOrder() throws Exception {
        String sid = account("junseo");
        long first = create(sid, "{\"itemName\":\"AirPods\",\"type\":\"LOST\",\"category\":\"전자기기\",\"location\":\"도서관\",\"features\":\"검은 케이스\",\"eventDate\":\"2026-11-20\"}");
        long last = create(sid, "{\"itemName\":\"100%_물건\",\"description\":\"검은 케이스\",\"eventDate\":null}");
        assertEquals(last, json(send("GET", "/posts", null, sid)).get(0).get("postId").asLong());
        assertEquals(1, json(send("GET", "/posts?keyword=AIRPODS&type=LOST&category=" + enc("전자기기") + "&location=" + enc("도서관") + "&startDate=2026-11-20&endDate=2026-11-20", null, sid)).size());
        assertEquals(2, json(send("GET", "/posts?keyword=" + enc("검은\t케이스"), null, sid)).size());
        assertEquals(1, json(send("GET", "/posts?keyword=%25_", null, sid)).size());
        assertEquals(0, json(send("GET", "/posts?keyword=missing", null, sid)).size());
        error(send("GET", "/posts?startDate=2026-11-21&endDate=2026-11-20", null, sid), 400, "INVALID_REQUEST");
        assertTrue(first < last);
    }
    @Test void authorOnlyUpdatesCompletionSoftDeletionAndChatReadOnly() throws Exception {
        String author = account("junseo"), inquirer = account("junhee"), other = account("other_user");
        long id = create(author, "{\"itemName\":\"지갑\"}");
        var room = send("POST", "/posts/" + id + "/chat-room", null, inquirer);
        assertEquals(201, room.statusCode(), room.body()); assertFalse(json(room).get("readOnly").asBoolean());
        error(send("PUT", "/posts/" + id, "{\"itemName\":\"수정\"}", inquirer), 403, "POST_ACCESS_DENIED");
        error(send("POST", "/posts/" + id + "/complete", null, inquirer), 403, "POST_ACCESS_DENIED");
        error(send("DELETE", "/posts/" + id, null, inquirer), 403, "POST_ACCESS_DENIED");
        error(send("PUT", "/posts/" + id, "{\"itemName\":\"수정\",\"type\":\"LOST\"}", author), 400, "INVALID_REQUEST");
        assertEquals(200, send("PUT", "/posts/" + id, "{\"itemName\":\"갈색 지갑\"}", author).statusCode());
        assertEquals(200, send("POST", "/posts/" + id + "/complete", null, author).statusCode());
        assertEquals(0, json(send("GET", "/posts", null, author)).size());
        assertEquals("COMPLETED", json(send("GET", "/posts/" + id, null, author)).get("status").asText());
        assertEquals(1, json(send("GET", "/posts/mine", null, author)).size());
        error(send("PUT", "/posts/" + id, "{\"itemName\":\"수정\"}", author), 409, "POST_NOT_ACTIVE");
        error(send("POST", "/posts/" + id + "/complete", null, author), 409, "POST_NOT_ACTIVE");
        error(send("POST", "/posts/" + id + "/chat-room", null, other), 409, "POST_NOT_ACTIVE");
        assertTrue(json(send("POST", "/posts/" + id + "/chat-room", null, inquirer)).get("readOnly").asBoolean());
        assertEquals(200, send("DELETE", "/posts/" + id, null, author).statusCode());
        error(send("GET", "/posts/" + id, null, author), 404, "POST_NOT_FOUND");
        assertEquals(0, json(send("GET", "/posts/mine", null, author)).size());
        assertTrue(json(send("POST", "/posts/" + id + "/chat-room", null, inquirer)).get("readOnly").asBoolean());
        var rooms = json(send("GET", "/chat-rooms", null, inquirer)); assertEquals(1, rooms.get("rooms").size());
        try (Connection c = db.getConnection()) { assertNotNull(posts.findById(c, id).orElseThrow().getDeletedAt()); }
    }
    @Test void malformedJsonDatesIdentityAndBearerAreRejected() throws Exception {
        String sid = account("junseo");
        for (String body : List.of("[]", "{} {}", "{", "{\"username\":\"first\",\"username\":\"second\"}", "{\"username\":17}"))
            error(send("POST", "/auth/signup", body, null), 400, "INVALID_REQUEST");
        for (String body : List.of("{\"itemName\":\"  \"}", "{\"itemName\":\"물건\",\"authorId\":999}", "{\"itemName\":\"물건\",\"eventDate\":\"2026-02-30\"}", "{\"itemName\":\"물건\",\"type\":\"OTHER\"}"))
            error(send("POST", "/posts", body, sid), 400, "INVALID_REQUEST");
        error(send("GET", "/posts?type=LOST&type=FOUND", null, sid), 400, "INVALID_REQUEST");
        error(send("GET", "/posts/9223372036854775808", null, sid), 400, "INVALID_REQUEST");
        error(send("GET", "/posts", null, null), 401, "UNAUTHORIZED");
        var duplicate = HttpRequest.newBuilder(base.resolve("/posts")).header("Authorization", "Bearer " + sid).header("Authorization", "Bearer other").GET().build();
        error(client.send(duplicate, HttpResponse.BodyHandlers.ofString()), 401, "UNAUTHORIZED");
        assertEquals(405, send("PATCH", "/posts/1", null, sid).statusCode());
        assertEquals(200, send("GET", "/health", null, null).statusCode());
    }
    @Test void databaseUniqueAndVersionUpdatesAreEnforced() throws Exception {
        String sid = account("junseo"); long id = create(sid, "{\"itemName\":\"물건\"}");
        try (Connection c = db.getConnection()) {
            Post stale = posts.findById(c, id).orElseThrow();
            assertEquals(200, send("POST", "/posts/" + id + "/complete", null, sid).statusCode());
            assertFalse(posts.update(c, stale));
            assertThrows(SQLException.class, () -> users.save(c, new User(0, "junseo", "hash", LocalDateTime.now())));
        }
    }
    @Test void expiredRestartedAndDeletedUserSessionsAreInvalid() throws Exception {
        AtomicReference<Instant> now = new AtomicReference<>(clock.instant());
        Clock moving = new Clock() {
            public ZoneId getZone() { return ZoneOffset.UTC; }
            public Clock withZone(ZoneId zone) { return this; }
            public Instant instant() { return now.get(); }
        };
        SessionManager manager = new SessionManager(moving, Duration.ofHours(1));
        String id = manager.createSession(17); assertEquals(17, manager.resolveUserId(id).orElseThrow());
        now.set(now.get().plus(Duration.ofHours(1))); assertTrue(manager.resolveUserId(id).isEmpty());
        assertTrue(new SessionManager(moving, Duration.ofHours(1)).resolveUserId(id).isEmpty());
        String sid = account("junseo");
        try (Connection c = db.getConnection(); Statement s = c.createStatement()) { s.execute("DELETE FROM users"); }
        error(send("GET", "/posts", null, sid), 401, "UNAUTHORIZED");
    }
    @Test void internalDatabaseErrorsStaySecretAndServerSurvives() throws Exception {
        String sid = account("junseo");
        try (Connection c = db.getConnection(); Statement s = c.createStatement()) { s.execute("DROP TABLE posts"); }
        var result = send("GET", "/posts", null, sid); error(result, 500, "INTERNAL_SERVER_ERROR");
        assertFalse(result.body().contains("SELECT")); assertFalse(result.body().contains(sid));
        assertEquals(200, send("GET", "/health", null, null).statusCode());
    }
    @Test void realLoginSessionsWorkForWebSocketRecoveryAndRevocation() throws Exception {
        String author = account("junseo"), inquirer = account("junhee");
        long id = create(author, "{\"itemName\":\"지갑\"}");
        long roomId = json(send("POST", "/posts/" + id + "/chat-room", null, inquirer)).get("roomId").asLong();
        var events = new LinkedBlockingQueue<String>();
        WebSocket.Listener listener = new WebSocket.Listener() {
            StringBuilder text = new StringBuilder();
            public void onOpen(WebSocket socket) { socket.request(1); }
            public CompletionStage<?> onText(WebSocket socket, CharSequence data, boolean last) {
                text.append(data);
                if (last) { events.add(text.toString()); text.setLength(0); }
                socket.request(1); return null;
            }
        };
        WebSocket socket = client.newWebSocketBuilder().header("Authorization", "Bearer " + inquirer)
                .buildAsync(URI.create("ws://127.0.0.1:" + server.localPort() + "/ws/chat-rooms/" + roomId), listener)
                .get(5, TimeUnit.SECONDS);
        try {
            socket.sendText("{\"type\":\"SEND_MESSAGE\",\"requestId\":\"real-session\",\"content\":\"안녕하세요\"}", true).get(5, TimeUnit.SECONDS);
            String event = events.poll(5, TimeUnit.SECONDS); assertNotNull(event);
            assertEquals("MESSAGE_CREATED", mapper.readTree(event).get("type").asText());
            JsonNode recovered = json(send("GET", "/chat-rooms/" + roomId + "/messages?afterMessageId=0", null, author));
            assertEquals(1, recovered.get("messages").size());
            assertEquals("안녕하세요", recovered.get("messages").get(0).get("content").asText());
            assertEquals(200, send("POST", "/posts/" + id + "/complete", null, author).statusCode());
            socket.sendText("{\"type\":\"SEND_MESSAGE\",\"requestId\":\"after-complete\",\"content\":\"차단\"}", true).get(5, TimeUnit.SECONDS);
            String readonly = events.poll(5, TimeUnit.SECONDS); assertNotNull(readonly);
            assertEquals("POST_NOT_ACTIVE", mapper.readTree(readonly).get("code").asText());
            assertEquals(200, send("POST", "/auth/logout", null, inquirer).statusCode());
            error(send("GET", "/chat-rooms", null, inquirer), 401, "UNAUTHORIZED");
            var failure = assertThrows(ExecutionException.class, () -> client.newWebSocketBuilder()
                    .header("Authorization", "Bearer " + inquirer)
                    .buildAsync(URI.create("ws://127.0.0.1:" + server.localPort() + "/ws/chat-rooms/" + roomId), listener)
                    .get(5, TimeUnit.SECONDS));
            assertEquals(401, assertInstanceOf(WebSocketHandshakeException.class, failure.getCause()).getResponse().statusCode());
        } finally { socket.abort(); }
    }
    @Test void realLoginSessionsAuthorizeImagesAndPreserveMetadataAfterSoftDelete() throws Exception {
        String author = account("junseo"), viewer = account("junhee");
        long postId = create(author, "{\"itemName\":\"지갑\"}");
        String path = "/posts/" + postId + "/images";
        byte[] png = io.github.junheego.losthub.support.PostImageFixture.image("png");
        var denied = uploadImage(path, viewer, png);
        error(denied, 403, "POST_ACCESS_DENIED");
        var upload = uploadImage(path, author, png);
        assertEquals(201, upload.statusCode(), upload.body());
        String imageUrl = json(upload).get("url").asText();
        assertEquals(1, json(send("GET", path, null, viewer)).get("images").size());
        var read = client.send(HttpRequest.newBuilder(base.resolve(imageUrl))
                .header("Authorization", "Bearer " + viewer).GET().build(), HttpResponse.BodyHandlers.ofByteArray());
        assertEquals(200, read.statusCode());
        assertEquals("image/png", read.headers().firstValue("Content-Type").orElseThrow());
        assertEquals(200, send("POST", "/posts/" + postId + "/complete", null, author).statusCode());
        error(uploadImage(path, author, png), 409, "POST_NOT_ACTIVE");
        assertEquals(200, send("GET", path, null, viewer).statusCode());
        assertEquals(200, send("POST", "/auth/logout", null, viewer).statusCode());
        error(send("GET", path, null, viewer), 401, "UNAUTHORIZED");
        assertEquals(200, send("DELETE", "/posts/" + postId, null, author).statusCode());
        error(send("GET", imageUrl, null, author), 404, "POST_NOT_FOUND");
        try (var c = db.getConnection(); var s = c.createStatement(); var r = s.executeQuery("SELECT COUNT(*) FROM post_images WHERE state='READY'")) {
            assertTrue(r.next()); assertEquals(1, r.getInt(1));
        }
        assertEquals(1, imageStorage.objects.size());
    }
    private HttpResponse<String> uploadImage(String path, String sid, byte[] image) throws Exception {
        var request = HttpRequest.newBuilder(base.resolve(path)).header("Content-Type", "image/png")
                .header("X-File-Name", "photo.png").header("Authorization", "Bearer " + sid)
                .POST(HttpRequest.BodyPublishers.ofByteArray(image)).build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }
    private static String enc(String value) { return URLEncoder.encode(value, java.nio.charset.StandardCharsets.UTF_8); }
}
