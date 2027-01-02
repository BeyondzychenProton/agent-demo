CREATE TABLE chat_attachment (
    session_pk BIGINT UNSIGNED NOT NULL,
    attachment_id VARCHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    file_name VARCHAR(120) NOT NULL,
    byte_size INT NOT NULL,
    text_body LONGTEXT NOT NULL,
    expires_at BIGINT NOT NULL,
    request_id VARCHAR(80) CHARACTER SET ascii COLLATE ascii_bin,
    PRIMARY KEY(session_pk,attachment_id),
    UNIQUE(session_pk,request_id),
    FOREIGN KEY(session_pk) REFERENCES agent_session(id)
);
CREATE INDEX idx_chat_attachment_expiry ON chat_attachment(expires_at);
