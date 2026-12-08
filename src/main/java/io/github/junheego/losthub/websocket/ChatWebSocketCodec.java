package io.github.junheego.losthub.websocket;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import io.github.junheego.losthub.dto.ChatMessageResponse;
import io.github.junheego.losthub.exception.ApplicationException;

import java.io.IOException;

/** WebSocket 전송 요청 JSON을 해석하고 메시지·오류 응답 JSON을 생성하는 내부 코덱이다. */
final class ChatWebSocketCodec {
    private final ObjectMapper mapper;
    private final ObjectReader reader;

    /**
     * 중복 JSON 키와 뒤따르는 JSON 토큰을 거부하는 요청 리더를 구성한다.
     * @param mapper 서버에서 사용하는 JSON 매퍼
     */
    ChatWebSocketCodec(ObjectMapper mapper) {
        this.mapper = mapper;
        this.reader = mapper.reader().with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
                .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }

    /**
     * type, requestId, content 세 문자열 필드만 가진 SEND_MESSAGE 요청을 해석한다.
     * 메시지 내용의 업무 검증과 인증·권한 검사는 이 메서드에서 수행하지 않는다.
     * @param text 수신한 JSON 문자열
     * @return 요청 식별자와 메시지 내용
     * @throws ApplicationException JSON 문법 또는 필드 구성·타입·요청 type이 올바르지 않은 경우
     */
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

    /**
     * 저장된 메시지를 MESSAGE_CREATED 응답 JSON으로 직렬화한다. 저장·전송 자체는 수행하지 않는다.
     * @param requestId 전송 요청 식별자
     * @param message 저장된 메시지 응답 정보
     * @return 메시지 생성 결과 JSON
     * @throws IOException JSON 직렬화에 실패한 경우
     */
    String message(String requestId, ChatMessageResponse message) throws IOException {
        var value = mapper.createObjectNode().put("type", "MESSAGE_CREATED").put("requestId", requestId);
        value.set("message", mapper.valueToTree(message));
        return mapper.writeValueAsString(value);
    }

    /**
     * ERROR 응답 JSON을 생성한다.
     * @param requestId 오류가 발생한 요청 식별자, 식별할 수 없으면 null
     * @param code 오류 코드
     * @param message 사용자에게 제공할 오류 설명
     * @return 오류 응답 JSON
     * @throws IOException JSON 직렬화에 실패한 경우
     */
    String error(String requestId, String code, String message) throws IOException {
        var value = mapper.createObjectNode().put("type", "ERROR").put("requestId", requestId)
                .put("code", code).put("message", message);
        return mapper.writeValueAsString(value);
    }

    private static ApplicationException invalid() {
        return new ApplicationException(ApplicationException.Reason.INVALID_REQUEST,
                "SEND_MESSAGE의 type, requestId, content만 포함한 JSON 객체가 필요합니다.");
    }

    /**
     * JSON 형식 검사를 통과한 메시지 전송 입력이다.
     * @param requestId 메시지 재전송을 구분하는 클라이언트 요청 식별자
     * @param content 전송할 메시지 내용
     */
    record SendRequest(String requestId, String content) {
    }
}
