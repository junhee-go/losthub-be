package io.github.junheego.losthub.domain;

/**
 * 참여자 확인과 목록 표시에 필요한 채팅방 조회 결과다.
 *
 * @param room 저장된 채팅방
 * @param authorId 연결된 게시글 작성자 ID
 * @param readOnly 게시글이 완료·삭제됐거나 활성 상태가 아니면 참
 * @param lastMessage 가장 큰 ID의 메시지, 아직 메시지가 없으면 {@code null}
 * @param authorUsername 작성자 회원 아이디, 회원 정보가 없으면 {@code null}
 * @param inquirerUsername 문의자 회원 아이디, 회원 정보가 없으면 {@code null}
 */
public record ChatRoomOverview(ChatRoom room, long authorId, boolean readOnly, ChatMessage lastMessage,
                               String authorUsername, String inquirerUsername) {
}
