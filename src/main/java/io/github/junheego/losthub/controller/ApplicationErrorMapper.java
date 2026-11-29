package io.github.junheego.losthub.controller;

import io.github.junheego.losthub.dto.ErrorResponse;
import io.github.junheego.losthub.exception.ApplicationException;
import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.server.Response;
import org.eclipse.jetty.util.Callback;

/** HTTP와 WebSocket handshake의 공통 애플리케이션 오류를 매핑한다. */
public final class ApplicationErrorMapper {
    private ApplicationErrorMapper() {
    }

    /**
     * 공개 가능한 예외를 상태 코드와 기존 JSON 오류 구조로 기록한다.
     * @param response HTTP 응답
     * @param callback 완료 callback
     * @param failure 애플리케이션 실패
     * @param writer JSON writer
     * @throws Exception 응답 직렬화 실패 시
     */
    public static void write(Response response, Callback callback, ApplicationException failure, JsonResponseWriter writer)
            throws Exception {
        int status = switch (failure.reason()) {
            case INVALID_REQUEST, INVALID_IMAGE -> 400;
            case IMAGE_TOO_LARGE -> 413;
            case UNAUTHORIZED -> 401;
            case SELF_CHAT_NOT_ALLOWED, CHAT_ROOM_ACCESS_DENIED, POST_ACCESS_DENIED -> 403;
            case POST_NOT_FOUND, CHAT_ROOM_NOT_FOUND, IMAGE_NOT_FOUND -> 404;
            case POST_NOT_ACTIVE, MESSAGE_REQUEST_CONFLICT, IMAGE_LIMIT_EXCEEDED, USERNAME_ALREADY_EXISTS, POST_CONFLICT -> 409;
            case AUTHENTICATION_UNAVAILABLE, STORAGE_UNAVAILABLE -> 503;
        };
        if (status == 401) {
            response.getHeaders().put(HttpHeader.WWW_AUTHENTICATE, "Bearer");
        }
        response.getHeaders().put(HttpHeader.CACHE_CONTROL, "no-store");
        writer.write(response, callback, status, new ErrorResponse(failure.reason().name(), failure.getMessage()));
    }
}
