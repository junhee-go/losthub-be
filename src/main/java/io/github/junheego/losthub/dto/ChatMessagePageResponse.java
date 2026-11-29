package io.github.junheego.losthub.dto;

import java.util.List;

/**
 * 메시지 ID 내림차순으로 조회한 기존 메시지 페이지다.
 *
 * @param messages 저장된 메시지 목록
 * @param nextBeforeMessageId 다음 요청의 배타적 커서, 마지막 페이지면 {@code null}
 * @param hasMore 다음 페이지 존재 여부
 * @param readOnly 해당 게시글의 상태에 따른 읽기 전용 여부
 */
public record ChatMessagePageResponse(
        List<ChatMessageResponse> messages, Long nextBeforeMessageId, boolean hasMore, boolean readOnly
) {
    /**
     * 메시지 목록을 변경 불가능한 복사본으로 보관한다.
     *
     * @param messages 조회한 메시지 목록
     * @param nextBeforeMessageId 다음 페이지 커서
     * @param hasMore 다음 페이지 존재 여부
     * @param readOnly 읽기 전용 여부
     */
    public ChatMessagePageResponse {
        messages = List.copyOf(messages);
    }
}
