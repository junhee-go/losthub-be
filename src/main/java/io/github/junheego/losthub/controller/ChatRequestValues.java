package io.github.junheego.losthub.controller;

import io.github.junheego.losthub.exception.ApplicationException;
import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.server.Request;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** 채팅 HTTP 요청의 인증 헤더와 ID·페이지 조회 조건을 해석하는 내부 도우미이다. */
final class ChatRequestValues {
    private ChatRequestValues() {
    }

    /**
     * 단일 Authorization 헤더에서 Bearer 세션 문자열을 추출한다. 세션의 유효성은 검사하지 않는다.
     * @param request HTTP 요청
     * @return 추출한 세션 문자열, 헤더가 없거나 중복되거나 Bearer 형식이 아니면 null
     */
    static String sessionId(Request request) {
        var headers = request.getHeaders().getValuesList(HttpHeader.AUTHORIZATION);
        if (headers.size() == 1) {
            String value = headers.get(0);
            if (value.regionMatches(true, 0, "Bearer ", 0, 7)) {
                return value.substring(7);
            }
        }
        return null;
    }

    /**
     * 1~19자리 ASCII 숫자 문자열을 양수 long ID로 변환한다.
     * @param rawValue 원본 ID 문자열
     * @return 0보다 큰 ID
     * @throws ApplicationException 값이 없거나 형식·범위가 올바르지 않은 경우
     */
    static long positiveId(String rawValue) {
        try {
            if (rawValue == null || !rawValue.matches("[0-9]{1,19}")) {
                throw new NumberFormatException();
            }
            long value = Long.parseLong(rawValue);
            if (value <= 0) {
                throw new NumberFormatException();
            }
            return value;
        } catch (NumberFormatException failure) {
            throw invalidRequest();
        }
    }

    /**
     * 지정한 커서와 limit만 허용하는 페이지 조회 조건을 해석한다.
     * @param request 쿼리 문자열을 가진 HTTP 요청
     * @param cursorName 허용할 커서 파라미터 이름
     * @param defaultLimit limit이 없을 때 사용할 내부 기본 조회 개수
     * @return 선택적 양수 커서와 조회 개수
     * @throws ApplicationException 쿼리 형식·ID가 잘못되었거나 파라미터가 중복·미지원이거나 요청 limit이 1~100 범위를 벗어난 경우
     */
    static Page page(Request request, String cursorName, int defaultLimit) {
        var values = queryValues(request, Set.of(cursorName, "limit"));
        Long cursor = values.containsKey(cursorName) ? positiveId(values.get(cursorName)) : null;
        return new Page(cursor, limit(values, defaultLimit));
    }

    /**
     * 과거 조회 또는 누락 메시지 복구 조건을 해석한다. 두 커서는 동시에 지정할 수 없다.
     * @param request beforeMessageId, afterMessageId, limit을 선택적으로 가진 HTTP 요청
     * @return 조회 조건, after는 최초 복구 시 0을 허용하며 limit의 기본값은 50
     * @throws ApplicationException 쿼리 형식·값이 잘못되었거나 두 커서를 함께 지정한 경우
     */
    static MessagePage messagePage(Request request) {
        var values = queryValues(request, Set.of("beforeMessageId", "afterMessageId", "limit"));
        if (values.containsKey("beforeMessageId") && values.containsKey("afterMessageId")) {
            throw invalidRequest();
        }
        Long before = values.containsKey("beforeMessageId") ? positiveId(values.get("beforeMessageId")) : null;
        Long after = null;
        if (values.containsKey("afterMessageId")) {
            String raw = values.get("afterMessageId");
            after = "0".equals(raw) ? 0L : positiveId(raw);
        }
        return new MessagePage(before, after, limit(values, 50));
    }

    private static Map<String, String> queryValues(Request request, Set<String> allowed) {
        Map<String, String> values = new HashMap<>();
        String query = request.getHttpURI().getQuery();
        if (query != null && !query.isEmpty()) {
            if (query.length() > 4096) {
                throw invalidRequest();
            }
            try {
                for (String pair : query.split("&", -1)) {
                    String[] parts = pair.split("=", 2);
                    String key = URLDecoder.decode(parts[0], StandardCharsets.UTF_8);
                    String value = parts.length == 2
                            ? URLDecoder.decode(parts[1], StandardCharsets.UTF_8) : "";
                    if (!allowed.contains(key) || values.putIfAbsent(key, value) != null) {
                        throw invalidRequest();
                    }
                }
            } catch (IllegalArgumentException failure) {
                throw invalidRequest();
            }
        }
        return values;
    }

    private static int limit(Map<String, String> values, int defaultLimit) {
        long limit = values.containsKey("limit") ? positiveId(values.get("limit")) : defaultLimit;
        if (limit > 100) {
            throw invalidRequest();
        }
        return (int) limit;
    }

    private static ApplicationException invalidRequest() {
        return new ApplicationException(ApplicationException.Reason.INVALID_REQUEST,
                "ID·커서·limit 값이 올바르지 않습니다. beforeMessageId와 afterMessageId는 함께 지정할 수 없습니다.");
    }

    /**
     * 일반 페이지 조회 조건이다.
     * @param cursor 배타적 조회 커서, 지정하지 않으면 null
     * @param limit 조회할 최대 개수
     */
    record Page(Long cursor, int limit) {
    }

    /**
     * 과거 메시지 조회 또는 누락 메시지 복구 조건이다.
     * @param before 과거 조회의 배타적 메시지 ID, 지정하지 않으면 null
     * @param after 복구 조회의 배타적 메시지 ID, 최초 복구는 0이며 지정하지 않으면 null
     * @param limit 조회할 최대 개수
     */
    record MessagePage(Long before, Long after, int limit) {
    }
}
