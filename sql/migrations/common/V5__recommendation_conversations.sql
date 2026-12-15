CREATE TABLE recommendation_conversation (
    id VARCHAR(36) PRIMARY KEY,
    owner_id BIGINT NOT NULL REFERENCES app_user(id),
    title VARCHAR(80) NOT NULL,
    latest_turn INTEGER NOT NULL CHECK (latest_turn >= 0),
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX recommendation_conversation_owner_idx
    ON recommendation_conversation(owner_id, updated_at DESC, id DESC);

CREATE TABLE recommendation_message (
    conversation_id VARCHAR(36) NOT NULL REFERENCES recommendation_conversation(id) ON DELETE CASCADE,
    turn_no INTEGER NOT NULL CHECK (turn_no > 0),
    speaker CHAR(1) NOT NULL CHECK (speaker IN ('U', 'A')),
    text_body VARCHAR(300) NOT NULL,
    request_id VARCHAR(36),
    retrieval_query VARCHAR(300),
    category_id BIGINT,
    available_only BOOLEAN NOT NULL DEFAULT FALSE,
    is_refinement BOOLEAN NOT NULL DEFAULT FALSE,
    result_json VARCHAR(16000),
    PRIMARY KEY (conversation_id, turn_no, speaker),
    UNIQUE (conversation_id, request_id)
);
