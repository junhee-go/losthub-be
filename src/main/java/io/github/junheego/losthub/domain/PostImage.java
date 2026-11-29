package io.github.junheego.losthub.domain;

/**
 * 내부 객체 키와 저장 상태를 포함한 이미지 메타데이터이며 클라이언트에 직접 직렬화하지 않는다.
 * @param id 이미지 ID
 * @param postId 게시글 ID
 * @param key 내부 객체 키
 * @param contentType 검증된 MIME
 * @param byteSize 정규화 이미지 크기
 * @param state PENDING, READY 또는 DELETING
 */
public record PostImage(long id, long postId, String key, String contentType, int byteSize, String state) { }
