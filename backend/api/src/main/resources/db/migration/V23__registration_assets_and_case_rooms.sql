-- 各渠道的新账号读取同一行初始资产，历史账号保持原余额。
CREATE TABLE joker_registration_assets (
    id TINYINT NOT NULL PRIMARY KEY,
    room_cards INT NOT NULL, coins INT NOT NULL, account_points INT NOT NULL,
    claimable_income INT NOT NULL, total_income INT NOT NULL, referral_cards INT NOT NULL
) ENGINE=InnoDB;
INSERT INTO joker_registration_assets VALUES (1,9999,9999,9999,9999,9999,9999);

-- 旧工单的房号对应好友桌。牛牛可通过邀请码或活动号定位，百人场按桌号查询。
ALTER TABLE joker_ops_case
    MODIFY room_code VARCHAR(32) NULL,
    ADD room_kind VARCHAR(16) NOT NULL DEFAULT 'friend';
