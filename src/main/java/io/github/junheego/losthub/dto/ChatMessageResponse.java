package io.github.junheego.losthub.dto;

/**
 * 저장된 메시지의 전송용 응답 값이다.
 *
 * @param messageId 메시지 ID
 * @param roomId 소속 채팅방 ID
 * @param senderId 발신자 ID
 * @param content 메시지 본문
 * @param createdAt ISO-8601 형식의 생성 시각
 */
public record ChatMessageResponse(long messageId, long roomId, long senderId, String content, String createdAt) {
}
