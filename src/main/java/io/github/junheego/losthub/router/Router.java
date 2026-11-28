package io.github.junheego.losthub.router;

import io.github.junheego.losthub.controller.HealthController;
import io.github.junheego.losthub.controller.JsonResponseWriter;
import io.github.junheego.losthub.dto.ErrorResponse;
import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.http.HttpMethod;
import org.eclipse.jetty.http.HttpStatus;
import org.eclipse.jetty.server.Handler;
import org.eclipse.jetty.server.Request;
import org.eclipse.jetty.server.Response;
import org.eclipse.jetty.util.Callback;

import java.util.Objects;

/**
 * HTTP method와 path를 기준으로 요청을 controller에 전달한다.
 *
 * <p>현재는 {@code GET /health}만 controller에 연결하며, 미지원 method와 존재하지 않는 path를
 * 일관된 JSON 오류 응답으로 변환한다.</p>
 */
public final class Router extends Handler.Abstract.NonBlocking {

    private static final String HEALTH_PATH = "/health";

    private final HealthController healthController;
    private final JsonResponseWriter responseWriter;

    /**
     * 상태 확인 controller와 공통 JSON writer를 사용하는 router를 생성한다.
     *
     * @param healthController 상태 확인 요청 controller
     * @param responseWriter 오류 응답 writer
     * @throws NullPointerException controller 또는 writer가 {@code null}인 경우
     */
    public Router(HealthController healthController, JsonResponseWriter responseWriter) {
        this.healthController = Objects.requireNonNull(healthController, "healthController");
        this.responseWriter = Objects.requireNonNull(responseWriter, "responseWriter");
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
        } catch (Exception exception) {
            handleUnexpectedFailure(response, callback, exception);
        }
        return true;
    }

    private void route(Request request, Response response, Callback callback) throws Exception {
        String path = Request.getPathInContext(request);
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
            response.getHeaders().put(HttpHeader.ALLOW, HttpMethod.GET.asString());
            responseWriter.write(
                    response,
                    callback,
                    HttpStatus.METHOD_NOT_ALLOWED_405,
                    new ErrorResponse("METHOD_NOT_ALLOWED", "허용되지 않은 HTTP method입니다.")
            );
            return;
        }

        healthController.getHealth(response, callback);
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
