package io.github.junheego.losthub.domain;

import java.time.Instant;

/**
 * 서버 데이터베이스에 저장된 채팅 메시지다.
 *
 * @param id 메시지 ID
 * @param roomId 소속 채팅방 ID
 * @param senderId 보낸 사용자 ID
 * @param content 메시지 내용
 * @param createdAt 데이터베이스 생성 시각
 */
public record ChatMessage(long id, long roomId, long senderId, String content, Instant createdAt) {
}
