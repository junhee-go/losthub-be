package io.github.junheego.losthub.service;

import io.github.junheego.losthub.repository.UserRepository;
import io.github.junheego.losthub.session.SessionResolver;
import io.github.junheego.losthub.exception.ApplicationException;
import javax.sql.DataSource;
import java.sql.*;
import java.util.OptionalLong;

/** 세션과 실제 회원 존재를 함께 확인하는 공통 인증 연결 구현이다. */
public final class UserSessionResolver implements SessionResolver {
    private final SessionResolver sessions;
    private final DataSource dataSource;
    private final UserRepository users;
    /**
     * 검증 의존성을 연결한다.
     *
     * @param sessions 메모리 세션 저장소
     *
     * @param dataSource 연결 풀
     *
     * @param users 회원 저장소
     */
    public UserSessionResolver(SessionResolver sessions, DataSource dataSource, UserRepository users) {
        this.sessions = sessions; this.dataSource = dataSource; this.users = users;
    }
    /**
     * 세션과 회원 존재를 검증한다.
     *
     * @param sessionId 서버 세션 ID
     *
     * @return 회원 ID 또는 빈 값
     *
     * @throws ApplicationException 회원 유효성을 확인할 DB에 접근하지 못함
     */
    @Override
    public OptionalLong resolveUserId(String sessionId) {
        OptionalLong id = sessions.resolveUserId(sessionId);
        if (id.isEmpty()) return id;
        try (Connection connection = dataSource.getConnection()) {
            return users.findById(connection, id.getAsLong()).isPresent() ? id : OptionalLong.empty();
        } catch (SQLException failure) {
            throw new ApplicationException(ApplicationException.Reason.AUTHENTICATION_UNAVAILABLE, "인증 상태를 확인하지 못했습니다.");
        }
    }
}
