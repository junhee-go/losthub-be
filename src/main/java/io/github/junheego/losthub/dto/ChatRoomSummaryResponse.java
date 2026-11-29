package io.github.junheego.losthub.dto;

/**
 * 목록에 표시할 채팅방 정보와 마지막 메시지다.
 *
 * @param room 채팅방과 참여자 및 읽기 전용 정보
 * @param lastMessage 마지막 메시지, 메시지가 없으면 {@code null}
 */
public record ChatRoomSummaryResponse(ChatRoomResponse room, ChatMessageResponse lastMessage) {
}
