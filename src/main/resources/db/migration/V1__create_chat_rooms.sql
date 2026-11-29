CREATE TABLE chat_rooms (
    id BIGINT NOT NULL AUTO_INCREMENT,
    post_id BIGINT NOT NULL,
    inquirer_id BIGINT NOT NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uq_chat_rooms_post_inquirer UNIQUE (post_id, inquirer_id),
    CONSTRAINT ck_chat_rooms_positive_ids CHECK (post_id > 0 AND inquirer_id > 0)
) ENGINE=InnoDB;

-- Add foreign keys in a later migration after the users/posts owners create those tables.
