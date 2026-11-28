package io.github.junheego.losthub.controller;

import com.fasterxml.jackson.core.JsonProcessingException;
import io.github.junheego.losthub.dto.HealthResponse;
import org.eclipse.jetty.http.HttpStatus;
import org.eclipse.jetty.server.Response;
import org.eclipse.jetty.util.Callback;

import java.util.Objects;

/**
 * 서버 프로세스의 HTTP 상태 확인 요청을 처리한다.
 */
public final class HealthController {

    private final JsonResponseWriter responseWriter;

    /**
     * JSON 응답 writer를 사용하는 상태 확인 controller를 생성한다.
     *
     * @param responseWriter JSON 응답 writer
     * @throws NullPointerException writer가 {@code null}인 경우
     */
    public HealthController(JsonResponseWriter responseWriter) {
        this.responseWriter = Objects.requireNonNull(responseWriter, "responseWriter");
    }

    /**
     * 서버 프로세스가 요청을 처리할 수 있음을 나타내는 응답을 기록한다.
     *
     * @param response Jetty HTTP 응답
     * @param callback 응답 쓰기 완료를 통지할 callback
     * @throws JsonProcessingException 상태 응답을 JSON으로 직렬화하지 못한 경우
     */
    public void getHealth(Response response, Callback callback) throws JsonProcessingException {
        responseWriter.write(response, callback, HttpStatus.OK_200, HealthResponse.up());
    }
}
