ALTER TABLE chat_messages ADD COLUMN client_request_id VARBINARY(64) NULL;
CREATE UNIQUE INDEX uq_chat_messages_request ON chat_messages (room_id, sender_id, client_request_id);
