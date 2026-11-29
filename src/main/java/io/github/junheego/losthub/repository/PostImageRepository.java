package io.github.junheego.losthub.repository;

import io.github.junheego.losthub.domain.PostImage;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** 이미지 메타데이터·수량 슬롯·실패 정리 상태의 매개변수 SQL을 제공한다. */
public final class PostImageRepository {
    /** 기본 이미지 저장소를 생성한다. */
    public PostImageRepository() { }

    /**
     * 게시글의 모든 슬롯 또는 공개 가능한 이미지를 조회한다.
     * @param c 서비스 소유 연결
     * @param postId 게시글 ID
     * @param readyOnly READY만 조회할지 여부
     * @return ID 순 이미지 목록
     * @throws SQLException 조회 실패 시
     */
    public List<PostImage> list(Connection c, long postId, boolean readyOnly) throws SQLException {
        try (var s = c.prepareStatement("SELECT * FROM post_images WHERE post_id=?"
                + (readyOnly ? " AND state='READY'" : "") + " ORDER BY id")) {
            s.setLong(1, postId);
            try (var r = s.executeQuery()) {
                var rows = new ArrayList<PostImage>();
                while (r.next()) rows.add(map(r));
                return rows;
            }
        }
    }

    /**
     * 작성자 검증과 게시글 잠금 이후 빈 슬롯을 예약한다.
     * @param c 트랜잭션 연결
     * @param postId 게시글 ID
     * @param slot 1부터 3까지의 슬롯
     * @param key 서버 생성 객체 키
     * @param type MIME 유형
     * @param size 정규화 바이트 수
     * @return 예약 이미지
     * @throws SQLException 저장 실패 시
     */
    public PostImage reserve(Connection c, long postId, int slot, String key, String type, int size) throws SQLException {
        try (var s = c.prepareStatement("INSERT INTO post_images(post_id,slot_no,object_key,content_type,byte_size,state) "
                + "VALUES(?,?,?,?,?,'PENDING')", Statement.RETURN_GENERATED_KEYS)) {
            s.setLong(1, postId); s.setInt(2, slot); s.setString(3, key); s.setString(4, type); s.setInt(5, size);
            s.executeUpdate();
            try (var keys = s.getGeneratedKeys()) {
                if (!keys.next()) throw new SQLException("Image ID unavailable.");
                return find(c, keys.getLong(1), false).orElseThrow(() -> new SQLException("Image unavailable."));
            }
        }
    }

    /**
     * 슬롯별 사용 여부를 조회한다.
     * @param c 트랜잭션 연결
     * @param postId 잠근 게시글 ID
     * @return 1~3 중 비어 있는 첫 슬롯, 없으면 0
     * @throws SQLException 조회 실패 시
     */
    public int freeSlot(Connection c, long postId) throws SQLException {
        boolean[] used = new boolean[4];
        try (var s = c.prepareStatement("SELECT slot_no FROM post_images WHERE post_id=?")) {
            s.setLong(1, postId);
            try (var r = s.executeQuery()) { while (r.next()) used[r.getInt(1)] = true; }
        }
        for (int slot = 1; slot <= 3; slot++) if (!used[slot]) return slot;
        return 0;
    }

    /**
     * 이미지 행을 선택적으로 잠그고 조회한다.
     * @param c 서비스 소유 연결
     * @param id 이미지 ID
     * @param lock 행 잠금 여부
     * @return 존재하면 메타데이터
     * @throws SQLException 조회 실패 시
     */
    public Optional<PostImage> find(Connection c, long id, boolean lock) throws SQLException {
        try (var s = c.prepareStatement("SELECT * FROM post_images WHERE id=?" + (lock ? " FOR UPDATE" : ""))) {
            s.setLong(1, id);
            try (var r = s.executeQuery()) { return r.next() ? Optional.of(map(r)) : Optional.empty(); }
        }
    }

    /**
     * 커밋 결과가 불명확한 예약을 고유 키로 재확인한다.
     * @param c 서비스 소유 연결
     * @param key 서버 생성 키
     * @return 존재하는 예약
     * @throws SQLException 조회 실패 시
     */
    public Optional<PostImage> findKey(Connection c, String key) throws SQLException {
        try (var s = c.prepareStatement("SELECT * FROM post_images WHERE object_key=?")) {
            s.setString(1, key);
            try (var r = s.executeQuery()) { return r.next() ? Optional.of(map(r)) : Optional.empty(); }
        }
    }

    /**
     * 서비스가 잠근 이미지의 상태를 변경한다.
     * @param c 트랜잭션 연결
     * @param id 이미지 ID
     * @param state 새 상태
     * @throws SQLException 변경 실패 시
     */
    public void state(Connection c, long id, String state) throws SQLException {
        try (var s = c.prepareStatement("UPDATE post_images SET state=? WHERE id=?")) {
            s.setString(1, state); s.setLong(2, id); s.executeUpdate();
        }
    }

    /**
     * 이미 삭제된 객체의 정리 대기 행을 제거한다.
     * @param c 서비스 소유 연결
     * @param id 이미지 ID
     * @throws SQLException 삭제 실패 시
     */
    public void removeDeleting(Connection c, long id) throws SQLException {
        try (var s = c.prepareStatement("DELETE FROM post_images WHERE id=? AND state='DELETING'")) {
            s.setLong(1, id); s.executeUpdate();
        }
    }

    /**
     * 실패 또는 오래된 미완료 업로드를 제한 조회한다.
     * @param c 서비스 소유 연결
     * @param before 이 시각 이전의 PENDING만 만료 처리한다
     * @return 최대 30개 정리 대상
     * @throws SQLException 조회 실패 시
     */
    public List<PostImage> cleanupCandidates(Connection c, Instant before) throws SQLException {
        try (var s = c.prepareStatement("SELECT * FROM post_images WHERE state='DELETING' "
                + "OR (state='PENDING' AND created_at<?) ORDER BY id LIMIT 30")) {
            s.setTimestamp(1, Timestamp.from(before));
            try (var r = s.executeQuery()) {
                var rows = new ArrayList<PostImage>();
                while (r.next()) rows.add(map(r));
                return rows;
            }
        }
    }

    private static PostImage map(ResultSet r) throws SQLException {
        return new PostImage(r.getLong("id"), r.getLong("post_id"), r.getString("object_key"),
                r.getString("content_type"), r.getInt("byte_size"), r.getString("state"));
    }
}
