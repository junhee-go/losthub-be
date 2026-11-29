package io.github.junheego.losthub.session;

import io.github.junheego.losthub.exception.ApplicationException;

import java.util.OptionalLong;

/**
 * 로그인 담당 코드에서 서버 세션을 검증하고 현재 사용자 ID를 제공하는 연결 지점이다.
 *
 * <p>구현체는 서버가 발급한 세션의 존재·만료·로그아웃 여부와 사용자 유효성을 확인해야 한다.
 * 클라이언트가 전달한 사용자 ID를 그대로 반환해서는 안 된다.</p>
 */
@FunctionalInterface
public interface SessionResolver {

    /**
     * 서버 세션을 검증해 사용자 ID를 조회한다.
     *
     * @param sessionId 비밀값으로 취급하며 로그에 기록하지 않는 세션 ID
     * @return 유효한 세션의 양수 사용자 ID, 없거나 만료·무효화된 세션이면 빈 값
     */
    OptionalLong resolveUserId(String sessionId);

    /**
     * 로그인 구현이 연결되기 전 모든 인증 요청을 거부하는 resolver를 반환한다.
     *
     * @return 인증 시스템 미연결 예외를 발생시키는 resolver
     */
    static SessionResolver unavailable() {
        return sessionId -> {
            throw new ApplicationException(
                    ApplicationException.Reason.AUTHENTICATION_UNAVAILABLE,
                    "인증 시스템이 아직 연결되지 않았습니다."
            );
        };
    }
}
