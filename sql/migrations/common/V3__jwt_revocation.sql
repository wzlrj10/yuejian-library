CREATE TABLE revoked_jwt (
    token_id CHAR(36) PRIMARY KEY,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX revoked_jwt_expires_idx ON revoked_jwt(expires_at);
