package io.github.junheego.losthub.dto;

import java.util.List;

/**
 * 생성된 방 ID 내림차순으로 정렬한 참여 채팅방 목록 페이지다.
 *
 * @param rooms 채팅방 목록
 * @param nextBeforeRoomId 다음 요청의 배타적 커서, 마지막 페이지면 {@code null}
 * @param hasMore 다음 페이지가 존재하면 참
 */
public record ChatRoomPageResponse(List<ChatRoomSummaryResponse> rooms, Long nextBeforeRoomId, boolean hasMore) {
    /**
     * 목록을 변경 불가능한 복사본으로 보관한다.
     *
     * @param rooms 조회된 채팅방 목록
     * @param nextBeforeRoomId 다음 페이지 커서
     * @param hasMore 다음 페이지 존재 여부
     */
    public ChatRoomPageResponse {
        rooms = List.copyOf(rooms);
    }
}
