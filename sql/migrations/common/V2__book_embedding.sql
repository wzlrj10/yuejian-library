CREATE TABLE book_embedding (
    book_id BIGINT NOT NULL,
    index_key CHAR(64) NOT NULL,
    content_version BIGINT NOT NULL,
    category_id BIGINT NOT NULL,
    category_name_snapshot VARCHAR(60) NOT NULL,
    embedding_model VARCHAR(120) NOT NULL,
    dimensions INTEGER NOT NULL CHECK (dimensions > 0),
    embedding BYTEA NOT NULL,
    source_text TEXT NOT NULL,
    indexed_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (book_id, index_key),
    FOREIGN KEY (book_id) REFERENCES book(id) ON DELETE CASCADE
);
