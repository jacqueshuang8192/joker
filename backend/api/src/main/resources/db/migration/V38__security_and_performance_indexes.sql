-- 补齐核心业务热表索引（避免短信登录 FOR UPDATE 全表锁与俱乐部/房间全表扫描），
-- 并将残余 MyISAM 历史表转为 InnoDB 以配合 mysqldump --single-transaction 一致性热备。

ALTER TABLE `ims_tpnode` ENGINE=InnoDB;
ALTER TABLE `ims_tprole` ENGINE=InnoDB;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='t_user' AND index_name='idx_t_user_account_phone'), 'SELECT 1', 'ALTER TABLE `t_user` ADD INDEX `idx_t_user_account_phone` (`account`(64), `phone`(32))');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='t_user' AND index_name='idx_t_user_agent_id'), 'SELECT 1', 'ALTER TABLE `t_user` ADD INDEX `idx_t_user_agent_id` (`agent_id`)');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='t_player_group' AND index_name='idx_t_player_group_group_player'), 'SELECT 1', 'ALTER TABLE `t_player_group` ADD INDEX `idx_t_player_group_group_player` (`group_id`, `player_id`)');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='t_player_group' AND index_name='idx_t_player_group_player_id'), 'SELECT 1', 'ALTER TABLE `t_player_group` ADD INDEX `idx_t_player_group_player_id` (`player_id`)');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='t_player_group' AND index_name='idx_t_player_group_invite_code'), 'SELECT 1', 'ALTER TABLE `t_player_group` ADD INDEX `idx_t_player_group_invite_code` (`invite_code`(32))');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='t_free_game_activity' AND index_name='idx_t_free_game_activity_id'), 'SELECT 1', 'ALTER TABLE `t_free_game_activity` ADD INDEX `idx_t_free_game_activity_id` (`activity_id`)');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='t_free_game_activity' AND index_name='idx_t_free_game_activity_invite'), 'SELECT 1', 'ALTER TABLE `t_free_game_activity` ADD INDEX `idx_t_free_game_activity_invite` (`invite_code`(32))');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='t_group_player' AND index_name='idx_t_group_player_ower_id'), 'SELECT 1', 'ALTER TABLE `t_group_player` ADD INDEX `idx_t_group_player_ower_id` (`ower_id`)');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;
