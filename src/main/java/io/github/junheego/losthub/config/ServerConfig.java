package io.github.junheego.losthub.config;

import java.util.Map;
import java.util.Objects;

/**
 * HTTP 서버의 바인딩 주소와 포트를 나타낸다.
 *
 * @param host 서버가 요청을 수신할 호스트 주소
 * @param port 서버가 사용할 포트 번호. {@code 0}은 테스트에서 동적 포트를 할당받을 때만 사용한다.
 */
public record ServerConfig(String host, int port) {

    /** Railway와 로컬 실행에서 공통으로 사용할 바인딩 주소다. */
    public static final String DEFAULT_HOST = "0.0.0.0";

    /** {@code PORT} 환경변수가 없을 때 사용할 로컬 기본 포트다. */
    public static final int DEFAULT_PORT = 8080;

    /**
     * 서버 설정의 값 범위를 검증한다.
     *
     * @param host 서버가 요청을 수신할 호스트 주소
     * @param port 서버가 사용할 포트 번호
     * @throws IllegalArgumentException 호스트가 비어 있거나 포트가 {@code 0..65535} 범위를 벗어난 경우
     */
    public ServerConfig {
        if (host == null || host.isBlank()) {
            throw new IllegalArgumentException("Server host must not be blank.");
        }
        if (port < 0 || port > 65_535) {
            throw new IllegalArgumentException("Server port must be between 0 and 65535.");
        }
    }

    /**
     * 현재 프로세스의 환경변수에서 서버 설정을 읽는다.
     *
     * @return {@code PORT}가 반영된 서버 설정
     * @throws IllegalArgumentException {@code PORT}가 정수가 아니거나 유효한 포트 범위를 벗어난 경우
     */
    public static ServerConfig fromEnvironment() {
        return fromEnvironment(System.getenv());
    }

    /**
     * 주어진 환경변수에서 서버 설정을 읽는다.
     *
     * <p>{@code PORT}가 없으면 {@value #DEFAULT_PORT}을 사용한다. 환경변수로 지정하는 포트는
     * 실제 수신 가능한 {@code 1..65535} 범위여야 한다.</p>
     *
     * @param environment 서버 설정을 읽을 환경변수 맵
     * @return 환경변수가 반영된 서버 설정
     * @throws NullPointerException 환경변수 맵이 {@code null}인 경우
     * @throws IllegalArgumentException {@code PORT}가 비어 있거나 정수가 아니거나 범위를 벗어난 경우
     */
    public static ServerConfig fromEnvironment(Map<String, String> environment) {
        Objects.requireNonNull(environment, "environment");
        String rawPort = environment.get("PORT");
        if (rawPort == null) {
            return new ServerConfig(DEFAULT_HOST, DEFAULT_PORT);
        }
        if (rawPort.isBlank()) {
            throw new IllegalArgumentException("PORT must not be blank.");
        }

        final int port;
        try {
            port = Integer.parseInt(rawPort);
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("PORT must be an integer.", exception);
        }
        if (port < 1 || port > 65_535) {
            throw new IllegalArgumentException("PORT must be between 1 and 65535.");
        }
        return new ServerConfig(DEFAULT_HOST, port);
    }
}
