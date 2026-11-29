package io.github.junheego.losthub.domain;

import java.time.*;
import java.util.*;
import io.github.junheego.losthub.domain.*;
/** 서버 내부의 회원 정보. 해시를 클라이언트에 직렬화하지 않는다. */
public final class User {
    private final long userId;
    private final String username;
    private final String passwordHash;
    private final LocalDateTime createdAt;
    /** 값을 생성한다.
     *
     *
     * @param userId userId 값
     *
     *
     * @param username username 값
     *
     *
     * @param passwordHash passwordHash 값
     *
     *
     * @param createdAt createdAt 값
     */
    public User(long userId, String username, String passwordHash, LocalDateTime createdAt) {
        this.userId = userId;
        this.username = username;
        this.passwordHash = passwordHash;
        this.createdAt = createdAt;
    }
    /** 값을 반환한다.
     *
     * @return userId 값 */
    public long getUserId() { return userId; }
    /** 값을 반환한다.
     *
     * @return username 값 */
    public String getUsername() { return username; }
    /** 값을 반환한다.
     *
     * @return passwordHash 값 */
    public String getPasswordHash() { return passwordHash; }
    /** 값을 반환한다.
     *
     * @return createdAt 값 */
    public LocalDateTime getCreatedAt() { return createdAt; }
    /** 작성한 글인지 확인한다.
     *
     * @param post 게시글
     *
     * @return 작성자 여부 */
    public boolean owns(Post post) { return post != null && userId == post.getAuthorId(); }
}
