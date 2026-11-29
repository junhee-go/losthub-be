package io.github.junheego.losthub.controller;

import io.github.junheego.losthub.dto.*;
import io.github.junheego.losthub.service.AuthService;
import org.eclipse.jetty.server.Request;
import org.eclipse.jetty.server.Response;
import org.eclipse.jetty.util.Callback;
import java.util.Map;
import java.util.Set;

/** Jetty 인증 요청을 읽고 서비스를 호출한다. */
public final class AuthController {
    private final AuthService service;
    private final JsonRequestReader reader;
    private final JsonResponseWriter writer;
    /**
     * 인증 의존성을 연결한다.
     *
     * @param service 인증 서비스
     *
     * @param reader 공통 JSON reader
     *
     * @param writer 공통 JSON writer
     */
    public AuthController(AuthService service, JsonRequestReader reader, JsonResponseWriter writer) {
        this.service = service; this.reader = reader; this.writer = writer;
    }
    /**
     * 가입 요청을 처리하고 201을 반환한다.
     *
     * @param request JSON 요청
     *
     * @param response 응답
     *
     * @param callback 완료 통지
     *
     * @throws Exception 입력·가입·응답 실패
     */
    public void signUp(Request request, Response response, Callback callback) throws Exception {
        var node = reader.read(request, Set.of("username", "password"));
        service.signUp(new SignUpRequest(reader.text(node, "username"), reader.text(node, "password")));
        writer.write(response, callback, 201, Map.of("status", "CREATED"));
    }
    /**
     * 로그인 요청을 처리한다.
     *
     * @param request JSON 요청
     *
     * @param response 응답
     *
     * @param callback 완료 통지
     *
     * @throws Exception 인증·응답 실패
     */
    public void login(Request request, Response response, Callback callback) throws Exception {
        var node = reader.read(request, Set.of("username", "password"));
        writer.write(response, callback, 200, service.login(new LoginRequest(reader.text(node, "username"), reader.text(node, "password"))));
    }
    /**
     * 단일 Authorization Bearer 세션을 종료한다.
     *
     * @param request 요청
     *
     * @param response 응답
     *
     * @param callback 완료 통지
     *
     * @throws Exception 인증·응답 실패
     */
    public void logout(Request request, Response response, Callback callback) throws Exception {
        service.logout(ChatRequestValues.sessionId(request));
        writer.write(response, callback, 200, Map.of("status", "OK"));
    }
}
