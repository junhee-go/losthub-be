package io.github.junheego.losthub.exception;

/**
 * 클라이언트에 공개할 수 있는 오류 사유와 메시지를 전달한다.
 */
public final class ApplicationException extends RuntimeException {

    /** 애플리케이션에서 구분하는 요청 실패 사유다. */
    public enum Reason {
        /** 요청 값이 올바르지 않다. */
        INVALID_REQUEST,
        /** 유효한 로그인 세션이 필요하다. */
        UNAUTHORIZED,
        /** 게시글 작성자가 자신의 게시글에 문의했다. */
        SELF_CHAT_NOT_ALLOWED,
        /** 게시글이 존재하지 않는다. */
        POST_NOT_FOUND,
        /** 게시글 상태가 새 채팅방 생성을 허용하지 않는다. */
        POST_NOT_ACTIVE,
        /** 채팅방이 존재하지 않는다. */
        CHAT_ROOM_NOT_FOUND,
        /** 해당 채팅방의 참여자가 아니다. */
        CHAT_ROOM_ACCESS_DENIED,
        /** 동일한 메시지 요청 ID를 다른 본문으로 재사용했다. */
        MESSAGE_REQUEST_CONFLICT,
        /** 실제 인증 시스템이 아직 연결되지 않았다. */
        AUTHENTICATION_UNAVAILABLE,
        /** 게시글 작성자만 변경할 수 있다. */
        POST_ACCESS_DENIED,
        /** 실제 이미지 형식 또는 부가 정보가 올바르지 않다. */
        INVALID_IMAGE,
        /** 이미지 크기 제한을 초과했다. */
        IMAGE_TOO_LARGE,
        /** 게시글당 최대 이미지 수를 초과했다. */
        IMAGE_LIMIT_EXCEEDED,
        /** 요청한 이미지가 존재하지 않는다. */
        IMAGE_NOT_FOUND,
        /** 저장소 또는 업로드 처리 용량을 사용할 수 없다. */
        STORAGE_UNAVAILABLE,
        /** 가입 아이디가 중복이다. */
        USERNAME_ALREADY_EXISTS,
        /** 다른 요청이 게시글을 먼저 갱신했다. */
        POST_CONFLICT
    }

    /** 공통 HTTP 오류 응답으로 변환할 실패 사유다. */
    private final Reason reason;

    /**
     * 공개 가능한 메시지와 실패 사유를 가진 예외를 생성한다.
     *
     * @param reason 요청 실패 사유
     * @param message 비밀값을 포함하지 않는 사용자 안내 메시지
     */
    public ApplicationException(Reason reason, String message) {
        super(message);
        this.reason = java.util.Objects.requireNonNull(reason, "reason");
    }

    /**
     * 공통 응답 매핑에서 사용할 실패 사유를 반환한다.
     *
     * @return 요청 실패 사유
     */
    public Reason reason() {
        return reason;
    }
}
