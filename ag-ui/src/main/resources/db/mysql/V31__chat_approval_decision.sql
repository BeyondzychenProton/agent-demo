CREATE TABLE chat_approval_decision (
    session_pk BIGINT UNSIGNED NOT NULL,
    turn_id VARCHAR(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    interaction_id VARCHAR(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    tool_call_id VARCHAR(255) NOT NULL,
    request_seq BIGINT NOT NULL,
    requested_at BIGINT NOT NULL,
    deadline_at BIGINT NOT NULL,
    decision_source VARCHAR(16),
    action VARCHAR(16),
    reason TEXT,
    decided_at BIGINT,
    delivery_state VARCHAR(24) NOT NULL,
    command_id VARCHAR(128),
    reminder BOOLEAN NOT NULL DEFAULT FALSE,
    PRIMARY KEY(session_pk,interaction_id),
    UNIQUE(session_pk,request_seq),
    FOREIGN KEY(session_pk) REFERENCES agent_session(id)
);
CREATE INDEX idx_approval_deadline ON chat_approval_decision(delivery_state,deadline_at,session_pk);
CREATE INDEX idx_approval_turn ON chat_approval_decision(session_pk,turn_id);
