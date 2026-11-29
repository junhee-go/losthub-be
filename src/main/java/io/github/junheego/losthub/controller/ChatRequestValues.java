package io.github.junheego.losthub.controller;

import io.github.junheego.losthub.exception.ApplicationException;
import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.server.Request;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

final class ChatRequestValues {
    private ChatRequestValues() {
    }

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

    static Page page(Request request, String cursorName, int defaultLimit) {
        var values = queryValues(request, Set.of(cursorName, "limit"));
        Long cursor = values.containsKey(cursorName) ? positiveId(values.get(cursorName)) : null;
        return new Page(cursor, limit(values, defaultLimit));
    }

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

    record Page(Long cursor, int limit) {
    }

    record MessagePage(Long before, Long after, int limit) {
    }
}
