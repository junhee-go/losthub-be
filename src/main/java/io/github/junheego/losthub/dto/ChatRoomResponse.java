package io.github.junheego.losthub.dto;

/**
 * 채팅방 생성 또는 재사용 결과의 응답 값이다.
 *
 * @param roomId 채팅방 ID
 * @param postId 게시글 ID
 * @param authorId 게시글 작성자 ID
 * @param inquirerId 인증된 문의자 ID
 * @param createdAt ISO-8601 형식의 서버 생성 시각
 * @param readOnly 완료 또는 삭제된 게시글에 속하는 기존 방이면 {@code true}
 * @param authorUsername 작성자 표시용 회원 아이디, 과거 회원 정보가 없으면 {@code null}
 * @param inquirerUsername 문의자 표시용 회원 아이디, 과거 회원 정보가 없으면 {@code null}
 */
public record ChatRoomResponse(
        long roomId, long postId, long authorId, long inquirerId, String createdAt, boolean readOnly,
        String authorUsername, String inquirerUsername
) {
}
