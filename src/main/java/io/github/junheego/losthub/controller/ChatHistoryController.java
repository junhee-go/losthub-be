package io.github.junheego.losthub.controller;

import io.github.junheego.losthub.service.ChatHistoryService;
import org.eclipse.jetty.server.Request;
import org.eclipse.jetty.server.Response;
import org.eclipse.jetty.util.Callback;

import java.util.Objects;

/** 채팅방 목록과 기존 메시지 HTTP 조회 요청을 처리한다. */
public final class ChatHistoryController {
    private final ChatHistoryService service;
    private final JsonResponseWriter writer;

    /**
     * 조회 서비스와 공통 JSON writer를 연결한다.
     * @param service 인증·참여 권한을 확인하는 조회 서비스
     * @param writer JSON 응답 writer
     */
    public ChatHistoryController(ChatHistoryService service, JsonResponseWriter writer) {
        this.service = Objects.requireNonNull(service, "service");
        this.writer = Objects.requireNonNull(writer, "writer");
    }

    /**
     * 기본 20개 크기로 참여 채팅방 페이지를 반환한다.
     * @param request Bearer 세션과 선택적 limit·beforeRoomId를 담은 요청
     * @param response HTTP 응답
     * @param callback 완료 callback
     * @throws Exception 인증·검증·조회·직렬화 실패 시
     */
    public void listRooms(Request request, Response response, Callback callback) throws Exception {
        var page = ChatRequestValues.page(request, "beforeRoomId", 20);
        var result = service.listRooms(ChatRequestValues.sessionId(request), page.cursor(), page.limit());
        writer.write(response, callback, 200, result);
    }

    /**
     * 기본 50개 크기로 과거 메시지 또는 재접속 복구 페이지를 반환한다.
     * @param request Bearer 세션과 limit 및 배타적인 beforeMessageId 또는 afterMessageId를 담은 요청
     * @param response HTTP 응답
     * @param callback 완료 callback
     * @param rawRoomId 경로에서 추출한 방 ID
     * @throws Exception 인증·검증·권한·조회·직렬화 실패 시
     */
    public void listMessages(Request request, Response response, Callback callback, String rawRoomId)
            throws Exception {
        long roomId = ChatRequestValues.positiveId(rawRoomId);
        var page = ChatRequestValues.messagePage(request);
        String sessionId = ChatRequestValues.sessionId(request);
        Object result = page.after() == null
                ? service.listMessages(sessionId, roomId, page.before(), page.limit())
                : service.recoverMessages(sessionId, roomId, page.after(), page.limit());
        writer.write(response, callback, 200, result);
    }
}
