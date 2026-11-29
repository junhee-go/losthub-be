package io.github.junheego.losthub.server;

import io.github.junheego.losthub.config.ServerConfig;
import io.github.junheego.losthub.websocket.ChatWebSocketHandler;
import org.eclipse.jetty.server.Handler;
import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;
import org.eclipse.jetty.websocket.server.WebSocketUpgradeHandler;
import org.eclipse.jetty.util.thread.Invocable;

import java.time.Duration;
import java.util.Objects;

/**
 * Embedded Jetty의 생성과 생명주기를 관리한다.
 *
 * <p>서버 종료 시 진행 중인 요청이 정리될 시간을 제공하며, 테스트에서는 포트 {@code 0}을 사용해
 * 운영체제가 충돌 없는 포트를 할당하도록 할 수 있다.</p>
 */
public final class JettyServer implements AutoCloseable {

    private static final long STOP_TIMEOUT_MILLIS = Duration.ofSeconds(40).toMillis();

    private final Server server;
    private final ServerConnector connector;
    private final ChatWebSocketHandler chatWebSocket;

    /**
     * 지정된 설정과 최상위 HTTP handler로 Jetty 서버를 구성한다.
     *
     * @param config 서버 바인딩 설정
     * @param handler 모든 HTTP 요청을 처리할 최상위 handler
     * @throws NullPointerException 설정 또는 handler가 {@code null}인 경우
     */
    public JettyServer(ServerConfig config, Handler handler) {
        this(config, handler, null);
    }

    /**
     * HTTP와 선택적 채팅 WebSocket을 함께 구성한다.
     * @param config 바인딩 설정
     * @param handler HTTP router
     * @param chatWebSocket 방별 WebSocket 처리기, 미사용이면 {@code null}
     */
    public JettyServer(ServerConfig config, Handler handler, ChatWebSocketHandler chatWebSocket) {
        Objects.requireNonNull(config, "config");
        Objects.requireNonNull(handler, "handler");

        server = new Server();
        server.setStopTimeout(STOP_TIMEOUT_MILLIS);
        this.chatWebSocket = chatWebSocket;
        if (chatWebSocket == null) {
            server.setHandler(handler);
        } else {
            var upgrades = WebSocketUpgradeHandler.from(server, container -> {
                container.setInvocationType(Invocable.InvocationType.BLOCKING);
                container.setMaxTextMessageSize(32_768);
                container.setIdleTimeout(Duration.ofMinutes(5));
                container.addMapping("/ws/chat-rooms/*", chatWebSocket);
            });
            upgrades.setHandler(handler);
            server.setHandler(upgrades);
        }

        connector = new ServerConnector(server);
        connector.setHost(config.host());
        connector.setPort(config.port());
        server.addConnector(connector);
    }

    /**
     * 서버를 시작해 HTTP 요청을 수신한다.
     *
     * @throws Exception Jetty가 시작되지 못한 경우
     */
    public void start() throws Exception {
        server.start();
    }

    /**
     * 서버가 종료될 때까지 현재 스레드를 대기시킨다.
     *
     * @throws InterruptedException 대기 중 현재 스레드가 중단된 경우
     */
    public void join() throws InterruptedException {
        server.join();
    }

    /**
     * 서버를 정상 종료한다. 이미 종료된 서버에는 추가 작업을 하지 않는다.
     *
     * @throws Exception Jetty 종료 처리에 실패한 경우
     */
    public void stop() throws Exception {
        if (chatWebSocket != null) {
            chatWebSocket.close();
        }
        if (!server.isStopped() && !server.isStopping()) {
            server.stop();
        }
    }

    /**
     * 서버가 실제로 수신 중인 포트를 반환한다.
     *
     * <p>포트 {@code 0}으로 구성한 경우 서버 시작 후 운영체제가 할당한 포트를 반환한다.</p>
     *
     * @return 실제 수신 포트, 시작 전이거나 종료된 경우 {@code -1}
     */
    public int localPort() {
        return connector.getLocalPort();
    }

    /**
     * 서버의 실행 여부를 반환한다.
     *
     * @return 서버가 시작되어 실행 중이면 {@code true}
     */
    public boolean isStarted() {
        return server.isStarted();
    }

    /**
     * try-with-resources에서 서버를 정상 종료한다.
     *
     * @throws Exception Jetty 종료 처리에 실패한 경우
     */
    @Override
    public void close() throws Exception {
        stop();
    }
}
