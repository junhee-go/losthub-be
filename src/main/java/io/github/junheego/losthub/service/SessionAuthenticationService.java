package io.github.junheego.losthub.service;

import io.github.junheego.losthub.exception.ApplicationException;
import io.github.junheego.losthub.session.SessionResolver;

import java.util.Objects;
import java.util.OptionalLong;

/** 채팅 서비스에서 공통으로 서버 세션을 검증한다. */
public final class SessionAuthenticationService {

    private final SessionResolver resolver;

    /**
     * 실제 로그인 담당 코드가 제공하는 세션 검증기를 연결한다.
     *
     * @param resolver 세션 존재·만료·로그아웃·사용자 유효성을 검증하는 구현
     */
    public SessionAuthenticationService(SessionResolver resolver) {
        this.resolver = Objects.requireNonNull(resolver, "resolver");
    }

    /**
     * 세션을 검증해 양수 사용자 ID를 반환한다.
     *
     * @param sessionId 로그에 기록해서는 안 되는 서버 세션 ID
     * @return 인증된 사용자 ID
     * @throws ApplicationException 세션이 잘못됐거나 인증 시스템이 연결되지 않은 경우
     */
    public long requireUserId(String sessionId) {
        if (sessionId == null || !sessionId.matches("[A-Za-z0-9._~+/-]{1,512}={0,2}")) {
            throw unauthorized();
        }
        OptionalLong userId = resolver.resolveUserId(sessionId);
        if (userId.isEmpty() || userId.getAsLong() <= 0) {
            throw unauthorized();
        }
        return userId.getAsLong();
    }

    private static ApplicationException unauthorized() {
        return new ApplicationException(ApplicationException.Reason.UNAUTHORIZED, "유효한 로그인 세션이 필요합니다.");
    }
}
