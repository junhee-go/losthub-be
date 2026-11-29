package io.github.junheego.losthub.websocket;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.junheego.losthub.controller.ApplicationErrorMapper;
import io.github.junheego.losthub.controller.JsonResponseWriter;
import io.github.junheego.losthub.dto.ErrorResponse;
import io.github.junheego.losthub.exception.ApplicationException;
import io.github.junheego.losthub.service.ChatMessageService;
import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.util.Callback;
import org.eclipse.jetty.websocket.api.Session;
import org.eclipse.jetty.websocket.server.ServerUpgradeRequest;
import org.eclipse.jetty.websocket.server.ServerUpgradeResponse;
import org.eclipse.jetty.websocket.server.WebSocketCreator;

import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

/**
 * 방별 WebSocket 연결·메시지·종료를 처리하고 서비스가 커밋한 메시지만 전달한다.
 *
 * <p>단일 서버 인스턴스의 연결만 관리한다. JDBC 작업은 크기가 제한된 작업 풀에서 처리하며,
 * 각 연결은 한 번에 한 입력만 처리하고 출력은 제한된 큐로 직렬화한다.</p>
 */
public final class ChatWebSocketHandler implements WebSocketCreator, AutoCloseable {
    private static final Pattern PATH = Pattern.compile("/ws/chat-rooms/([0-9]{1,19})");
    private static final int MAX_OUTBOUND_QUEUE = 64;
    private final ChatMessageService service;
    private final JsonResponseWriter writer;
    private final ChatWebSocketCodec codec;
    private final ConcurrentHashMap<Long, Set<Client>> clients = new ConcurrentHashMap<>();
    private final AtomicBoolean stopping = new AtomicBoolean();
    private final ThreadPoolExecutor workers = new ThreadPoolExecutor(4, 4, 0, TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(128), new ThreadPoolExecutor.AbortPolicy());

    /**
     * 메시지 서비스와 공통 JSON 설정을 연결한다.
     * @param service 인증·권한·저장을 수행하는 서비스
     * @param mapper 공통 Jackson mapper
     * @param writer HTTP handshake 오류 writer
     */
    public ChatWebSocketHandler(ChatMessageService service, ObjectMapper mapper, JsonResponseWriter writer) {
        this.service = Objects.requireNonNull(service, "service");
        this.writer = Objects.requireNonNull(writer, "writer");
        this.codec = new ChatWebSocketCodec(Objects.requireNonNull(mapper, "mapper"));
    }

    /**
     * Bearer 인증과 방 참여 권한을 확인한 연결만 upgrade한다.
     * @param request upgrade 요청으로 세션은 URL 대신 Authorization 헤더에서 받는다
     * @param response upgrade 또는 JSON 오류 응답
     * @param callback HTTP 완료 callback
     * @return 인증한 연결 listener, 거부 시 {@code null}
     * @throws Exception HTTP 오류 응답 기록 실패 시
     */
    @Override
    public Object createWebSocket(ServerUpgradeRequest request, ServerUpgradeResponse response, Callback callback)
            throws Exception {
        response.getHeaders().put(HttpHeader.CACHE_CONTROL, "no-store");
        if (stopping.get()) {
            writer.write(response, callback, 503, new ErrorResponse("SERVER_STOPPING", "서버가 종료 중입니다."));
            return null;
        }
        try {
            var path = PATH.matcher(request.getHttpURI().getPath());
            if (!path.matches() || request.getHttpURI().getQuery() != null) {
                throw invalidPath();
            }
            long roomId;
            try {
                roomId = Long.parseLong(path.group(1));
            } catch (NumberFormatException failure) {
                throw invalidPath();
            }
            var headers = request.getHeaders().getValuesList(HttpHeader.AUTHORIZATION);
            String token = null;
            if (headers.size() == 1 && headers.get(0).regionMatches(true, 0, "Bearer ", 0, 7)) {
                token = headers.get(0).substring(7);
            }
            long userId = service.authorize(token, roomId);
            return new Client(token, userId, roomId);
        } catch (ApplicationException failure) {
            ApplicationErrorMapper.write(response, callback, failure, writer);
        } catch (Exception failure) {
            writer.write(response, callback, 500, new ErrorResponse("INTERNAL_SERVER_ERROR", "연결을 처리하지 못했습니다."));
        }
        return null;
    }

