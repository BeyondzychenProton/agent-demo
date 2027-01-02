ALTER TABLE agent_session ADD COLUMN input_seq BIGINT NOT NULL DEFAULT 0;
ALTER TABLE agent_session ADD COLUMN interaction_revision BIGINT NOT NULL DEFAULT 0;
ALTER TABLE agent_session ADD COLUMN protocol_version INT NOT NULL DEFAULT 1;
CREATE TABLE chat_input (
    session_pk BIGINT UNSIGNED NOT NULL,
    request_id VARCHAR(80) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    seq BIGINT NOT NULL,
    kind VARCHAR(16) NOT NULL,
    payload_hash CHAR(64) NOT NULL,
    payload LONGTEXT NOT NULL,
    snapshot LONGTEXT NOT NULL,
    state VARCHAR(24) NOT NULL,
    route VARCHAR(16),
    target_turn_id VARCHAR(128),
    command_id VARCHAR(128),
    message_id VARCHAR(160),
    accepted_at BIGINT NOT NULL,
    version BIGINT NOT NULL DEFAULT 1,
    PRIMARY KEY(session_pk,request_id),
    UNIQUE(session_pk,seq),
    FOREIGN KEY(session_pk) REFERENCES agent_session(id)
);
CREATE INDEX idx_chat_input_head ON chat_input(session_pk,state,seq);
CREATE INDEX idx_chat_input_recovery ON chat_input(state,session_pk);
