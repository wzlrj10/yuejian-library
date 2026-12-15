CREATE TABLE revoked_jwt (
    token_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
    expires_at TIMESTAMP(6) NOT NULL,
    INDEX revoked_jwt_expires_idx (expires_at)
) ENGINE=InnoDB;