    /**
     * 모든 연결을 닫고 진행 중인 작업의 종료를 최대 10초 기다린다.
     * <p>종료 이후 새 작업은 받지 않으며, 이미 커밋한 메시지는 DB에 보존된다.</p>
     */
    @Override
    public synchronized void close() {
        if (!stopping.compareAndSet(false, true)) {
            return;
        }
        clients.values().forEach(group -> group.forEach(client -> client.terminate(1001, "Server stopping")));
        workers.shutdown();
        try {
            if (!workers.awaitTermination(5, TimeUnit.SECONDS)) {
                workers.shutdownNow();
                workers.awaitTermination(5, TimeUnit.SECONDS);
            }
        } catch (InterruptedException interrupted) {
            workers.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    private static ApplicationException invalidPath() {
        return new ApplicationException(ApplicationException.Reason.INVALID_REQUEST, "유효한 방 ID 경로가 필요합니다.");
    }

    /** Jetty가 공개 콜백으로 호출하는 방별 연결이며 외부에서 직접 생성할 수 없다. */
    public final class Client implements Session.Listener {
        private final String token;
        private final long userId;
        private final long roomId;
        private final AtomicBoolean closed = new AtomicBoolean();
        private final ArrayDeque<String> outbound = new ArrayDeque<>();
        private volatile Session session;
        private boolean sending;

        private Client(String token, long userId, long roomId) {
            this.token = token;
            this.userId = userId;
            this.roomId = roomId;
        }

        /**
         * 연결을 방에 등록하고 첫 입력을 요청한다.
         * @param session 열린 Jetty 연결
         */
        @Override
        public void onWebSocketOpen(Session session) {
            this.session = session;
            clients.compute(roomId, (id, group) -> {
                if (group == null) {
                    group = ConcurrentHashMap.newKeySet();
                }
                group.add(this);
                return group;
            });
            if (stopping.get()) {
                terminate(1001, "Server stopping");
                return;
            }
            session.demand();
        }

        /**
         * JSON 입력을 제한된 작업 큐에 전달한다.
         * @param text 수신한 JSON 문자열
         */
        @Override
        public void onWebSocketText(String text) {
            if (closed.get()) {
                return;
            }
            try {
                workers.execute(() -> process(text));
            } catch (RejectedExecutionException busy) {
                terminate(1013, "Server busy");
            }
        }

        private void process(String text) {
            String requestId = null;
            try {
                if (closed.get() || stopping.get()) {
                    return;
                }
                if (service.authorize(token, roomId) != userId) {
                    terminate(1008, "Session changed");
                    return;
                }
                var request = codec.decode(text);
                requestId = request.requestId();
                var result = service.send(token, roomId, requestId, request.content());
                String event = codec.message(requestId, result.message());
                if (result.created()) {
                    var group = clients.get(roomId);
                    if (group != null) {
                        group.forEach(client -> client.deliver(event));
                    }
                } else {
                    deliver(event);
                }
            } catch (ApplicationException failure) {
                if (failure.reason() == ApplicationException.Reason.UNAUTHORIZED
                        || failure.reason() == ApplicationException.Reason.CHAT_ROOM_ACCESS_DENIED
                        || failure.reason() == ApplicationException.Reason.AUTHENTICATION_UNAVAILABLE) {
                    terminate(1008, "Authentication required");
                } else {
                    sendError(requestId, failure.reason().name(), failure.getMessage());
                }
            } catch (Exception failure) {
                sendError(requestId, "INTERNAL_SERVER_ERROR", "메시지를 처리하지 못했습니다.");
            } finally {
                if (!closed.get() && !stopping.get()) {
                    session.demand();
                }
            }
        }

        private void deliver(String event) {
            if (closed.get()) {
                return;
            }
            try {
                if (service.authorize(token, roomId) != userId) {
                    terminate(1008, "Session changed");
                    return;
                }
                enqueue(event);
            } catch (Exception failure) {
                terminate(1008, "Authorization unavailable");
            }
        }

        private void sendError(String requestId, String code, String message) {
            try {
                enqueue(codec.error(requestId, code, message));
            } catch (Exception failure) {
                terminate(1011, "Response unavailable");
            }
        }

        private void enqueue(String event) {
            String first = null;
            boolean overflow;
            synchronized (outbound) {
                if (closed.get()) {
                    return;
                }
                overflow = outbound.size() >= MAX_OUTBOUND_QUEUE;
                if (!overflow) {
                    outbound.add(event);
                    if (!sending) {
                        sending = true;
                        first = outbound.poll();
                    }
                }
            }
            if (overflow) {
                terminate(1013, "Slow consumer");
            } else if (first != null) {
                write(first);
            }
        }

        private void write(String event) {
            try {
                session.sendText(event, org.eclipse.jetty.websocket.api.Callback.from(this::writeNext,
                        failure -> terminate(1011, "Delivery failed")));
            } catch (Exception failure) {
                terminate(1011, "Delivery failed");
            }
        }

        private void writeNext() {
            String next;
            synchronized (outbound) {
                next = closed.get() ? null : outbound.poll();
                if (next == null) {
                    sending = false;
                }
            }
            if (next != null) {
                write(next);
            }
        }

        /**
         * 지원하지 않는 바이너리 입력을 거부한다.
         * @param payload 바이너리 본문
         * @param callback 버퍼 반환 콜백
         */
        @Override
        public void onWebSocketBinary(ByteBuffer payload, org.eclipse.jetty.websocket.api.Callback callback) {
            callback.succeed();
            terminate(1003, "Text JSON required");
        }

        /**
         * 종료된 연결의 등록과 대기 출력을 정리한다.
         * @param statusCode 종료 코드
         * @param reason 종료 사유
         */
        @Override
        public void onWebSocketClose(int statusCode, String reason) {
            cleanup();
        }

        /**
         * 실패한 연결을 종료하고 등록을 정리한다.
         * @param failure 연결 실패 원인
         */
        @Override
        public void onWebSocketError(Throwable failure) {
            terminate(1011, "Connection failed");
        }

        private void terminate(int status, String reason) {
            if (cleanup() && session != null) {
                try {
                    session.close(status, reason, org.eclipse.jetty.websocket.api.Callback.NOOP);
                } catch (RuntimeException failure) {
                    session.disconnect();
                }
            }
        }

        private boolean cleanup() {
            if (!closed.compareAndSet(false, true)) {
                return false;
            }
            clients.computeIfPresent(roomId, (id, group) -> {
                group.remove(this);
                return group.isEmpty() ? null : group;
            });
            synchronized (outbound) {
                outbound.clear();
            }
            return true;
        }
    }
}
