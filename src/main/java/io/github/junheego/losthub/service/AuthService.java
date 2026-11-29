package io.github.junheego.losthub.service;

import io.github.junheego.losthub.domain.User;
import io.github.junheego.losthub.dto.*;
import io.github.junheego.losthub.exception.ApplicationException;
import io.github.junheego.losthub.repository.UserRepository;
import io.github.junheego.losthub.session.*;
import javax.sql.DataSource;
import java.sql.*;
import java.time.*;
import java.util.*;
import static io.github.junheego.losthub.exception.ApplicationException.Reason.*;

/** 입력 검사·회원 저장 트랜잭션·비밀번호 검증·서버 세션을 담당한다. */
public final class AuthService {
    private final DataSource dataSource;
    private final UserRepository users;
    private final SessionManager sessions;
    private final SessionAuthenticationService authentication;
    private final PasswordHasher hasher;
    private final Clock clock;

    /**
     * 기존 연결 풀과 공유 세션을 연결한다.
     *
     * @param dataSource 연결 풀
     *
     * @param users 회원 저장소
     *
     * @param sessions 세션 발급·무효화 관리자
     *
     * @param resolver 사용자 유효성도 확인하는 공통 검증기
     *
     * @param hasher 해시 도구
     *
     * @param clock UTC 기준 저장 시각 제공자
     */
    public AuthService(DataSource dataSource, UserRepository users, SessionManager sessions,
                       SessionResolver resolver, PasswordHasher hasher, Clock clock) {
        this.dataSource = dataSource; this.users = users; this.sessions = sessions;
        this.authentication = new SessionAuthenticationService(resolver); this.hasher = hasher; this.clock = clock;
    }

    /**
     * 입력을 검증하고 회원을 저장한다. 중복 가입 경쟁은 DB UNIQUE 제약으로 막는다.
     *
     * @param request 가입 입력
     *
     * @throws ApplicationException 형식 오류·아이디 중복
     *
     * @throws SQLException 저장 실패
     */
    public void signUp(SignUpRequest request) throws SQLException {
        if (request == null) throw invalid();
        String name = normalize(request.getUsername());
        if (!validPassword(request.getPassword())) throw invalid();
        String hash = hasher.hash(request.getPassword());
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try {
                if (users.findByUsername(connection, name).isPresent()) throw duplicate();
                users.save(connection, new User(0, name, hash, LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC)));
                connection.commit();
            } catch (SQLException | RuntimeException failure) {
                rollback(connection, failure);
                if (failure instanceof SQLException sql && (sql.getErrorCode() == 1062 || "23505".equals(sql.getSQLState()))) throw duplicate();
                throw failure;
            }
        }
    }

    /**
     * 로그인 후 새 서버 세션을 발급한다.
     *
     * @param request 로그인 입력
     *
     * @return 세션과 회원 정보
     *
     * @throws ApplicationException 인증 실패
     *
     * @throws SQLException 조회 실패
     */
    public LoginResponse login(LoginRequest request) throws SQLException {
        if (request == null || !validPassword(request.getPassword())) throw unauthorized();
        String name;
        try { name = normalize(request.getUsername()); } catch (ApplicationException failure) { throw unauthorized(); }
        User user;
        try (Connection connection = dataSource.getConnection()) {
            user = users.findByUsername(connection, name).orElse(null);
        }
        if (user == null || !hasher.matches(request.getPassword(), user.getPasswordHash())) throw unauthorized();
        return new LoginResponse(sessions.createSession(user.getUserId()), user.getUserId(), user.getUsername());
    }

    /**
     * 검증된 현재 세션을 종료한다.
     *
     * @param sessionId Bearer 세션 ID
     *
     * @throws ApplicationException 유효하지 않은 세션
     */
    public void logout(String sessionId) {
        authentication.requireUserId(sessionId); sessions.invalidate(sessionId);
    }

    private static String normalize(String value) {
        if (value == null || !value.matches("[A-Za-z0-9_]{4,20}")) throw invalid();
        return value.toLowerCase(Locale.ROOT);
    }
    private static boolean validPassword(String value) {
        return value != null && value.codePointCount(0, value.length()) >= 8 && value.codePointCount(0, value.length()) <= 20
                && value.codePoints().noneMatch(c -> Character.isWhitespace(c) || Character.isSpaceChar(c));
    }
    private static ApplicationException invalid() { return new ApplicationException(INVALID_REQUEST, "아이디는 영문·숫자·밑줄 4~20자, 비밀번호는 공백 없는 8~20자여야 합니다."); }
    private static ApplicationException duplicate() { return new ApplicationException(USERNAME_ALREADY_EXISTS, "이미 사용 중인 아이디입니다."); }
    private static ApplicationException unauthorized() { return new ApplicationException(UNAUTHORIZED, "아이디 또는 비밀번호를 확인하세요."); }
    private static void rollback(Connection connection, Exception failure) {
        try { connection.rollback(); } catch (SQLException rollbackFailure) { failure.addSuppressed(rollbackFailure); }
    }
}
