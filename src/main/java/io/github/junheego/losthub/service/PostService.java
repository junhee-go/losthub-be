package io.github.junheego.losthub.service;

import io.github.junheego.losthub.domain.*;
import io.github.junheego.losthub.dto.*;
import io.github.junheego.losthub.exception.ApplicationException;
import io.github.junheego.losthub.repository.PostRepository;
import io.github.junheego.losthub.repository.UserRepository;
import io.github.junheego.losthub.session.SessionResolver;
import javax.sql.DataSource;
import java.sql.*;
import java.time.*;
import java.util.*;
import static io.github.junheego.losthub.exception.ApplicationException.Reason.*;

/** 게시글의 인증·작성자 권한·상태 규칙과 트랜잭션을 담당한다. */
public final class PostService {
    private final DataSource dataSource;
    private final PostRepository posts;
    private final UserRepository users = new UserRepository();
    private final SessionAuthenticationService authentication;
    private final Clock clock;

    /**
     * 공통 연결 풀과 인증 지점을 연결한다.
     *
     * @param dataSource 연결 풀
     *
     * @param posts 게시글 저장소
     *
     * @param resolver 채팅과 공유하는 세션 검증기
     *
     * @param clock 저장 시각 제공자
     */
    public PostService(DataSource dataSource, PostRepository posts, SessionResolver resolver, Clock clock) {
        this.dataSource = dataSource; this.posts = posts; this.authentication = new SessionAuthenticationService(resolver); this.clock = clock;
    }

