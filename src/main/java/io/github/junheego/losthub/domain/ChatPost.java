package io.github.junheego.losthub.domain;

/**
 * 채팅방 생성 판단에 필요한 게시글 상태의 스냅샷이다.
 *
 * @param id 게시글 ID
 * @param authorId 게시글 작성자 ID
 * @param status 게시글 상태 값으로 {@code ACTIVE} 또는 {@code COMPLETED}
 * @param deleted 삭제 시각이 존재하면 {@code true}
 */
public record ChatPost(long id, long authorId, String status, boolean deleted) {

    /**
     * 게시글이 새 문의 채팅방 생성을 허용하는지 반환한다.
     *
     * @return 삭제되지 않았고 상태가 {@code ACTIVE}이면 {@code true}
     */
    public boolean allowsNewRoom() {
        return !deleted && "ACTIVE".equals(status);
    }
}
