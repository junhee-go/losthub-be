CREATE TABLE chat_messages (
    id BIGINT NOT NULL AUTO_INCREMENT,
    room_id BIGINT NOT NULL,
    sender_id BIGINT NOT NULL,
    content TEXT NOT NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT fk_chat_messages_room FOREIGN KEY (room_id) REFERENCES chat_rooms (id),
    CONSTRAINT ck_chat_messages_sender CHECK (sender_id > 0),
    CONSTRAINT ck_chat_messages_content CHECK (CHAR_LENGTH(TRIM(content)) > 0 AND CHAR_LENGTH(content) <= 4000)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE INDEX ix_chat_messages_room_id ON chat_messages (room_id, id);
CREATE INDEX ix_chat_rooms_inquirer_id ON chat_rooms (inquirer_id, id);

-- Add the sender foreign key after the users owner introduces that table.
