package io.github.junheego.losthub.dto;

import java.time.*;
import java.util.*;
import io.github.junheego.losthub.domain.*;
/** 클라이언트에 제공할 게시글 정보. 내부 version과 삭제 정보는 노출하지 않는다. */
public final class PostResponse {
    private final long postId;
    private final long authorId;
    private final String authorUsername;
    private final PostType type;
    private final String itemName;
    private final String category;
    private final String location;
    private final String eventDate;
    private final String features;
    private final String description;
    private final PostStatus status;
    private final String createdAt;
    private final List<String> imageUrls;
    /** 값을 생성한다.
     *
     *
     * @param postId postId 값
     *
     *
     * @param authorId authorId 값
     *
     *
     * @param authorUsername 작성자 표시용 로그인 아이디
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
     * @param imageUrls imageUrls 값
     */
    public PostResponse(long postId, long authorId, String authorUsername, PostType type, String itemName, String category, String location, String eventDate, String features, String description, PostStatus status, String createdAt, List<String> imageUrls) {
        this.postId = postId;
        this.authorId = authorId;
        this.authorUsername = Objects.requireNonNull(authorUsername, "authorUsername");
        this.type = type;
        this.itemName = itemName;
        this.category = category;
        this.location = location;
        this.eventDate = eventDate;
        this.features = features;
        this.description = description;
        this.status = status;
        this.createdAt = createdAt;
        this.imageUrls = List.copyOf(imageUrls);
    }
    /** 값을 반환한다.
     *
     * @return postId 값 */
    public long getPostId() { return postId; }
    /** 값을 반환한다.
     *
     * @return authorId 값 */
    public long getAuthorId() { return authorId; }
    /**
     * 게시글 작성자의 표시용 로그인 아이디를 반환한다.
     * @return 정규화된 작성자 아이디, null이 아님
     */
    public String getAuthorUsername() { return authorUsername; }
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
    public String getEventDate() { return eventDate; }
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
    public String getCreatedAt() { return createdAt; }
    /** 값을 반환한다.
     *
     * @return imageUrls 값 */
    public List<String> getImageUrls() { return imageUrls; }
}
