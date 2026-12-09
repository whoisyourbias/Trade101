CREATE TABLE members (
    id BIGINT NOT NULL AUTO_INCREMENT,
    email_delivery VARCHAR(254) NOT NULL,
    email_lookup VARCHAR(254) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    password_hash VARCHAR(255) NULL,
    email_verified_at DATETIME(6) NULL,
    first_login_at DATETIME(6) NULL,
    auth_version BIGINT NOT NULL DEFAULT 0,
    connection_version BIGINT NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    CONSTRAINT uq_members_email_lookup UNIQUE (email_lookup)
);

CREATE TABLE member_auth_links (
    id BIGINT NOT NULL AUTO_INCREMENT,
    member_id BIGINT NOT NULL,
    purpose VARCHAR(24) NOT NULL,
    token_digest BINARY(32) NOT NULL,
    issued_at DATETIME(6) NOT NULL,
    expires_at DATETIME(6) NOT NULL,
    consumed_at DATETIME(6) NULL,
    superseded_at DATETIME(6) NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_member_auth_links_member FOREIGN KEY (member_id) REFERENCES members (id),
    CONSTRAINT uq_member_auth_links_digest UNIQUE (token_digest),
    INDEX ix_member_auth_links_lookup (member_id, purpose, consumed_at, superseded_at)
);

CREATE TABLE member_kiwoom_connections (
    member_id BIGINT NOT NULL,
    app_key_fingerprint BINARY(32) NOT NULL,
    credential_ciphertext VARBINARY(32788) NOT NULL,
    nonce BINARY(12) NOT NULL,
    encryption_key_id VARCHAR(64) NOT NULL,
    validated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (member_id),
    CONSTRAINT fk_member_kiwoom_connections_member FOREIGN KEY (member_id) REFERENCES members (id),
    CONSTRAINT uq_member_kiwoom_connections_app_key UNIQUE (app_key_fingerprint)
);
