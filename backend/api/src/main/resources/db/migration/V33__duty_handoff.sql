-- 原业务表决定是否待办。仅无原生经办人的待办保存值班认领与最新交接，变更历史进入运营审计。
CREATE TABLE joker_ops_duty_follow (
    kind VARCHAR(16) CHARACTER SET ascii NOT NULL,
    source_id BIGINT NOT NULL,
    owner_id BIGINT NULL COMMENT '自建账号使用固定主键，内置管理员和财务使用负数',
    note VARCHAR(500) NOT NULL DEFAULT '',
    operator_name VARCHAR(40) NOT NULL,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    revision BIGINT NOT NULL,
    PRIMARY KEY (kind,source_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
