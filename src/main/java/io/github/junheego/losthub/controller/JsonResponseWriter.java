package io.github.junheego.losthub.controller;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.server.Response;
import org.eclipse.jetty.util.Callback;

import java.nio.ByteBuffer;
import java.util.Objects;

/**
 * HTTP 응답 객체를 UTF-8 JSON으로 직렬화해 기록한다.
 */
public final class JsonResponseWriter {

    private static final String JSON_CONTENT_TYPE = "application/json; charset=UTF-8";

    private final ObjectMapper objectMapper;

    /**
     * 지정된 Jackson mapper를 사용하는 응답 writer를 생성한다.
     *
     * @param objectMapper JSON 직렬화에 사용할 mapper
     * @throws NullPointerException mapper가 {@code null}인 경우
     */
    public JsonResponseWriter(ObjectMapper objectMapper) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
    }

    /**
     * 상태 코드와 응답 객체를 JSON 본문으로 기록하고 callback을 완료한다.
     *
     * @param response Jetty HTTP 응답
     * @param callback 응답 쓰기 완료를 통지할 callback
     * @param status HTTP 상태 코드
     * @param body JSON으로 직렬화할 응답 객체
     * @throws JsonProcessingException 응답 객체를 JSON으로 직렬화하지 못한 경우
     */
    public void write(Response response, Callback callback, int status, Object body)
            throws JsonProcessingException {
        Objects.requireNonNull(response, "response");
        Objects.requireNonNull(callback, "callback");
        Objects.requireNonNull(body, "body");

        byte[] content = objectMapper.writeValueAsBytes(body);
        response.setStatus(status);
        response.getHeaders().put(HttpHeader.CONTENT_TYPE, JSON_CONTENT_TYPE);
        response.getHeaders().put(HttpHeader.CONTENT_LENGTH, content.length);
        response.write(true, ByteBuffer.wrap(content), callback);
    }
}
