package io.github.junheego.losthub.session;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalLong;
import java.util.concurrent.ConcurrentHashMap;

/** 서버 세션의 발급·고정 만료·로그아웃을 관리하며 채팅과 같은 검증 지점을 제공한다. */
public final class SessionManager implements SessionResolver {
    private final Map<String, Entry> sessions = new ConcurrentHashMap<>();
    private final SecureRandom random = new SecureRandom();
    private final Clock clock;
    private final Duration lifetime;

    /**
     * 세션 관리자를 생성한다.
     *
     * @param clock 시각 제공자
     *
     * @param lifetime 양수 유효 기간
     */
    public SessionManager(Clock clock, Duration lifetime) {
        this.clock = Objects.requireNonNull(clock, "clock");
        if (lifetime.isNegative() || lifetime.isZero()) {
            throw new IllegalArgumentException("세션 기간은 양수여야 합니다.");
        }
        this.lifetime = lifetime;
    }

    /**
     * 검증된 회원의 세션을 발급한다. 만료된 항목도 정리한다.
     *
     * @param userId 양수 회원 ID
     *
     * @return 클라이언트 메모리에만 보관할 세션 ID
     */
    public String createSession(long userId) {
        if (userId <= 0) throw new IllegalArgumentException("회원 ID는 양수여야 합니다.");
        Instant now = clock.instant();
        sessions.entrySet().removeIf(entry -> !now.isBefore(entry.getValue().expiresAt()));
        byte[] bytes = new byte[32];
        while (true) {
            random.nextBytes(bytes);
            String id = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
            if (sessions.putIfAbsent(id, new Entry(userId, now.plus(lifetime))) == null) return id;
        }
    }

    /**
     * 저장된 세션의 존재·만료·로그아웃 여부를 확인한다. 회원 유효성은 조립 지점의 resolver에서 확인한다.
     *
     * @param sessionId 서버 세션 ID
     *
     * @return 유효한 세션의 회원 ID 또는 빈 값
     */
    @Override
    public OptionalLong resolveUserId(String sessionId) {
        Entry entry = sessionId == null ? null : sessions.get(sessionId);
        if (entry == null) return OptionalLong.empty();
        if (!clock.instant().isBefore(entry.expiresAt())) {
            sessions.remove(sessionId, entry);
            return OptionalLong.empty();
        }
        return OptionalLong.of(entry.userId());
    }

    /** 세션을 무효화한다.
     * @param sessionId 로그아웃할 세션 ID */
    public void invalidate(String sessionId) {
        if (sessionId != null) sessions.remove(sessionId);
    }

    private record Entry(long userId, Instant expiresAt) { }
}
