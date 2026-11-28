package io.github.junheego.losthub.dto;

/**
 * 서버 상태 확인 결과를 나타낸다.
 *
 * @param status 서버 프로세스 상태
 */
public record HealthResponse(String status) {

    /**
     * 서버가 요청을 처리할 수 있는 상태 응답을 생성한다.
     *
     * @return 상태값이 {@code UP}인 응답
     */
    public static HealthResponse up() {
        return new HealthResponse("UP");
    }
}
