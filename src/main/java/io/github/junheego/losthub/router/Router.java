package io.github.junheego.losthub.router;

import io.github.junheego.losthub.controller.HealthController;
import io.github.junheego.losthub.controller.AuthController;
import io.github.junheego.losthub.controller.PostController;
import io.github.junheego.losthub.controller.ChatRoomController;
import io.github.junheego.losthub.controller.ChatHistoryController;
import io.github.junheego.losthub.controller.ApplicationErrorMapper;
import io.github.junheego.losthub.controller.JsonResponseWriter;
import io.github.junheego.losthub.controller.PostImageController;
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
    private static final Pattern POST_IMAGES_PATH = Pattern.compile("/posts/([^/]+)/images(?:/([^/]+))?");

    private static final Pattern POST_PATH = Pattern.compile("/posts/([^/]+)");
    private static final Pattern COMPLETE_PATH = Pattern.compile("/posts/([^/]+)/complete");
    private final AuthController authController;
    private final PostController postController;
    private final HealthController healthController;
    private final JsonResponseWriter responseWriter;
    private final ChatRoomController chatRoomController;
    private final ChatHistoryController chatHistoryController;
    private final PostImageController postImageController;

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
        this(healthController, responseWriter, chatRoomController, chatHistoryController, null);
    }

    /**
     * 기존 채팅 경로와 게시글 이미지 경로를 함께 구성한다.
     * @param healthController 상태 확인 controller
     * @param responseWriter 공통 JSON writer
     * @param chatRoomController 채팅방 생성, 미연결이면 null
     * @param chatHistoryController 채팅 조회, 미연결이면 null
     * @param postImageController 이미지 처리, 미연결이면 null
     */
    public Router(HealthController healthController, JsonResponseWriter responseWriter,
                  ChatRoomController chatRoomController, ChatHistoryController chatHistoryController,
                  PostImageController postImageController) {
        this(healthController, responseWriter, chatRoomController, chatHistoryController, postImageController, null, null);
    }

    /**
     * 인증·게시글과 기존 채팅 controller를 연결한다.
     * @param healthController 상태 확인 controller
     * @param responseWriter 공통 writer
     * @param chatRoomController 채팅방 controller, 미연결이면 null
     * @param chatHistoryController 채팅 내역 controller, 미연결이면 null
     * @param authController 인증 controller, 미연결이면 null
     * @param postController 게시글 controller, 미연결이면 null
     */
    public Router(HealthController healthController, JsonResponseWriter responseWriter,
                  ChatRoomController chatRoomController, ChatHistoryController chatHistoryController,
                  AuthController authController, PostController postController) {
        this(healthController, responseWriter, chatRoomController, chatHistoryController, null, authController, postController);
    }

    /**
     * 인증·게시글·채팅·이미지 controller를 하나의 서버 경로에 연결한다.
     * @param healthController 상태 확인 controller
     * @param responseWriter 공통 writer
     * @param chatRoomController 채팅방 controller, 미연결이면 null
     * @param chatHistoryController 채팅 내역 controller, 미연결이면 null
     * @param postImageController 이미지 controller, 미연결이면 null
     * @param authController 인증 controller, 미연결이면 null
     * @param postController 게시글 controller, 미연결이면 null
     */
    public Router(HealthController healthController, JsonResponseWriter responseWriter,
                  ChatRoomController chatRoomController, ChatHistoryController chatHistoryController,
                  PostImageController postImageController, AuthController authController, PostController postController) {
        this.authController = authController;
        this.postController = postController;
        this.healthController = Objects.requireNonNull(healthController, "healthController");
        this.responseWriter = Objects.requireNonNull(responseWriter, "responseWriter");
        this.chatRoomController = chatRoomController;
        this.chatHistoryController = chatHistoryController;
        this.postImageController = postImageController;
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
                ApplicationErrorMapper.write(response, callback, exception, responseWriter);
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
        Matcher imagePath = POST_IMAGES_PATH.matcher(path);
        if (postImageController != null && imagePath.matches()) {
            boolean collection = imagePath.group(2) == null;
            if (!HttpMethod.GET.is(request.getMethod())
                    && !(collection && HttpMethod.POST.is(request.getMethod()))
                    && !(!collection && HttpMethod.DELETE.is(request.getMethod()))) {
                response.getHeaders().put(HttpHeader.ALLOW, collection ? "GET, POST" : "GET, DELETE");
                responseWriter.write(response, callback, 405, new ErrorResponse("METHOD_NOT_ALLOWED", "허용되지 않은 HTTP method입니다."));
                return;
            }
            postImageController.handle(request, response, callback, imagePath.group(1), imagePath.group(2));
            return;
        }
        if (authController != null && (path.equals("/auth/signup") || path.equals("/auth/login") || path.equals("/auth/logout"))) {
            response.getHeaders().put(HttpHeader.CACHE_CONTROL, "no-store");
            if (!HttpMethod.POST.is(request.getMethod())) { writeMethodNotAllowed(response, callback, HttpMethod.POST); return; }
            switch (path) {
                case "/auth/signup" -> authController.signUp(request, response, callback);
                case "/auth/login" -> authController.login(request, response, callback);
                default -> authController.logout(request, response, callback);
            }
            return;
        }
        if (postController != null) {
            Matcher postPath = POST_PATH.matcher(path);
            Matcher completePath = COMPLETE_PATH.matcher(path);
            if (path.equals("/posts") || path.equals("/posts/mine") || postPath.matches() || completePath.matches()) {
                response.getHeaders().put(HttpHeader.CACHE_CONTROL, "no-store");
                if (path.equals("/posts")) {
                    if (HttpMethod.GET.is(request.getMethod())) postController.search(request, response, callback);
                    else if (HttpMethod.POST.is(request.getMethod())) postController.create(request, response, callback);
                    else writeMethodsNotAllowed(response, callback, "GET, POST");
                } else if (path.equals("/posts/mine")) {
                    if (HttpMethod.GET.is(request.getMethod())) postController.mine(request, response, callback);
                    else writeMethodNotAllowed(response, callback, HttpMethod.GET);
                } else if (completePath.matches()) {
                    if (HttpMethod.POST.is(request.getMethod())) postController.complete(request, response, callback, completePath.group(1));
                    else writeMethodNotAllowed(response, callback, HttpMethod.POST);
                } else {
                    if (HttpMethod.GET.is(request.getMethod())) postController.detail(request, response, callback, postPath.group(1));
                    else if (HttpMethod.PUT.is(request.getMethod())) postController.update(request, response, callback, postPath.group(1));
                    else if (HttpMethod.DELETE.is(request.getMethod())) postController.delete(request, response, callback, postPath.group(1));
                    else writeMethodsNotAllowed(response, callback, "GET, PUT, DELETE");
                }
                return;
            }
        }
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

    private void writeMethodsNotAllowed(Response response, Callback callback, String allowed) throws Exception {
        response.getHeaders().put(HttpHeader.ALLOW, allowed);
        responseWriter.write(response, callback, 405, new ErrorResponse("METHOD_NOT_ALLOWED", "허용되지 않은 HTTP method입니다."));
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
