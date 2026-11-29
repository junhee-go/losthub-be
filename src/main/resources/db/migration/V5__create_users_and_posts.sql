CREATE TABLE users (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    username VARCHAR(20) NOT NULL UNIQUE,
    password_hash VARCHAR(255) NOT NULL,
    created_at TIMESTAMP(6) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE posts (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    author_id BIGINT NOT NULL,
    type VARCHAR(10) NOT NULL CHECK (type IN ('LOST', 'FOUND')),
    item_name VARCHAR(200) NOT NULL,
    category VARCHAR(100) NOT NULL,
    location VARCHAR(100) NOT NULL,
    event_date DATE NULL,
    features VARCHAR(2000) NOT NULL,
    description TEXT NOT NULL,
    status VARCHAR(12) NOT NULL CHECK (status IN ('ACTIVE', 'COMPLETED')),
    created_at TIMESTAMP(6) NOT NULL,
    deleted_at TIMESTAMP(6) NULL,
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT fk_posts_author FOREIGN KEY (author_id) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE INDEX ix_posts_listing ON posts(status, deleted_at, created_at, id);
CREATE INDEX ix_posts_author ON posts(author_id, deleted_at, created_at);
CREATE INDEX ix_posts_event ON posts(event_date);

-- Chat foreign keys must be added in a later migration after auditing existing chat rows.
