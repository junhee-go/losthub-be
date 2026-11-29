package io.github.junheego.losthub.controller;

import io.github.junheego.losthub.domain.PostType;
import io.github.junheego.losthub.dto.*;
import io.github.junheego.losthub.exception.ApplicationException;
import io.github.junheego.losthub.service.PostService;
import org.eclipse.jetty.server.Request;
import org.eclipse.jetty.server.Response;
import org.eclipse.jetty.util.Callback;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.time.format.DateTimeParseException;
import java.util.*;

/** 게시글 HTTP 입력만 해석하고 규칙 검사는 서비스에 위임한다. */
public final class PostController {
    private static final Set<String> FIELDS = Set.of("type", "itemName", "category", "location", "eventDate", "features", "description");
    private static final Set<String> FILTERS = Set.of("keyword", "type", "category", "location", "startDate", "endDate");
    private final PostService service;
    private final JsonRequestReader reader;
    private final JsonResponseWriter writer;
    private final Clock clock;
    /**
     * 게시글 HTTP 의존성을 연결한다.
     *
     * @param service 게시글 서비스
     *
     * @param reader 공통 reader
     *
     * @param writer 공통 writer
     *
     * @param clock 등록 당일을 계산하는 시계
     */
    public PostController(PostService service, JsonRequestReader reader, JsonResponseWriter writer, Clock clock) {
        this.service = service; this.reader = reader; this.writer = writer; this.clock = clock;
    }
    /**
     * 텍스트 글을 등록한다. eventDate 생략은 오늘, 명시적 null·빈 값은 미입력이다.
     *
     * @param request JSON 요청
     *
     * @param response 응답
     *
     * @param callback 완료 통지
     *
     * @throws Exception 입력·등록·응답 실패
     */
    public void create(Request request, Response response, Callback callback) throws Exception {
        writer.write(response, callback, 201, service.createPost(postRequest(request, true), ChatRequestValues.sessionId(request)));
    }
    /**
     * 검색 조건을 해석한다. 모든 필터는 선택이다.
     *
     * @param request 검색 요청
     *
     * @param response 응답
     *
     * @param callback 완료 통지
     *
     * @throws Exception 입력·조회·응답 실패
     */
    public void search(Request request, Response response, Callback callback) throws Exception {
        Map<String, String> q = query(request);
        var search = new PostSearchRequest(q.get("keyword"), type(q.get("type")), q.get("category"), q.get("location"), date(q.get("startDate")), date(q.get("endDate")));
        writer.write(response, callback, 200, service.searchPosts(search, ChatRequestValues.sessionId(request)));
    }
    /**
     * 내 미삭제 글을 조회한다.
     *
     * @param request 요청
     *
     * @param response 응답
     *
     * @param callback 완료 통지
     *
     * @throws Exception 인증·조회·응답 실패
     */
    public void mine(Request request, Response response, Callback callback) throws Exception {
        writer.write(response, callback, 200, service.getMyPosts(ChatRequestValues.sessionId(request)));
    }
    /**
     * 상세를 조회한다.
     *
     * @param request 요청
     *
     * @param response 응답
     *
     * @param callback 완료 통지
     *
     * @param rawId 게시글 ID
     *
     * @throws Exception 입력·조회·응답 실패
     */
    public void detail(Request request, Response response, Callback callback, String rawId) throws Exception {
        writer.write(response, callback, 200, service.getPost(ChatRequestValues.positiveId(rawId), ChatRequestValues.sessionId(request)));
    }
    /**
     * 전체 내용 교체 수정을 처리한다. 생략된 날짜는 미입력으로 처리한다.
     *
     * @param request JSON 요청
     *
     * @param response 응답
     *
     * @param callback 완료 통지
     *
     * @param rawId 게시글 ID
     *
     * @throws Exception 입력·권한·수정·응답 실패
     */
    public void update(Request request, Response response, Callback callback, String rawId) throws Exception {
        writer.write(response, callback, 200, service.updatePost(ChatRequestValues.positiveId(rawId), postRequest(request, false), ChatRequestValues.sessionId(request)));
    }
    /**
     * 완료 처리한다.
     *
     * @param request 요청
     *
     * @param response 응답
     *
     * @param callback 완료 통지
     *
     * @param rawId 게시글 ID
     *
     * @throws Exception 권한·변경·응답 실패
     */
    public void complete(Request request, Response response, Callback callback, String rawId) throws Exception {
        service.completePost(ChatRequestValues.positiveId(rawId), ChatRequestValues.sessionId(request));
        writer.write(response, callback, 200, Map.of("status", "OK"));
    }
    /**
     * 소프트 삭제한다.
     *
     * @param request 요청
     *
     * @param response 응답
     *
     * @param callback 완료 통지
     *
     * @param rawId 게시글 ID
     *
     * @throws Exception 권한·변경·응답 실패
     */
    public void delete(Request request, Response response, Callback callback, String rawId) throws Exception {
        service.softDeletePost(ChatRequestValues.positiveId(rawId), ChatRequestValues.sessionId(request));
        writer.write(response, callback, 200, Map.of("status", "OK"));
    }
    private PostRequest postRequest(Request request, boolean create) {
        var node = reader.read(request, FIELDS);
        LocalDate eventDate = create && !node.has("eventDate") ? LocalDate.now(clock) : date(reader.text(node, "eventDate"));
        return new PostRequest(type(reader.text(node, "type")), reader.text(node, "itemName"), reader.text(node, "category"),
                reader.text(node, "location"), eventDate, reader.text(node, "features"), reader.text(node, "description"));
    }
    private static PostType type(String value) {
        if (value == null || value.isBlank()) return null;
        try { return PostType.valueOf(value); } catch (IllegalArgumentException failure) { throw invalid(); }
    }
    private static LocalDate date(String value) {
        if (value == null || value.isBlank()) return null;
        if (!value.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) throw invalid();
        try { return LocalDate.parse(value); } catch (DateTimeParseException failure) { throw invalid(); }
    }
    private static Map<String, String> query(Request request) {
        String raw = request.getHttpURI().getQuery(); Map<String, String> values = new HashMap<>();
        if (raw == null || raw.isEmpty()) return values;
        if (raw.length() > 4096) throw invalid();
        try {
            for (String pair : raw.split("&", -1)) {
                String[] parts = pair.split("=", 2);
                String key = URLDecoder.decode(parts[0], StandardCharsets.UTF_8);
                String value = parts.length == 2 ? URLDecoder.decode(parts[1], StandardCharsets.UTF_8) : "";
                if (!FILTERS.contains(key) || values.putIfAbsent(key, value) != null) throw invalid();
            }
        } catch (IllegalArgumentException failure) { throw invalid(); }
        return values;
    }
    private static ApplicationException invalid() { return new ApplicationException(ApplicationException.Reason.INVALID_REQUEST, "검색 조건과 날짜·유형을 확인하세요."); }
}
