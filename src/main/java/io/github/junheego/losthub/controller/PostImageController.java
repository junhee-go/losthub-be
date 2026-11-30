package io.github.junheego.losthub.controller;

import io.github.junheego.losthub.exception.ApplicationException;
import io.github.junheego.losthub.service.ImageValidator;
import io.github.junheego.losthub.service.PostImageService;
import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.io.Content;
import org.eclipse.jetty.server.Request;
import org.eclipse.jetty.server.Response;
import org.eclipse.jetty.util.Callback;
import java.nio.ByteBuffer;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Semaphore;

/** 원시 이미지 본문의 제한 읽기와 이미지 JSON·바이너리·삭제 HTTP 응답을 담당한다. */
public final class PostImageController {
    private final PostImageService service;
    private final JsonResponseWriter writer;
    private final Semaphore uploads = new Semaphore(1);

    /**
     * 이미지 서비스와 공통 JSON writer를 연결한다.
     * @param service 인증·검증·저장 서비스
     * @param writer 공통 응답 writer
     */
    public PostImageController(PostImageService service, JsonResponseWriter writer) {
        this.service = Objects.requireNonNull(service, "service");
        this.writer = Objects.requireNonNull(writer, "writer");
    }

    /**
     * 원시 이미지 POST, 이미지 목록·바이너리 GET 또는 개별 DELETE를 처리한다.
     * <p>DELETE는 본문 없이 처리하며 정리 완료 시 본문 없는 204, 정리 대기 시
     * 202와 {@code {"status":"DELETING"}}을 반환한다.</p>
     * @param request Bearer 세션과 업로드 시 X-File-Name·Content-Type을 가진 요청
     * @param response HTTP 응답
     * @param callback 완료 콜백
     * @param rawPostId 게시글 ID
     * @param rawImageId 목록이면 null인 이미지 ID
     * @throws Exception 인증·검증·저장·응답 처리 실패 시
     */
    public void handle(Request request, Response response, Callback callback, String rawPostId, String rawImageId)
            throws Exception {
        response.getHeaders().put(HttpHeader.CACHE_CONTROL, "no-store");
        response.getHeaders().put("X-Content-Type-Options", "nosniff");
        if (request.getHttpURI().getQuery() != null) {
            throw new ApplicationException(ApplicationException.Reason.INVALID_REQUEST, "이미지 요청은 쿼리를 지원하지 않습니다.");
        }
        long postId = ChatRequestValues.positiveId(rawPostId);
        String session = ChatRequestValues.sessionId(request);
        if (request.getMethod().equals("POST")) {
            service.authorizeUpload(session, postId);
            if (request.getLength() > ImageValidator.MAX_BYTES) throw tooLarge();
            if (!uploads.tryAcquire()) {
                throw new ApplicationException(ApplicationException.Reason.STORAGE_UNAVAILABLE, "잠시 후 업로드를 다시 시도해 주세요.");
            }
            try (var input = Content.Source.asInputStream(request)) {
                byte[] bytes = input.readNBytes(ImageValidator.MAX_BYTES + 1);
                if (bytes.length > ImageValidator.MAX_BYTES) throw tooLarge();
                var names = request.getHeaders().getValuesList("X-File-Name");
                var types = request.getHeaders().getValuesList(HttpHeader.CONTENT_TYPE);
                var result = service.upload(session, postId, names.size() == 1 ? names.get(0) : null,
                        types.size() == 1 ? types.get(0) : null, bytes);
                response.getHeaders().put(HttpHeader.LOCATION, result.url());
                writer.write(response, callback, 201, result);
            } finally { uploads.release(); }
        } else if (request.getMethod().equals("DELETE")) {
            boolean removed = service.delete(session, postId, ChatRequestValues.positiveId(rawImageId));
            if (removed) {
                response.setStatus(204);
                response.write(true, null, callback);
            } else {
                writer.write(response, callback, 202, Map.of("status", "DELETING"));
            }
        } else if (rawImageId == null) {
            writer.write(response, callback, 200, Map.of("images", service.list(session, postId)));
        } else {
            var data = service.read(session, postId, ChatRequestValues.positiveId(rawImageId));
            byte[] bytes = data.bytes();
            response.setStatus(200);
            response.getHeaders().put(HttpHeader.CONTENT_TYPE, data.contentType());
            response.getHeaders().put(HttpHeader.CONTENT_LENGTH, bytes.length);
            response.getHeaders().put(HttpHeader.CONTENT_DISPOSITION, "inline");
            response.write(true, ByteBuffer.wrap(bytes), callback);
        }
    }

    private static ApplicationException tooLarge() {
        return new ApplicationException(ApplicationException.Reason.IMAGE_TOO_LARGE, "이미지는 5 MiB 이하여야 합니다.");
    }
}
