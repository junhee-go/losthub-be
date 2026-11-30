package io.github.junheego.losthub;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.junheego.losthub.config.Database;
import io.github.junheego.losthub.config.DatabaseConfig;
import io.github.junheego.losthub.config.ServerConfig;
import io.github.junheego.losthub.controller.HealthController;
import io.github.junheego.losthub.controller.ChatRoomController;
import io.github.junheego.losthub.controller.ChatHistoryController;
import io.github.junheego.losthub.controller.JsonResponseWriter;
import io.github.junheego.losthub.controller.PostImageController;
import io.github.junheego.losthub.router.Router;
import io.github.junheego.losthub.server.JettyServer;
import io.github.junheego.losthub.repository.ChatRoomRepository;
import io.github.junheego.losthub.repository.ChatHistoryRepository;
import io.github.junheego.losthub.repository.PostChatRepository;
import io.github.junheego.losthub.service.ChatRoomService;
import io.github.junheego.losthub.service.ChatHistoryService;
import io.github.junheego.losthub.service.ChatMessageService;
import io.github.junheego.losthub.service.PostImageService;
import io.github.junheego.losthub.storage.ObjectStorage;
import io.github.junheego.losthub.storage.S3ObjectStorage;
import io.github.junheego.losthub.websocket.ChatWebSocketHandler;
import io.github.junheego.losthub.session.SessionResolver;
import io.github.junheego.losthub.session.SessionManager;
import io.github.junheego.losthub.service.AuthService;
import io.github.junheego.losthub.service.PostService;
import io.github.junheego.losthub.service.PasswordHasher;
import io.github.junheego.losthub.service.UserSessionResolver;
import io.github.junheego.losthub.repository.UserRepository;
import io.github.junheego.losthub.repository.PostRepository;
import io.github.junheego.losthub.controller.AuthController;
import io.github.junheego.losthub.controller.PostController;
import io.github.junheego.losthub.controller.JsonRequestReader;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneId;

/**
 * LostHub 백엔드 서버의 실행 진입점이다.
 *
 * <p>환경변수에서 서버와 데이터베이스 설정을 읽고 Flyway 마이그레이션을 적용한 뒤 HTTP
 * 구성 요소를 조립한다. 프로세스 종료 시 Jetty와 JDBC 연결 풀이 정상 종료되도록
 * shutdown hook을 등록한다.</p>
 */
public final class LostHubServer {

    private LostHubServer() {
    }

    /**
     * LostHub 백엔드 서버를 시작하고 종료될 때까지 대기한다.
     *
     * @param args 현재 사용하지 않는 명령행 인자
     * @throws Exception 서버 시작 또는 대기 중 오류가 발생한 경우
     */
    public static void main(String[] args) throws Exception {
        ServerConfig serverConfig = ServerConfig.fromEnvironment();
        DatabaseConfig databaseConfig = DatabaseConfig.fromEnvironment();

        try (Database database = Database.open(databaseConfig);
             ObjectStorage objects = S3ObjectStorage.fromEnvironment()) {
            ObjectMapper objectMapper = new ObjectMapper();
            JsonResponseWriter responseWriter = new JsonResponseWriter(objectMapper);
            JsonRequestReader requestReader = new JsonRequestReader(objectMapper);
            HealthController healthController = new HealthController(responseWriter);
            Clock clock = Clock.system(ZoneId.of("Asia/Seoul"));
            SessionManager sessions = new SessionManager(clock, Duration.ofHours(2));
            UserRepository users = new UserRepository();
            SessionResolver sessionResolver = new UserSessionResolver(sessions, database.dataSource(), users);
            AuthController authController = new AuthController(
                    new AuthService(database.dataSource(), users, sessions, sessionResolver, new PasswordHasher(), clock),
                    requestReader, responseWriter);
            PostController postController = new PostController(
                    new PostService(database.dataSource(), new PostRepository(), sessionResolver, clock),
                    requestReader, responseWriter, clock);
            ChatRoomService chatRoomService = new ChatRoomService(
                    database.dataSource(), sessionResolver,
                    new PostChatRepository(), new ChatRoomRepository(), users
            );
            ChatRoomController chatRoomController = new ChatRoomController(chatRoomService, responseWriter);
            ChatHistoryService chatHistoryService = new ChatHistoryService(
                    database.dataSource(), sessionResolver, new ChatHistoryRepository()
            );
            ChatHistoryController chatHistoryController = new ChatHistoryController(chatHistoryService, responseWriter);
            PostImageService imageService = new PostImageService(database.dataSource(), sessionResolver, objects);
            Router router = new Router(healthController, responseWriter, chatRoomController, chatHistoryController,
                    new PostImageController(imageService, responseWriter), authController, postController);
            ChatWebSocketHandler chatWebSocket = new ChatWebSocketHandler(
                    new ChatMessageService(database.dataSource(), sessionResolver), objectMapper, responseWriter
            );
            JettyServer server = new JettyServer(serverConfig, router, chatWebSocket);
            Thread shutdownHook = new Thread(
                    () -> stopApplication(server, imageService, objects, database),
                    "losthub-shutdown"
            );
            boolean shutdownHookRegistered = false;

            try {
                server.start();
                imageService.startCleanup();
                Runtime.getRuntime().addShutdownHook(shutdownHook);
                shutdownHookRegistered = true;
                System.out.printf(
                        "LostHub server started on %s:%d%n",
                        serverConfig.host(),
                        server.localPort()
                );
                server.join();
            } finally {
                if (shutdownHookRegistered) {
                    removeShutdownHook(shutdownHook);
                }
                try { server.stop(); }
                finally { imageService.close(); }
            }
        }
    }

    private static void stopApplication(JettyServer server, PostImageService images, ObjectStorage objects, Database database) {
        stopServer(server);
        images.close();
        objects.close();
        database.close();
    }

    private static void stopServer(JettyServer server) {
        try {
            server.stop();
        } catch (Exception exception) {
            System.err.println("Failed to stop LostHub server: " + exception.getMessage());
        }
    }

    private static void removeShutdownHook(Thread shutdownHook) {
        try {
            Runtime.getRuntime().removeShutdownHook(shutdownHook);
        } catch (IllegalStateException ignored) {
            // The JVM is already shutting down and is executing the registered hook.
        }
    }
}
