package io.github.junheego.losthub.dto;

import java.util.Objects;

/**
 * HTTP 요청 처리 실패를 클라이언트에 전달하는 JSON 응답이다.
 *
 * @param code 클라이언트가 오류 종류를 구분할 코드
 * @param message 사용자가 이해할 수 있는 오류 설명
 */
public record ErrorResponse(String code, String message) {

    /**
     * 오류 코드와 설명이 모두 존재하는지 검증한다.
     *
     * @param code 클라이언트가 오류 종류를 구분할 코드
     * @param message 사용자가 이해할 수 있는 오류 설명
     * @throws NullPointerException 코드 또는 설명이 {@code null}인 경우
     * @throws IllegalArgumentException 코드 또는 설명이 비어 있는 경우
     */
    public ErrorResponse {
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(message, "message");
        if (code.isBlank() || message.isBlank()) {
            throw new IllegalArgumentException("Error code and message must not be blank.");
        }
    }
}
