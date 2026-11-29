CREATE TABLE post_images (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    post_id BIGINT NOT NULL CHECK (post_id > 0),
    slot_no INT NOT NULL CHECK (slot_no BETWEEN 1 AND 3),
    object_key VARCHAR(200) NOT NULL UNIQUE,
    content_type VARCHAR(20) NOT NULL CHECK (content_type IN ('image/jpeg', 'image/png')),
    byte_size INT NOT NULL CHECK (byte_size BETWEEN 1 AND 5242880),
    state VARCHAR(20) NOT NULL CHECK (state IN ('PENDING', 'READY', 'DELETING')),
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    UNIQUE (post_id, slot_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE INDEX idx_post_images_cleanup ON post_images (state, created_at);
