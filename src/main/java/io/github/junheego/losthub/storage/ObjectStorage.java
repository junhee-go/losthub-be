package io.github.junheego.losthub.storage;

import java.io.IOException;

/** 비공개 객체 저장소의 제한된 이미지 읽기·쓰기·정리를 제공한다. */
public interface ObjectStorage extends AutoCloseable {
    /** @return 실제 저장소가 구성되어 있으면 참 */
    default boolean configured() { return true; }

    /**
     * 서버가 생성한 고유 키에 이미지를 저장한다.
     * @param key 내부 객체 키
     * @param contentType 검증된 MIME 유형
     * @param bytes 검증된 이미지
     * @throws IOException 저장 실패 시
     */
    void put(String key, String contentType, byte[] bytes) throws IOException;

    /**
     * 저장된 이미지를 크기 제한 안에서 읽는다.
     * @param key 내부 객체 키
     * @return 이미지 바이트
     * @throws IOException 조회 실패 또는 크기 초과 시
     */
    byte[] get(String key) throws IOException;

    /**
     * 실패한 업로드 객체를 멱등적으로 삭제한다.
     * @param key 내부 객체 키
     * @throws IOException 삭제 실패 시
     */
    void delete(String key) throws IOException;

    /** 저장소 클라이언트 자원을 정리한다. */
    @Override
    default void close() { }
}