    /**
     * 텍스트 글을 등록한다. 이미지 저장은 기존 별도 이미지 경로를 사용한다.
     *
     * @param request 등록 입력
     *
     * @param sessionId 세션 ID
     *
     * @return 등록 결과
     *
     * @throws SQLException 저장 실패
     */
    public PostResponse createPost(PostRequest request, String sessionId) throws SQLException {
        long userId = authentication.requireUserId(sessionId); validate(request);
        Post post = new Post(0, userId, request.getType() == null ? PostType.FOUND : request.getType(), text(request.getItemName()),
                optional(request.getCategory()), optional(request.getLocation()), request.getEventDate(), text(request.getFeatures()),
                text(request.getDescription()), PostStatus.ACTIVE, now(), null, 0);
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try {
                Post saved = posts.save(connection, post);
                PostResponse result = response(connection, saved);
                connection.commit(); return result;
            }
            catch (SQLException | RuntimeException failure) { rollback(connection, failure); throw failure; }
        }
    }

    /**
     * 완료 글을 포함한 미삭제 상세를 조회한다.
     *
     * @param id 게시글 ID
     *
     * @param sessionId 세션 ID
     *
     * @return 상세
     *
     * @throws SQLException 조회 실패
     */
    public PostResponse getPost(long id, String sessionId) throws SQLException {
        authentication.requireUserId(sessionId);
        try (Connection connection = dataSource.getConnection()) { return response(connection, load(connection, id)); }
    }

    /**
     * 진행 중 미삭제 글을 등록 시각 최신순으로 조회한다.
     *
     * @param query 검색 조건
     *
     * @param sessionId 세션 ID
     *
     * @return 조회 결과
     *
     * @throws SQLException 조회 실패
     */
    public List<PostResponse> searchPosts(PostSearchRequest query, String sessionId) throws SQLException {
        authentication.requireUserId(sessionId);
        if (query == null) query = new PostSearchRequest(null, null, null, null, null, null);
        if (query.getStartDate() != null && query.getEndDate() != null && query.getStartDate().isAfter(query.getEndDate())) throw invalid("기간을 확인하세요.");
        String keyword = text(query.getKeyword()).replaceAll("(?U)\\s+", " ");
        query = new PostSearchRequest(keyword, query.getType(), text(query.getCategory()), text(query.getLocation()), query.getStartDate(), query.getEndDate());
        try (Connection connection = dataSource.getConnection()) { return responses(connection, posts.search(connection, query)); }
    }

    /**
     * 내 미삭제 글을 완료 포함 조회한다.
     *
     * @param sessionId 세션 ID
     *
     * @return 내 글
     *
     * @throws SQLException 조회 실패
     */
    public List<PostResponse> getMyPosts(String sessionId) throws SQLException {
        long userId = authentication.requireUserId(sessionId);
        try (Connection connection = dataSource.getConnection()) { return responses(connection, posts.findByAuthorId(connection, userId)); }
    }

    /**
     * 내 진행 글을 전체 교체 수정한다. 유형은 바꾸지 못한다.
     *
     * @param id 게시글 ID
     *
     * @param request 수정 입력
     *
     * @param sessionId 세션 ID
     *
     * @return 수정 결과
     *
     * @throws SQLException DB 실패
     */
    public PostResponse updatePost(long id, PostRequest request, String sessionId) throws SQLException {
        return change(id, request, sessionId, 0);
    }

    /**
     * 내 진행 글을 되돌릴 수 없게 완료한다.
     *
     * @param id 게시글 ID
     *
     * @param sessionId 세션 ID
     *
     * @throws SQLException DB 실패
     */
    public void completePost(long id, String sessionId) throws SQLException { change(id, null, sessionId, 1); }

    /**
     * 내 글을 물리 삭제하지 않고 삭제 시각만 기록한다.
     *
     * @param id 게시글 ID
     *
     * @param sessionId 세션 ID
     *
     * @throws SQLException DB 실패
     */
    public void softDeletePost(long id, String sessionId) throws SQLException { change(id, null, sessionId, 2); }

    private PostResponse change(long id, PostRequest request, String sessionId, int operation) throws SQLException {
        long userId = authentication.requireUserId(sessionId);
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try {
                Post current = load(connection, id);
                if (current.getAuthorId() != userId) throw new ApplicationException(POST_ACCESS_DENIED, "작성자만 처리할 수 있습니다.");
                if (operation != 2 && current.getStatus() != PostStatus.ACTIVE) throw new ApplicationException(POST_NOT_ACTIVE, "완료된 글은 변경할 수 없습니다.");
                Post next;
                if (operation == 0) {
                    validate(request);
                    if (request.getType() != null && request.getType() != current.getType()) throw invalid("게시글 유형은 변경할 수 없습니다.");
                    next = new Post(id, userId, current.getType(), text(request.getItemName()), optional(request.getCategory()), optional(request.getLocation()),
                            request.getEventDate(), text(request.getFeatures()), text(request.getDescription()), current.getStatus(), current.getCreatedAt(), null, current.getVersion());
                } else {
                    next = new Post(id, userId, current.getType(), current.getItemName(), current.getCategory(), current.getLocation(), current.getEventDate(),
                            current.getFeatures(), current.getDescription(), operation == 1 ? PostStatus.COMPLETED : current.getStatus(), current.getCreatedAt(),
                            operation == 2 ? now() : null, current.getVersion());
                }
                if (!posts.update(connection, next)) throw new ApplicationException(POST_CONFLICT, "다른 요청으로 글이 변경되었습니다. 다시 조회하세요.");
                PostResponse result = response(connection, next);
                connection.commit(); return result;
            } catch (SQLException | RuntimeException failure) { rollback(connection, failure); throw failure; }
        }
    }

    private Post load(Connection connection, long id) throws SQLException {
        if (id <= 0) throw invalid("게시글 ID는 양수여야 합니다.");
        Post post = posts.findById(connection, id).orElseThrow(() -> new ApplicationException(POST_NOT_FOUND, "게시글을 찾을 수 없습니다."));
        if (post.getDeletedAt() != null) throw new ApplicationException(POST_NOT_FOUND, "게시글을 찾을 수 없습니다.");
        return post;
    }
    private static void validate(PostRequest request) {
        if (request == null || text(request.getItemName()).isBlank()) throw invalid("물품명이 필요합니다.");
        if (text(request.getItemName()).length() > 200 || text(request.getCategory()).length() > 100 || text(request.getLocation()).length() > 100
                || text(request.getFeatures()).length() > 2000 || text(request.getDescription()).length() > 10000) throw invalid("입력 길이를 초과했습니다.");
    }
    private static String text(String value) { return value == null ? "" : value.strip(); }
    private static String optional(String value) { return text(value).isBlank() ? "미지정" : text(value); }
    private LocalDateTime now() { return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC); }
    private static ApplicationException invalid(String message) { return new ApplicationException(INVALID_REQUEST, message); }
    private static void rollback(Connection connection, Exception failure) {
        try { connection.rollback(); } catch (SQLException rollbackFailure) { failure.addSuppressed(rollbackFailure); }
    }
    private PostResponse response(Connection connection, Post post) throws SQLException {
        return responses(connection, List.of(post)).get(0);
    }

    private List<PostResponse> responses(Connection connection, List<Post> rows) throws SQLException {
        Set<Long> authorIds = new LinkedHashSet<>();
        for (Post row : rows) authorIds.add(row.getAuthorId());
        Map<Long, String> names = users.findUsernamesByIds(connection, authorIds);
        List<PostResponse> result = new ArrayList<>();
        for (Post row : rows) {
            String username = names.get(row.getAuthorId());
            if (username == null) throw new SQLException("게시글 작성자 정보를 찾을 수 없습니다.");
            result.add(response(row, username));
        }
        return List.copyOf(result);
    }

    private PostResponse response(Post post, String authorUsername) {
        return new PostResponse(post.getPostId(), post.getAuthorId(), authorUsername, post.getType(), post.getItemName(), post.getCategory(), post.getLocation(),
                post.getEventDate() == null ? null : post.getEventDate().toString(), post.getFeatures(), post.getDescription(), post.getStatus(),
                post.getCreatedAt().toInstant(ZoneOffset.UTC).toString(), List.of());
    }
}
