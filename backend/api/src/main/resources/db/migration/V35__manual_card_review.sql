-- 账号身份独立于可复用的自增编号。旧版后台回退期间创建的账号可为空，新版首次成功登录时补齐。
ALTER TABLE joker_ops_account
    ADD operator_key CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NULL,
    ADD UNIQUE KEY uk_ops_account_operator_key(operator_key);
UPDATE joker_ops_account SET operator_key = LOWER(HEX(RANDOM_BYTES(16))) WHERE operator_key IS NULL;

-- 门槛为 0 时沿用原派发流程。审批中的记录不改玩家余额，也不预扣代理库存。
CREATE TABLE joker_ops_card_policy (
    id TINYINT NOT NULL PRIMARY KEY,
    threshold_cards INT NOT NULL DEFAULT 0
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
INSERT INTO joker_ops_card_policy(id, threshold_cards) VALUES (1, 0);

ALTER TABLE joker_ops_card_issue
    ADD applicant_key VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    ADD review_state VARCHAR(10) CHARACTER SET ascii NOT NULL DEFAULT 'issued',
    ADD threshold_cards INT NULL,
    ADD reviewer_name VARCHAR(64) NULL,
    ADD reviewer_key VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    ADD review_reason VARCHAR(200) NULL,
    ADD reviewed_at DATETIME NULL,
    ADD KEY ix_card_review_queue(review_state, created_at, request_id),
    ADD KEY ix_card_review_applicant(applicant_key, created_at, request_id);
