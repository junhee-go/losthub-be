package io.github.junheego.losthub.dto;

import java.util.List;

/**
 * 메시지 ID 오름차순으로 조회한 재접속 복구 페이지다.
 * @param messages 커서 이후 저장된 메시지 목록
 * @param nextAfterMessageId 다음 복구 요청의 커서로, 빈 페이지면 요청 커서를 유지한다
 * @param hasMore 이번 조회 시점에 다음 페이지가 존재하는지 여부
 * @param readOnly 완료·삭제된 게시글의 읽기 전용 여부
 */
public record ChatMessageRecoveryResponse(
        List<ChatMessageResponse> messages, long nextAfterMessageId, boolean hasMore, boolean readOnly
) {
    /**
     * 조회 결과를 변경 불가능한 복사본으로 보관한다.
     * @param messages 메시지 목록
     * @param nextAfterMessageId 다음 복구 커서
     * @param hasMore 다음 페이지 존재 여부
     * @param readOnly 읽기 전용 여부
     */
    public ChatMessageRecoveryResponse {
        messages = List.copyOf(messages);
    }
}
