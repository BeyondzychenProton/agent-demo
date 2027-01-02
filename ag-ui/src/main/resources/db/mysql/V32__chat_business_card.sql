CREATE TABLE chat_business_card (
    session_pk BIGINT UNSIGNED NOT NULL,
    card_id VARCHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    origin_turn_id VARCHAR(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    message_id VARCHAR(160) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    source_version CHAR(64) NOT NULL,
    block_key VARCHAR(160) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    node_key VARCHAR(32) NOT NULL,
    kind VARCHAR(16) NOT NULL,
    schema_snapshot LONGTEXT NOT NULL,
    context_ref BIGINT NOT NULL,
    PRIMARY KEY(session_pk,card_id),
    UNIQUE(session_pk,message_id,origin_turn_id,block_key,node_key),
    FOREIGN KEY(session_pk) REFERENCES agent_session(id)
);
ALTER TABLE chat_input ADD COLUMN card_response LONGTEXT;
ALTER TABLE chat_input ADD COLUMN card_id VARCHAR(36) CHARACTER SET ascii COLLATE ascii_bin;
ALTER TABLE chat_input ADD CONSTRAINT uq_chat_input_card UNIQUE(session_pk,card_id);
ALTER TABLE chat_input ADD CONSTRAINT fk_chat_input_card FOREIGN KEY(session_pk,card_id) REFERENCES chat_business_card(session_pk,card_id);
