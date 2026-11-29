package io.github.junheego.losthub.dto;

import java.time.*;
import java.util.*;
import io.github.junheego.losthub.domain.*;
/** 검색 조건. null 조건은 전체이며 기간은 실제 분실·습득 날짜 기준이다. */
public final class PostSearchRequest {
    private final String keyword;
    private final PostType type;
    private final String category;
    private final String location;
    private final LocalDate startDate;
    private final LocalDate endDate;
    /** 값을 생성한다.
     *
     *
     * @param keyword keyword 값
     *
     *
     * @param type type 값
     *
     *
     * @param category category 값
     *
     *
     * @param location location 값
     *
     *
     * @param startDate startDate 값
     *
     *
     * @param endDate endDate 값
     */
    public PostSearchRequest(String keyword, PostType type, String category, String location, LocalDate startDate, LocalDate endDate) {
        this.keyword = keyword;
        this.type = type;
        this.category = category;
        this.location = location;
        this.startDate = startDate;
        this.endDate = endDate;
    }
    /** 값을 반환한다.
     *
     * @return keyword 값 */
    public String getKeyword() { return keyword; }
    /** 값을 반환한다.
     *
     * @return type 값 */
    public PostType getType() { return type; }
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
     * @return startDate 값 */
    public LocalDate getStartDate() { return startDate; }
    /** 값을 반환한다.
     *
     * @return endDate 값 */
    public LocalDate getEndDate() { return endDate; }
}
