package io.github.junheego.losthub.domain;

import java.time.Instant;

/**
 * 데이터베이스에 저장된 게시글 문의 채팅방이다.
 *
 * @param id 서버가 생성한 채팅방 ID
 * @param postId 대상 게시글 ID
 * @param inquirerId 세션에서 확인한 문의자 ID
 * @param createdAt 데이터베이스에서 생성한 시각
 */
public record ChatRoom(long id, long postId, long inquirerId, Instant createdAt) {
}
