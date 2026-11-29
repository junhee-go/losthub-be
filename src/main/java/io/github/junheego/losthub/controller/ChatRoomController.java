package io.github.junheego.losthub.controller;

import io.github.junheego.losthub.exception.ApplicationException;
import io.github.junheego.losthub.service.ChatRoomService;
import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.server.Request;
import org.eclipse.jetty.server.Response;
import org.eclipse.jetty.util.Callback;

import java.util.List;
import java.util.Objects;

/**
 * 게시글 문의 채팅방 HTTP 요청을 해석하고 서비스 결과를 JSON으로 전달한다.
 */
public final class ChatRoomController {

    private final ChatRoomService service;
    private final JsonResponseWriter responseWriter;

    /**
     * 채팅방 서비스와 공통 JSON writer를 사용하는 controller를 생성한다.
     *
     * @param service 채팅방 생성·재사용 서비스
     * @param responseWriter 공통 JSON 응답 writer
     */
    public ChatRoomController(ChatRoomService service, JsonResponseWriter responseWriter) {
        this.service = Objects.requireNonNull(service, "service");
        this.responseWriter = Objects.requireNonNull(responseWriter, "responseWriter");
    }

    /**
     * 단일 Bearer 헤더와 경로 ID를 서비스에 전달한다.
     *
     * @param request HTTP 요청
     * @param response HTTP 응답
     * @param callback 요청 완료 callback
     * @param rawPostId 경로에서 추출한 게시글 ID
     * @throws Exception 요청 검증·서비스 호출·응답 직렬화에 실패한 경우
     */
    public void openRoom(Request request, Response response, Callback callback, String rawPostId)
            throws Exception {
        List<String> headers = request.getHeaders().getValuesList(HttpHeader.AUTHORIZATION);
        String sessionId = null;
        if (headers.size() == 1) {
            String header = headers.get(0);
            if (header.regionMatches(true, 0, "Bearer ", 0, 7)) {
                sessionId = header.substring(7);
            }
        }
        final long postId;
        try {
            if (!rawPostId.matches("[0-9]{1,19}")) {
                throw new NumberFormatException();
            }
            postId = Long.parseLong(rawPostId);
        } catch (NumberFormatException failure) {
            throw new ApplicationException(
                    ApplicationException.Reason.INVALID_REQUEST, "게시글 ID는 유효한 정수여야 합니다."
            );
        }
        ChatRoomService.OpenResult result = service.openRoom(sessionId, postId);
        responseWriter.write(response, callback, result.created() ? 201 : 200, result.room());
    }
}
