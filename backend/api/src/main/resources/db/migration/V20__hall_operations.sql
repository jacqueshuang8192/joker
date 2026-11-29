-- 运营工单保留原始描述、处理结论以及处理人，可按玩家或房号追查。
CREATE TABLE joker_ops_case (
  id BIGINT AUTO_INCREMENT PRIMARY KEY, uid BIGINT NOT NULL, room_code BIGINT,
  category VARCHAR(20) NOT NULL, description VARCHAR(500) NOT NULL,
  state VARCHAR(12) NOT NULL DEFAULT 'open', resolution VARCHAR(500),
  opened_by VARCHAR(32) NOT NULL, resolved_by VARCHAR(32),
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP, resolved_at DATETIME NULL,
  INDEX(state,id), INDEX(uid,id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 每项领取、转账或兑换都按同一玩家的请求编号记录回执。
CREATE TABLE joker_hall_receipt (
  uid BIGINT NOT NULL, action VARCHAR(32) NOT NULL, request_id VARCHAR(80) NOT NULL,
  arguments VARCHAR(200) NOT NULL, result TEXT NOT NULL, created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY(uid,action,request_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS repository_access_record (
  id BIGINT AUTO_INCREMENT PRIMARY KEY, player_id BIGINT NOT NULL, type INT NOT NULL,
  gold_count BIGINT NOT NULL, create_time DATETIME NOT NULL, INDEX(player_id,create_time)
) ENGINE=InnoDB;
CREATE TABLE joker_award_pool (
  id BIGINT AUTO_INCREMENT PRIMARY KEY, game_id BIGINT NOT NULL, title VARCHAR(100) NOT NULL,
  starts_at DATETIME NOT NULL, ends_at DATETIME NOT NULL, enabled BOOLEAN NOT NULL DEFAULT FALSE,
  INDEX(game_id,enabled,starts_at,ends_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE joker_award_pool_entry (
  pool_id BIGINT NOT NULL, uid BIGINT NOT NULL, applied_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY(pool_id,uid)
) ENGINE=InnoDB;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='bullfight_gameinfo0' AND column_name='money_repository'), 'SELECT 1', 'ALTER TABLE bullfight_gameinfo0 ADD money_repository BIGINT DEFAULT 0');
PREPARE migration FROM @ddl;
EXECUTE migration;
DEALLOCATE PREPARE migration;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='bullfight_gameinfo1' AND column_name='money_repository'), 'SELECT 1', 'ALTER TABLE bullfight_gameinfo1 ADD money_repository BIGINT DEFAULT 0');
PREPARE migration FROM @ddl;
EXECUTE migration;
DEALLOCATE PREPARE migration;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='bullfight_gameinfo2' AND column_name='money_repository'), 'SELECT 1', 'ALTER TABLE bullfight_gameinfo2 ADD money_repository BIGINT DEFAULT 0');
PREPARE migration FROM @ddl;
EXECUTE migration;
DEALLOCATE PREPARE migration;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='bullfight_gameinfo3' AND column_name='money_repository'), 'SELECT 1', 'ALTER TABLE bullfight_gameinfo3 ADD money_repository BIGINT DEFAULT 0');
PREPARE migration FROM @ddl;
EXECUTE migration;
DEALLOCATE PREPARE migration;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='bullfight_gameinfo4' AND column_name='money_repository'), 'SELECT 1', 'ALTER TABLE bullfight_gameinfo4 ADD money_repository BIGINT DEFAULT 0');
PREPARE migration FROM @ddl;
EXECUTE migration;
DEALLOCATE PREPARE migration;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='bullfight_gameinfo5' AND column_name='money_repository'), 'SELECT 1', 'ALTER TABLE bullfight_gameinfo5 ADD money_repository BIGINT DEFAULT 0');
PREPARE migration FROM @ddl;
EXECUTE migration;
DEALLOCATE PREPARE migration;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='bullfight_gameinfo6' AND column_name='money_repository'), 'SELECT 1', 'ALTER TABLE bullfight_gameinfo6 ADD money_repository BIGINT DEFAULT 0');
PREPARE migration FROM @ddl;
EXECUTE migration;
DEALLOCATE PREPARE migration;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='bullfight_gameinfo7' AND column_name='money_repository'), 'SELECT 1', 'ALTER TABLE bullfight_gameinfo7 ADD money_repository BIGINT DEFAULT 0');
PREPARE migration FROM @ddl;
EXECUTE migration;
DEALLOCATE PREPARE migration;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='bullfight_gameinfo8' AND column_name='money_repository'), 'SELECT 1', 'ALTER TABLE bullfight_gameinfo8 ADD money_repository BIGINT DEFAULT 0');
PREPARE migration FROM @ddl;
EXECUTE migration;
DEALLOCATE PREPARE migration;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='bullfight_gameinfo9' AND column_name='money_repository'), 'SELECT 1', 'ALTER TABLE bullfight_gameinfo9 ADD money_repository BIGINT DEFAULT 0');
PREPARE migration FROM @ddl;
EXECUTE migration;
DEALLOCATE PREPARE migration;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='t_user' AND column_name='recharge_gold'), 'SELECT 1', 'ALTER TABLE t_user ADD recharge_gold BIGINT DEFAULT 0');
PREPARE migration FROM @ddl;
EXECUTE migration;
DEALLOCATE PREPARE migration;

