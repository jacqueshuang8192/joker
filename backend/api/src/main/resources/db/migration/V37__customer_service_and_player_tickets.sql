-- 玩家在线客服配置、实时会话、消息记录，以及玩家自助提交与双向跟进工单字段。
CREATE TABLE joker_support_config (
    id TINYINT PRIMARY KEY,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    online_chat_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    ticket_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    service_title VARCHAR(64) NOT NULL DEFAULT '客服中心',
    service_hours VARCHAR(120) NOT NULL DEFAULT '每日 09:00 - 24:00',
    welcome_message VARCHAR(500) NOT NULL DEFAULT '您好，欢迎联系强运在线客服！请直接发送您遇到的问题，或切换至「提交工单」发起正式处理。',
    offline_message VARCHAR(500) NOT NULL DEFAULT '当前在线客服暂忙，请直接留言或提交工单，客服上线后将第一时间回复您。',
    contact_hint VARCHAR(255) NOT NULL DEFAULT '',
    external_url VARCHAR(512) NOT NULL DEFAULT '',
    quick_questions TEXT NOT NULL,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT INTO joker_support_config (
    id, enabled, online_chat_enabled, ticket_enabled,
    service_title, service_hours, welcome_message, offline_message,
    contact_hint, external_url, quick_questions
) VALUES (
    1, TRUE, TRUE, TRUE,
    '客服中心',
    '每日 09:00 - 24:00',
    '您好，欢迎联系强运在线客服！请直接发送您遇到的问题，或切换至「提交工单」发起正式处理。',
    '当前在线客服暂忙，请直接留言或提交工单，客服上线后将第一时间回复您。',
    '',
    '',
    '积分商城兑换码怎么领奖？|兑换商品后请在「积分商城 → 兑换记录」复制兑换码，发送给在线客服或提交「兑换核销」工单即可核销发放。\n房卡、金币和百人筹码有什么区别？|房卡用于创建好友桌；钱包金币（原钻石）用于牛牛金币场及按 1200 金币 = 1000 筹码兑换百人场筹码。\n牌局结算有疑问怎么申诉？|请切换至「提交工单」，选择「结算争议」并填写对应 8 位房号或牛牛邀请码，客服将调取牌谱核查。\n忘记密码或更换设备怎么登录？|可在登录页使用一次性恢复码重置密码；若尚未配置用户名或丢失恢复码，请提交「账号申诉」工单。'
);

CREATE TABLE joker_support_session (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    uid BIGINT NOT NULL,
    status VARCHAR(12) NOT NULL DEFAULT 'open',
    assignee VARCHAR(40),
    last_message VARCHAR(500) NOT NULL DEFAULT '',
    last_sender VARCHAR(16) NOT NULL DEFAULT 'system',
    last_message_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    unread_for_staff INT NOT NULL DEFAULT 0,
    unread_for_player INT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uq_support_session_uid (uid),
    KEY ix_support_session_status_time (status, last_message_at, id),
    KEY ix_support_session_assignee (assignee, status, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE joker_support_message (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    session_id BIGINT NOT NULL,
    sender_type VARCHAR(16) NOT NULL,
    sender_name VARCHAR(64) NOT NULL,
    content VARCHAR(1000) NOT NULL,
    client_msg_id VARCHAR(64),
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    KEY ix_support_msg_session (session_id, id),
    UNIQUE KEY uq_support_msg_client (session_id, client_msg_id),
    FOREIGN KEY (session_id) REFERENCES joker_support_session(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 为既有工单扩展标题、联系方式、玩家未读回复数与幂等提交号；旧工单与历史升级脚本保持兼容。
ALTER TABLE joker_ops_case
    ADD title VARCHAR(100) NOT NULL DEFAULT '',
    ADD contact VARCHAR(64) NOT NULL DEFAULT '',
    ADD player_unread INT NOT NULL DEFAULT 0,
    ADD request_id VARCHAR(64) NULL,
    ADD UNIQUE KEY uq_case_player_req (uid, request_id),
    ADD KEY ix_case_uid_source (uid, source_kind, id);

-- 区分内部跟进记录与对玩家公开可见的回复/补充记录。
ALTER TABLE joker_ops_case_event
    ADD visible_to_player BOOLEAN NOT NULL DEFAULT FALSE;
