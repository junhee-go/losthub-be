package io.github.junheego.losthub.dto;

/**
 * 비밀 키와 내부 저장 경로를 제외한 게시글 이미지 정보다.
 * @param imageId 이미지 ID
 * @param postId 게시글 ID
 * @param contentType MIME 유형
 * @param byteSize 정규화 이미지 크기
 * @param url 서버 이미지 조회 경로
 */
public record PostImageResponse(long imageId, long postId, String contentType, int byteSize, String url) { }
