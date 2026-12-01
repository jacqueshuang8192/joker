-- 第三方微信登录（无限回调系统）配置、授权会话流与账号互通支持。
ALTER TABLE joker_wechat_account
    MODIFY COLUMN app_id VARCHAR(140) CHARACTER SET ascii COLLATE ascii_bin NOT NULL;

CREATE TABLE joker_wechat_config (
    id TINYINT UNSIGNED NOT NULL PRIMARY KEY,
    mode VARCHAR(16) CHARACTER SET ascii NOT NULL DEFAULT 'official',
    official_app_id VARCHAR(64) CHARACTER SET ascii NOT NULL DEFAULT '',
    official_app_secret VARCHAR(128) CHARACTER SET ascii NOT NULL DEFAULT '',
    relay_api_base VARCHAR(256) NOT NULL DEFAULT '',
    relay_client_id VARCHAR(128) CHARACTER SET ascii NOT NULL DEFAULT '',
    relay_client_secret VARCHAR(256) CHARACTER SET ascii NOT NULL DEFAULT '',
    relay_scope VARCHAR(16) CHARACTER SET ascii NOT NULL DEFAULT 'profile',
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT INTO joker_wechat_config (id, mode, relay_scope)
VALUES (1, 'official', 'profile');

CREATE TABLE joker_wechat_relay_flow (
    flow_id VARCHAR(64) CHARACTER SET ascii NOT NULL PRIMARY KEY,
    state VARCHAR(64) CHARACTER SET ascii NOT NULL UNIQUE,
    poll_token_hash BINARY(32) NOT NULL,
    purpose VARCHAR(16) CHARACTER SET ascii NOT NULL,
    bind_uid BIGINT NULL,
    device INT NOT NULL DEFAULT 1,
    client_id VARCHAR(128) CHARACTER SET ascii NOT NULL,
    verifier VARCHAR(128) CHARACTER SET ascii NOT NULL,
    authorize_url VARCHAR(1024) NOT NULL,
    status VARCHAR(16) CHARACTER SET ascii NOT NULL DEFAULT 'pending',
    result_sub VARCHAR(128) CHARACTER SET ascii NULL,
    result_nickname VARCHAR(128) NULL,
    result_avatar VARCHAR(512) NULL,
    error_message VARCHAR(255) NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    expires_at DATETIME NOT NULL,
    INDEX idx_wechat_relay_expires (expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
