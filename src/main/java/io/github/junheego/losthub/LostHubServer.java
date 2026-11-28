package io.github.junheego.losthub;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.junheego.losthub.config.ServerConfig;
import io.github.junheego.losthub.controller.HealthController;
import io.github.junheego.losthub.controller.JsonResponseWriter;
import io.github.junheego.losthub.router.Router;
import io.github.junheego.losthub.server.JettyServer;

/**
 * LostHub 백엔드 서버의 실행 진입점이다.
 *
 * <p>환경변수에서 서버 설정을 읽고 HTTP 구성 요소를 조립한 뒤, 프로세스 종료 시 Jetty가
 * 정상 종료되도록 shutdown hook을 등록한다.</p>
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
        ServerConfig config = ServerConfig.fromEnvironment();
        JsonResponseWriter responseWriter = new JsonResponseWriter(new ObjectMapper());
        HealthController healthController = new HealthController(responseWriter);
        Router router = new Router(healthController, responseWriter);
        JettyServer server = new JettyServer(config, router);

        Thread shutdownHook = new Thread(() -> stopServer(server), "losthub-shutdown");

        server.start();
        Runtime.getRuntime().addShutdownHook(shutdownHook);
        System.out.printf("LostHub server started on %s:%d%n", config.host(), server.localPort());

        try {
            server.join();
        } finally {
            removeShutdownHook(shutdownHook);
            server.stop();
        }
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
