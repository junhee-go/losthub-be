package io.github.junheego.losthub.dto;

import java.time.*;
import java.util.*;
import io.github.junheego.losthub.domain.*;
/** 로그인 결과. 세션 ID는 클라이언트 메모리에만 보관한다. */
public final class LoginResponse {
    private final String sessionId;
    private final long userId;
    private final String username;
    /** 값을 생성한다.
     *
     *
     * @param sessionId sessionId 값
     *
     *
     * @param userId userId 값
     *
     *
     * @param username username 값
     */
    public LoginResponse(String sessionId, long userId, String username) {
        this.sessionId = sessionId;
        this.userId = userId;
        this.username = username;
    }
    /** 값을 반환한다.
     *
     * @return sessionId 값 */
    public String getSessionId() { return sessionId; }
    /** 값을 반환한다.
     *
     * @return userId 값 */
    public long getUserId() { return userId; }
    /** 값을 반환한다.
     *
     * @return username 값 */
    public String getUsername() { return username; }
}
