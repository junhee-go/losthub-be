package io.github.junheego.losthub.router;

import io.github.junheego.losthub.controller.HealthController;
import io.github.junheego.losthub.controller.ChatRoomController;
import io.github.junheego.losthub.controller.ChatHistoryController;
import io.github.junheego.losthub.controller.JsonResponseWriter;
import io.github.junheego.losthub.dto.ErrorResponse;
import io.github.junheego.losthub.exception.ApplicationException;
import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.http.HttpMethod;
import org.eclipse.jetty.http.HttpStatus;
import org.eclipse.jetty.server.Handler;
import org.eclipse.jetty.server.Request;
import org.eclipse.jetty.server.Response;
import org.eclipse.jetty.util.Callback;

import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * HTTP method와 path를 기준으로 요청을 controller에 전달한다.
 *
 * <p>상태 확인과 채팅방 요청을 controller에 연결하며, 미지원 method와 존재하지 않는 path를
 * 일관된 JSON 오류 응답으로 변환한다.</p>
 */
public final class Router extends Handler.Abstract {

    private static final String HEALTH_PATH = "/health";
    private static final Pattern CHAT_ROOM_PATH = Pattern.compile("/posts/([^/]+)/chat-room");
    private static final String CHAT_ROOMS_PATH = "/chat-rooms";
    private static final Pattern CHAT_MESSAGES_PATH = Pattern.compile("/chat-rooms/([^/]+)/messages");

    private final HealthController healthController;
    private final JsonResponseWriter responseWriter;
    private final ChatRoomController chatRoomController;
    private final ChatHistoryController chatHistoryController;

    /**
     * 상태 확인 controller와 공통 JSON writer를 사용하는 router를 생성한다.
     *
     * @param healthController 상태 확인 요청 controller
     * @param responseWriter 오류 응답 writer
     * @throws NullPointerException controller 또는 writer가 {@code null}인 경우
     */
    public Router(HealthController healthController, JsonResponseWriter responseWriter) {
        this(healthController, responseWriter, null);
    }

    /**
     * 상태 확인과 JDBC 채팅방 요청을 처리하는 blocking router를 생성한다.
     *
     * @param healthController 상태 확인 controller
     * @param responseWriter 공통 JSON 응답 writer
     * @param chatRoomController 채팅방 controller, {@code null}이면 상태 확인 경로만 연결
     */
    public Router(HealthController healthController, JsonResponseWriter responseWriter,
                  ChatRoomController chatRoomController) {
        this(healthController, responseWriter, chatRoomController, null);
    }

    /**
     * 채팅방 생성과 기존 내역 조회를 함께 처리하는 router를 생성한다.
     * @param healthController 상태 확인 controller
     * @param responseWriter 공통 응답 writer
     * @param chatRoomController 생성 controller, 미연결이면 {@code null}
     * @param chatHistoryController 조회 controller, 미연결이면 {@code null}
     */
    public Router(HealthController healthController, JsonResponseWriter responseWriter,
                  ChatRoomController chatRoomController, ChatHistoryController chatHistoryController) {
        this.healthController = Objects.requireNonNull(healthController, "healthController");
        this.responseWriter = Objects.requireNonNull(responseWriter, "responseWriter");
        this.chatRoomController = chatRoomController;
        this.chatHistoryController = chatHistoryController;
    }

    /**
     * 요청을 method와 path에 맞는 controller로 전달하고 모든 경로를 JSON 응답으로 완료한다.
     *
     * @param request Jetty HTTP 요청
     * @param response Jetty HTTP 응답
     * @param callback 요청 처리 완료를 통지할 callback
     * @return router가 모든 요청을 처리하므로 항상 {@code true}
     */
    @Override
    public boolean handle(Request request, Response response, Callback callback) {
        try {
            route(request, response, callback);
        } catch (ApplicationException exception) {
            try {
                int status = switch (exception.reason()) {
                    case INVALID_REQUEST -> 400;
                    case UNAUTHORIZED -> 401;
                    case SELF_CHAT_NOT_ALLOWED, CHAT_ROOM_ACCESS_DENIED -> 403;
                    case POST_NOT_FOUND, CHAT_ROOM_NOT_FOUND -> 404;
                    case POST_NOT_ACTIVE -> 409;
                    case AUTHENTICATION_UNAVAILABLE -> 503;
                };
                if (status == 401) {
                    response.getHeaders().put(HttpHeader.WWW_AUTHENTICATE, "Bearer");
                }
                responseWriter.write(response, callback, status,
                        new ErrorResponse(exception.reason().name(), exception.getMessage()));
            } catch (Exception responseFailure) {
                handleUnexpectedFailure(response, callback, responseFailure);
            }
        } catch (Exception exception) {
            handleUnexpectedFailure(response, callback, exception);
        }
        return true;
    }

    private void route(Request request, Response response, Callback callback) throws Exception {
        String path = Request.getPathInContext(request);
        Matcher messagesPath = CHAT_MESSAGES_PATH.matcher(path);
        if (chatHistoryController != null && (CHAT_ROOMS_PATH.equals(path) || messagesPath.matches())) {
            if (!HttpMethod.GET.is(request.getMethod())) {
                writeMethodNotAllowed(response, callback, HttpMethod.GET);
                return;
            }
            response.getHeaders().put(HttpHeader.CACHE_CONTROL, "no-store");
            if (CHAT_ROOMS_PATH.equals(path)) {
                chatHistoryController.listRooms(request, response, callback);
            } else {
                chatHistoryController.listMessages(request, response, callback, messagesPath.group(1));
            }
            return;
        }
        Matcher chatRoomPath = CHAT_ROOM_PATH.matcher(path);
        if (chatRoomController != null && chatRoomPath.matches()) {
            if (!HttpMethod.POST.is(request.getMethod())) {
                writeMethodNotAllowed(response, callback, HttpMethod.POST);
                return;
            }
            chatRoomController.openRoom(request, response, callback, chatRoomPath.group(1));
            return;
        }
        if (!HEALTH_PATH.equals(path)) {
            responseWriter.write(
                    response,
                    callback,
                    HttpStatus.NOT_FOUND_404,
                    new ErrorResponse("NOT_FOUND", "요청한 경로를 찾을 수 없습니다.")
            );
            return;
        }

        if (!HttpMethod.GET.is(request.getMethod())) {
            writeMethodNotAllowed(response, callback, HttpMethod.GET);
            return;
        }

        healthController.getHealth(response, callback);
    }

    private void writeMethodNotAllowed(Response response, Callback callback, HttpMethod allowed)
            throws Exception {
        response.getHeaders().put(HttpHeader.ALLOW, allowed.asString());
        responseWriter.write(response, callback, HttpStatus.METHOD_NOT_ALLOWED_405,
                new ErrorResponse("METHOD_NOT_ALLOWED", "허용되지 않은 HTTP method입니다."));
    }

    private void handleUnexpectedFailure(Response response, Callback callback, Exception failure) {
        if (response.isCommitted()) {
            callback.failed(failure);
            return;
        }

        try {
            responseWriter.write(
                    response,
                    callback,
                    HttpStatus.INTERNAL_SERVER_ERROR_500,
                    new ErrorResponse("INTERNAL_SERVER_ERROR", "서버가 요청을 처리하지 못했습니다.")
            );
        } catch (Exception responseFailure) {
            responseFailure.addSuppressed(failure);
            callback.failed(responseFailure);
        }
    }
}
