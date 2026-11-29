package io.github.junheego.losthub.controller;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.*;
import io.github.junheego.losthub.exception.ApplicationException;
import org.eclipse.jetty.io.Content;
import org.eclipse.jetty.server.Request;
import java.io.InputStream;
import java.util.*;

/** 공통 mapper 설정을 복사해 제한된 JSON 객체 요청을 읽는다. */
public final class JsonRequestReader {
    private static final int MAX_BYTES = 65536;
    private final ObjectMapper mapper;
    /**
     * 요청 파서를 생성한다. 중복 키와 뒤에 붙은 JSON을 거부한다.
     *
     * @param mapper 서버 공통 JSON mapper
     */
    public JsonRequestReader(ObjectMapper mapper) {
        this.mapper = mapper.copy().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }
    /**
     * 최대 64KiB JSON 객체만 읽고 허용되지 않은 필드를 거부한다.
     *
     * @param request HTTP 요청
     *
     * @param allowed 허용 필드
     *
     * @return JSON 객체
     *
     * @throws ApplicationException 형식·크기·필드 오류
     */
    public JsonNode read(Request request, Set<String> allowed) {
        String contentType = request.getHeaders().get("Content-Type");
        if (contentType == null || !contentType.split(";", 2)[0].strip().equalsIgnoreCase("application/json")) throw invalid();
        try (InputStream input = Content.Source.asInputStream(request)) {
            byte[] bytes = input.readNBytes(MAX_BYTES + 1);
            if (bytes.length > MAX_BYTES) throw invalid();
            JsonNode node = mapper.readTree(bytes);
            if (node == null || !node.isObject()) throw invalid();
            Iterator<String> names = node.fieldNames();
            while (names.hasNext()) if (!allowed.contains(names.next())) throw invalid();
            return node;
        } catch (java.io.IOException failure) { throw invalid(); }
    }
    /**
     * 문자열 또는 null 필드를 읽는다. 숫자·배열·객체를 문자열로 강제 변환하지 않는다.
     *
     * @param node JSON 객체
     *
     * @param field 필드 이름
     *
     * @return 문자열 또는 null
     *
     * @throws ApplicationException 문자열 형식이 아님
     */
    public String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) return null;
        if (!value.isTextual()) throw invalid();
        return value.textValue();
    }
    private static ApplicationException invalid() {
        return new ApplicationException(ApplicationException.Reason.INVALID_REQUEST, "허용된 필드의 64KiB 이하 JSON 객체를 보내주세요.");
    }
}
