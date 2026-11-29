package io.github.junheego.losthub.dto;

import java.time.*;
import java.util.*;
import io.github.junheego.losthub.domain.*;
/** 게시글 전체 입력. 생성 시 null 유형은 FOUND, null 날짜는 미입력이다. HTTP 등록 요청의 생략 날짜 기본값은 컨트롤러가 정한다. */
public final class PostRequest {
    private final PostType type;
    private final String itemName;
    private final String category;
    private final String location;
    private final LocalDate eventDate;
    private final String features;
    private final String description;
    /** 값을 생성한다.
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
     */
    public PostRequest(PostType type, String itemName, String category, String location, LocalDate eventDate, String features, String description) {
        this.type = type;
        this.itemName = itemName;
        this.category = category;
        this.location = location;
        this.eventDate = eventDate;
        this.features = features;
        this.description = description;
    }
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
}
