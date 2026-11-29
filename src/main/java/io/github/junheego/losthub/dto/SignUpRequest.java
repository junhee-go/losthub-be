package io.github.junheego.losthub.dto;

import java.time.*;
import java.util.*;
import io.github.junheego.losthub.domain.*;
/** 회원가입 입력. 원문 비밀번호를 로그에 남기지 않는다. */
public final class SignUpRequest {
    private final String username;
    private final String password;
    /** 값을 생성한다.
     *
     *
     * @param username username 값
     *
     *
     * @param password password 값
     */
    public SignUpRequest(String username, String password) {
        this.username = username;
        this.password = password;
    }
    /** 값을 반환한다.
     *
     * @return username 값 */
    public String getUsername() { return username; }
    /** 값을 반환한다.
     *
     * @return password 값 */
    public String getPassword() { return password; }
}
