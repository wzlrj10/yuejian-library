CREATE TABLE recommendation_conversation (
    id VARCHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    title VARCHAR(80) NOT NULL,
    latest_turn INTEGER NOT NULL CHECK (latest_turn >= 0),
    updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    FOREIGN KEY (owner_id) REFERENCES app_user(id),
    INDEX recommendation_conversation_owner_idx (owner_id, updated_at DESC, id DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;

CREATE TABLE recommendation_message (
    conversation_id VARCHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    turn_no INTEGER NOT NULL CHECK (turn_no > 0),
    speaker CHAR(1) CHARACTER SET ascii COLLATE ascii_bin NOT NULL CHECK (speaker IN ('U', 'A')),
    text_body VARCHAR(300) NOT NULL,
    request_id VARCHAR(36) CHARACTER SET ascii COLLATE ascii_bin,
    retrieval_query VARCHAR(300),
    category_id BIGINT,
    available_only BOOLEAN NOT NULL DEFAULT FALSE,
    is_refinement BOOLEAN NOT NULL DEFAULT FALSE,
    result_json TEXT,
    PRIMARY KEY (conversation_id, turn_no, speaker),
    UNIQUE (conversation_id, request_id),
    FOREIGN KEY (conversation_id) REFERENCES recommendation_conversation(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;
