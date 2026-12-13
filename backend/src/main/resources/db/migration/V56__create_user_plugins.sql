CREATE TABLE user_plugins (
    id VARCHAR(36) PRIMARY KEY,
    owner_id VARCHAR(36) NOT NULL,
    slug VARCHAR(48) NOT NULL,
    name VARCHAR(120) NOT NULL,
    version VARCHAR(100) NOT NULL,
    description VARCHAR(500) NOT NULL,
    icon VARCHAR(32) NOT NULL,
    plugin_type VARCHAR(24) NOT NULL,
    status VARCHAR(24) NOT NULL,
    manifest_json LONGTEXT NOT NULL,
    bundle_path VARCHAR(500) NOT NULL,
    external_url VARCHAR(1000),
    verification_log LONGTEXT,
    last_error TEXT,
    approved_at TIMESTAMP(6),
    created_at TIMESTAMP(6) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    CONSTRAINT uk_user_plugins_owner_slug UNIQUE (owner_id, slug)
);

CREATE INDEX idx_user_plugins_owner_status ON user_plugins (owner_id, status);

CREATE TABLE plugin_audit_logs (
    id VARCHAR(36) PRIMARY KEY,
    plugin_id VARCHAR(36) NOT NULL,
    owner_id VARCHAR(36) NOT NULL,
    action VARCHAR(24) NOT NULL,
    status VARCHAR(16) NOT NULL,
    detail_json LONGTEXT,
    created_at TIMESTAMP(6) NOT NULL
);

CREATE INDEX idx_plugin_audit_owner_plugin ON plugin_audit_logs (owner_id, plugin_id, created_at);
