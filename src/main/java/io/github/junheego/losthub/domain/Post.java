package io.github.junheego.losthub.domain;

import java.time.*;
import java.util.*;
import io.github.junheego.losthub.domain.*;
/** 게시글 저장 상태. version은 동시 수정 충돌 검사용이다. 상태 변경 규칙은 서비스에서 검사한다. */
public final class Post {
    private final long postId;
    private final long authorId;
    private final PostType type;
    private final String itemName;
    private final String category;
    private final String location;
    private final LocalDate eventDate;
    private final String features;
    private final String description;
    private final PostStatus status;
    private final LocalDateTime createdAt;
    private final LocalDateTime deletedAt;
    private final long version;
    /** 값을 생성한다.
     *
     *
     * @param postId postId 값
     *
     *
     * @param authorId authorId 값
     *
     *
     * @param type type 값
     *
     *
     * @param itemName itemName 값
     *
     *
     * @param category category 값
     *
     *
     * @param location location 값
     *
     *
     * @param eventDate eventDate 값
     *
     *
     * @param features features 값
     *
     *
     * @param description description 값
     *
     *
     * @param status status 값
     *
     *
     * @param createdAt createdAt 값
     *
     *
     * @param deletedAt deletedAt 값
     *
     *
     * @param version version 값
     */
    public Post(long postId, long authorId, PostType type, String itemName, String category, String location, LocalDate eventDate, String features, String description, PostStatus status, LocalDateTime createdAt, LocalDateTime deletedAt, long version) {
        this.postId = postId;
        this.authorId = authorId;
        this.type = type;
        this.itemName = itemName;
        this.category = category;
        this.location = location;
        this.eventDate = eventDate;
        this.features = features;
        this.description = description;
        this.status = status;
        this.createdAt = createdAt;
        this.deletedAt = deletedAt;
        this.version = version;
    }
    /** 값을 반환한다.
     *
     * @return postId 값 */
    public long getPostId() { return postId; }
    /** 값을 반환한다.
     *
     * @return authorId 값 */
    public long getAuthorId() { return authorId; }
    /** 값을 반환한다.
     *
     * @return type 값 */
    public PostType getType() { return type; }
    /** 값을 반환한다.
     *
     * @return itemName 값 */
    public String getItemName() { return itemName; }
    /** 값을 반환한다.
     *
     * @return category 값 */
    public String getCategory() { return category; }
    /** 값을 반환한다.
     *
     * @return location 값 */
    public String getLocation() { return location; }
    /** 값을 반환한다.
     *
     * @return eventDate 값 */
    public LocalDate getEventDate() { return eventDate; }
    /** 값을 반환한다.
     *
     * @return features 값 */
    public String getFeatures() { return features; }
    /** 값을 반환한다.
     *
     * @return description 값 */
    public String getDescription() { return description; }
    /** 값을 반환한다.
     *
     * @return status 값 */
    public PostStatus getStatus() { return status; }
    /** 값을 반환한다.
     *
     * @return createdAt 값 */
    public LocalDateTime getCreatedAt() { return createdAt; }
    /** 값을 반환한다.
     *
     * @return deletedAt 값 */
    public LocalDateTime getDeletedAt() { return deletedAt; }
    /** 값을 반환한다.
     *
     * @return version 값 */
    public long getVersion() { return version; }
    /** 수정 가능 여부를 확인한다.
     *
     * @param userId 회원 번호
     *
     * @return 진행 중 미삭제 내 글 여부 */
    public boolean canBeModifiedBy(long userId) { return authorId==userId && !isReadOnly(); }
    /** 새 채팅 가능 여부를 확인한다.
     *
     * @return 진행 중 미삭제 여부 */
    public boolean canCreateChat() { return !isReadOnly(); }
    /** 상태에 따른 읽기 전용 여부.
     *
     * @return 완료 또는 삭제 여부 */
    public boolean isReadOnly() { return status != PostStatus.ACTIVE || deletedAt != null; }
}
