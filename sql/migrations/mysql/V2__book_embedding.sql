CREATE TABLE book_embedding (
    book_id BIGINT NOT NULL,
    index_key CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    content_version BIGINT NOT NULL,
    category_id BIGINT NOT NULL,
    category_name_snapshot VARCHAR(60) NOT NULL,
    embedding_model VARCHAR(120) NOT NULL,
    dimensions INTEGER NOT NULL CHECK (dimensions > 0),
    embedding MEDIUMBLOB NOT NULL,
    source_text MEDIUMTEXT NOT NULL,
    indexed_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (book_id, index_key),
    FOREIGN KEY (book_id) REFERENCES book(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;
