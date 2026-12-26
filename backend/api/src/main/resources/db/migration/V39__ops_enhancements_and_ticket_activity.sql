-- V39: 筹码幂等兑回回执、在线客服可配置快捷回复库、工单活跃度追踪、代理分佣结算台账及核心慢查询索引。

CREATE TABLE joker_chip_redemption (
    game_id SMALLINT NOT NULL,
    uid BIGINT NOT NULL,
    request_id VARCHAR(64) NOT NULL,
    wanted INT NOT NULL DEFAULT 0,
    redeemed_chips INT NOT NULL DEFAULT 0,
    gold_credited BIGINT NOT NULL DEFAULT 0,
    accepted BOOLEAN NOT NULL DEFAULT FALSE,
    chips_after INT NOT NULL DEFAULT 0,
    money_after BIGINT NOT NULL DEFAULT 0,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (game_id, uid, request_id),
    KEY ix_chip_redeem_uid_time (uid, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE joker_support_quick_reply (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    scope VARCHAR(16) NOT NULL DEFAULT 'both',
    category VARCHAR(32) NOT NULL DEFAULT '通用',
    title VARCHAR(64) NOT NULL,
    content VARCHAR(1000) NOT NULL,
    sort_order INT NOT NULL DEFAULT 0,
    updated_by VARCHAR(40) NOT NULL DEFAULT 'system',
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    KEY ix_quick_reply_scope_order (scope, sort_order, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT INTO joker_support_quick_reply (scope, category, title, content, sort_order, updated_by) VALUES
('chat', '接待问候', '首次接待问候', '您好，很高兴为您服务！请发送您的玩家 UID、相关房号或截图说明，我马上为您核实。', 10, 'system'),
('chat', '充值对账', '充值未到账核查', '请提供您的支付渠道（微信/支付宝）、付款时间与商户订单号，我们立即与财务账单核对补发。', 20, 'system'),
('both', '兑换核销', '积分兑换码核销确认', '已收到您的积分商城兑换码，核实无误后将立即为您安排发放并登记核销状态，请稍候。', 30, 'system'),
('both', '结算争议', '牌谱复盘核查受理', '已为您锁定对应房间与局号牌谱进行逐手复核，核查结论将第一时间同步至您的工单进度。', 40, 'system'),
('both', '账号申诉', '账号找回与密码重置', '已核验您的账号归属信息，稍后将为您重置登录凭据并签发新的一次性恢复码，请妥善保存。', 50, 'system'),
('case', '结单致谢', '问题处理完毕结单', '您反馈的问题已核实处理完毕，相关资产或状态已同步更新，请重新进入大厅查看，祝您游戏愉快！', 60, 'system');

CREATE TABLE joker_agent_settlement (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    agent_id BIGINT NOT NULL,
    request_id VARCHAR(64) NOT NULL,
    amount_cents BIGINT NOT NULL,
    settle_kind VARCHAR(16) NOT NULL DEFAULT 'withdraw',
    cards_granted INT NOT NULL DEFAULT 0,
    payee_info VARCHAR(200) NOT NULL DEFAULT '',
    state VARCHAR(16) NOT NULL DEFAULT 'pending',
    reviewer_name VARCHAR(64) NULL,
    review_note VARCHAR(200) NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    reviewed_at DATETIME NULL,
    UNIQUE KEY uk_agent_settlement_req (request_id),
    KEY ix_agent_settlement_agent_time (agent_id, created_at, id),
    KEY ix_agent_settlement_state_time (state, created_at, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

ALTER TABLE ims_tpuser
    ADD settled_commission_cents BIGINT NOT NULL DEFAULT 0;

ALTER TABLE joker_ops_case
    ADD staff_unread INT NOT NULL DEFAULT 0,
    ADD last_activity_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    ADD KEY ix_case_state_activity (state, staff_unread, last_activity_at, id);

UPDATE joker_ops_case SET last_activity_at = COALESCE(resolved_at, created_at);

-- 订单与渠道对账索引（joker_channel 列宽 VARCHAR(20)，直接完整建索引以兼容 MySQL 5.7/8.0）
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ims_tporders' AND index_name = 'idx_tporders_status_channel'),
    'SELECT 1', 'ALTER TABLE `ims_tporders` ADD INDEX `idx_tporders_status_channel` (`ordersstatus`, `joker_channel`, `orderid`)');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ims_tporders' AND index_name = 'idx_tporders_status_create_at'),
    'SELECT 1', 'ALTER TABLE `ims_tporders` ADD INDEX `idx_tporders_status_create_at` (`ordersstatus`, `create_at`)');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 代理表高频检索索引
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ims_tpuser' AND index_name = 'idx_tpuser_username'),
    'SELECT 1', 'ALTER TABLE `ims_tpuser` ADD INDEX `idx_tpuser_username` (`username`(191))');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ims_tpuser' AND index_name = 'idx_tpuser_userid'),
    'SELECT 1', 'ALTER TABLE `ims_tpuser` ADD INDEX `idx_tpuser_userid` (`userid`)');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ims_tpuser' AND index_name = 'idx_tpuser_parent_id'),
    'SELECT 1', 'ALTER TABLE `ims_tpuser` ADD INDEX `idx_tpuser_parent_id` (`parentid`, `id`)');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ims_tpuser' AND index_name = 'idx_tpuser_status_id'),
    'SELECT 1', 'ALTER TABLE `ims_tpuser` ADD INDEX `idx_tpuser_status_id` (`status`, `id`)');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 玩家档案、台账与在线客服轮询覆盖索引
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'joker_hundred_order' AND index_name = 'ix_hundred_order_uid_round'),
    'SELECT 1', 'ALTER TABLE `joker_hundred_order` ADD INDEX `ix_hundred_order_uid_round` (`uid`, `round_id`)');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'joker_hundred_order' AND index_name = 'ix_hundred_order_req'),
    'SELECT 1', 'ALTER TABLE `joker_hundred_order` ADD INDEX `ix_hundred_order_req` (`request_id`)');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'joker_chip_purchase' AND index_name = 'ix_chip_purchase_uid_activity'),
    'SELECT 1', 'ALTER TABLE `joker_chip_purchase` ADD INDEX `ix_chip_purchase_uid_activity` (`uid`, `activity`)');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'joker_chip_purchase' AND index_name = 'ix_chip_purchase_req'),
    'SELECT 1', 'ALTER TABLE `joker_chip_purchase` ADD INDEX `ix_chip_purchase_req` (`request_id`)');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 't_gift_room_card' AND index_name = 'idx_gift_card_user'),
    'SELECT 1', 'ALTER TABLE `t_gift_room_card` ADD INDEX `idx_gift_card_user` (`user_id`, `id`)');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 't_gift_room_card' AND index_name = 'idx_gift_card_to_user'),
    'SELECT 1', 'ALTER TABLE `t_gift_room_card` ADD INDEX `idx_gift_card_to_user` (`to_user_id`, `id`)');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 't_yaoqing_bangding' AND index_name = 'idx_yaoqing_promoter'),
    'SELECT 1', 'ALTER TABLE `t_yaoqing_bangding` ADD INDEX `idx_yaoqing_promoter` (`promoter_id`, `id`)');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'joker_douniu_club_bill' AND index_name = 'ix_club_bill_club_time'),
    'SELECT 1', 'ALTER TABLE `joker_douniu_club_bill` ADD INDEX `ix_club_bill_club_time` (`club_id`, `created_at`)');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'joker_support_session' AND index_name = 'ix_support_session_open_unread'),
    'SELECT 1', 'ALTER TABLE `joker_support_session` ADD INDEX `ix_support_session_open_unread` (`status`, `unread_for_staff`, `last_message_at`, `id`)');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 't_user' AND index_name = 'idx_t_user_create_date'),
    'SELECT 1', 'ALTER TABLE `t_user` ADD INDEX `idx_t_user_create_date` (`create_date`)');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;