ALTER TABLE t_user ADD joker_card_sql BOOLEAN NOT NULL DEFAULT FALSE;
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='ims_tpuser' AND column_name='typeid'), 'SELECT 1', 'ALTER TABLE ims_tpuser ADD typeid INT DEFAULT 0');
PREPARE migration FROM @ddl; EXECUTE migration; DEALLOCATE PREPARE migration;
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='ims_tpuser' AND column_name='parentid'), 'SELECT 1', 'ALTER TABLE ims_tpuser ADD parentid BIGINT DEFAULT 0');
PREPARE migration FROM @ddl; EXECUTE migration; DEALLOCATE PREPARE migration;
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='ims_tpuser' AND column_name='cardcount'), 'SELECT 1', 'ALTER TABLE ims_tpuser ADD cardcount INT DEFAULT 0');
PREPARE migration FROM @ddl; EXECUTE migration; DEALLOCATE PREPARE migration;
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='ims_tpuser' AND column_name='type'), 'SELECT 1', 'ALTER TABLE ims_tpuser ADD type INT DEFAULT 0');
PREPARE migration FROM @ddl; EXECUTE migration; DEALLOCATE PREPARE migration;
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='ims_tpuser' AND column_name='nickname'), 'SELECT 1', 'ALTER TABLE ims_tpuser ADD nickname VARCHAR(255)');
PREPARE migration FROM @ddl; EXECUTE migration; DEALLOCATE PREPARE migration;
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='ims_tpuser' AND column_name='headimgurl'), 'SELECT 1', 'ALTER TABLE ims_tpuser ADD headimgurl TEXT');
PREPARE migration FROM @ddl; EXECUTE migration; DEALLOCATE PREPARE migration;
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='ims_tpuser' AND column_name='leftrebate'), 'SELECT 1', 'ALTER TABLE ims_tpuser ADD leftrebate DECIMAL(18,2) DEFAULT 0');
PREPARE migration FROM @ddl; EXECUTE migration; DEALLOCATE PREPARE migration;
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='ims_tpuser' AND column_name='withdrawrebate'), 'SELECT 1', 'ALTER TABLE ims_tpuser ADD withdrawrebate DECIMAL(18,2) DEFAULT 0');
PREPARE migration FROM @ddl; EXECUTE migration; DEALLOCATE PREPARE migration;
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='ims_tpuser' AND column_name='is_share'), 'SELECT 1', 'ALTER TABLE ims_tpuser ADD is_share INT DEFAULT 0');
PREPARE migration FROM @ddl; EXECUTE migration; DEALLOCATE PREPARE migration;
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='ims_tpuser' AND column_name='usegold_share'), 'SELECT 1', 'ALTER TABLE ims_tpuser ADD usegold_share BIGINT DEFAULT 0');
PREPARE migration FROM @ddl; EXECUTE migration; DEALLOCATE PREPARE migration;
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='ims_tpuser' AND column_name='commission_goldA'), 'SELECT 1', 'ALTER TABLE ims_tpuser ADD commission_goldA INT DEFAULT 0');
PREPARE migration FROM @ddl; EXECUTE migration; DEALLOCATE PREPARE migration;
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='ims_tpuser' AND column_name='commission_cardA'), 'SELECT 1', 'ALTER TABLE ims_tpuser ADD commission_cardA INT DEFAULT 0');
PREPARE migration FROM @ddl; EXECUTE migration; DEALLOCATE PREPARE migration;
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='ims_tpuser' AND column_name='commission_goldB'), 'SELECT 1', 'ALTER TABLE ims_tpuser ADD commission_goldB INT DEFAULT 0');
PREPARE migration FROM @ddl; EXECUTE migration; DEALLOCATE PREPARE migration;
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='ims_tpuser' AND column_name='commission_cardB'), 'SELECT 1', 'ALTER TABLE ims_tpuser ADD commission_cardB INT DEFAULT 0');
PREPARE migration FROM @ddl; EXECUTE migration; DEALLOCATE PREPARE migration;
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='ims_tpuser' AND column_name='commission_goldC'), 'SELECT 1', 'ALTER TABLE ims_tpuser ADD commission_goldC INT DEFAULT 0');
PREPARE migration FROM @ddl; EXECUTE migration; DEALLOCATE PREPARE migration;
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='ims_tpuser' AND column_name='commission_cardC'), 'SELECT 1', 'ALTER TABLE ims_tpuser ADD commission_cardC INT DEFAULT 0');
PREPARE migration FROM @ddl; EXECUTE migration; DEALLOCATE PREPARE migration;
