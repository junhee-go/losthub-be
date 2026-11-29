package io.github.junheego.losthub.websocket;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import io.github.junheego.losthub.dto.ChatMessageResponse;
import io.github.junheego.losthub.exception.ApplicationException;

import java.io.IOException;

final class ChatWebSocketCodec {
    private final ObjectMapper mapper;
    private final ObjectReader reader;

    ChatWebSocketCodec(ObjectMapper mapper) {
        this.mapper = mapper;
        this.reader = mapper.reader().with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
                .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }

    SendRequest decode(String text) {
        try {
            JsonNode value = reader.readTree(text);
            if (value == null || !value.isObject() || value.size() != 3
                    || !value.path("type").isTextual() || !value.path("type").asText().equals("SEND_MESSAGE")
                    || !value.path("requestId").isTextual() || !value.path("content").isTextual()) {
                throw invalid();
            }
            return new SendRequest(value.get("requestId").asText(), value.get("content").asText());
        } catch (IOException failure) {
            throw invalid();
        }
    }

    String message(String requestId, ChatMessageResponse message) throws IOException {
        var value = mapper.createObjectNode().put("type", "MESSAGE_CREATED").put("requestId", requestId);
        value.set("message", mapper.valueToTree(message));
        return mapper.writeValueAsString(value);
    }

    String error(String requestId, String code, String message) throws IOException {
        var value = mapper.createObjectNode().put("type", "ERROR").put("requestId", requestId)
                .put("code", code).put("message", message);
        return mapper.writeValueAsString(value);
    }

    private static ApplicationException invalid() {
        return new ApplicationException(ApplicationException.Reason.INVALID_REQUEST,
                "SEND_MESSAGE의 type, requestId, content만 포함한 JSON 객체가 필요합니다.");
    }

    record SendRequest(String requestId, String content) {
    }
}
