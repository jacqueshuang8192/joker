-- 房主收益来自玩家主动指定的筹码购买手续费。默认关闭，不为旧订单追溯发放。
CREATE TABLE joker_room_owner_rebate_policy (
    id TINYINT NOT NULL PRIMARY KEY, rate_percent TINYINT UNSIGNED NOT NULL
) ENGINE=InnoDB;
INSERT INTO joker_room_owner_rebate_policy(id,rate_percent) VALUES(1,0);

-- 归属与原买入活动、带入筹码相互独立。普通兑换和迁移前的订单均使用零值。
ALTER TABLE joker_chip_purchase
    ADD rebate_activity INT NOT NULL DEFAULT 0,
    ADD rebate_owner INT NOT NULL DEFAULT 0,
    ADD expected_rebate_gold INT NOT NULL DEFAULT 0,
    ADD fee_gold INT NOT NULL DEFAULT 0,
    ADD rebate_rate TINYINT UNSIGNED NOT NULL DEFAULT 0,
    ADD rebate_gold INT NOT NULL DEFAULT 0,
    ADD rebate_time DATETIME NULL,
    ADD INDEX ix_purchase_owner_income(rebate_owner,rebate_time);


-- 玩家选择返利活动时列出近七日已结算的真实同桌。
CREATE INDEX ix_rebate_recent_round ON t_free_game_round(level,end_time,activity_id);
