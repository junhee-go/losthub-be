package io.github.junheego.losthub.controller;

import io.github.junheego.losthub.exception.ApplicationException;
import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.server.Request;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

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
                    if ((!key.equals(cursorName) && !key.equals("limit")) || values.putIfAbsent(key, value) != null) {
                        throw invalidRequest();
                    }
                }
            } catch (IllegalArgumentException failure) {
                throw invalidRequest();
            }
        }
        Long cursor = values.containsKey(cursorName) ? positiveId(values.get(cursorName)) : null;
        long limit = values.containsKey("limit") ? positiveId(values.get("limit")) : defaultLimit;
        if (limit > 100) {
            throw invalidRequest();
        }
        return new Page(cursor, (int) limit);
    }

    private static ApplicationException invalidRequest() {
        return new ApplicationException(ApplicationException.Reason.INVALID_REQUEST,
                "ID와 커서는 양수 정수여야 하며, limit은 1부터 100까지 한 번만 지정할 수 있습니다.");
    }

    record Page(Long cursor, int limit) {
    }
}
