-- 按联盟玩法模板为合伙人保存固定分成，以百分之一积分为单位。无行表示沿用已有百分比。
CREATE TABLE joker_club_distribution (
    club_id INT NOT NULL, config_id INT NOT NULL, uid INT NOT NULL,
    fixed_share INT NOT NULL, extra_share INT NOT NULL,
    PRIMARY KEY(club_id,config_id,uid)
) ENGINE=InnoDB;

-- 清除积分的回执与实际余额在同一事务内保存，重传不会再次扣除。
CREATE TABLE joker_club_vault_receipt (
    club_id INT NOT NULL, operator_uid INT NOT NULL, request_id VARCHAR(64) CHARACTER SET ascii NOT NULL,
    target_uid INT NOT NULL, amount INT NOT NULL, created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY(club_id,operator_uid,request_id)
) ENGINE=InnoDB;

-- 群战绩按联盟及时间读取；旧表还需为同桌同玩家选出最新一条历史记录。
CREATE INDEX joker_club_round_time ON t_free_game_round(group_id,end_time);
CREATE INDEX joker_club_score_member ON t_group_zhanji(group_id,activity_id,player_id,id);
CREATE INDEX joker_club_income_time ON t_group_xiaohao_history(group_id,profit_time);
