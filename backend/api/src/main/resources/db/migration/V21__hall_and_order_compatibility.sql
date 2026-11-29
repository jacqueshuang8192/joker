-- 部分旧备份已包含代理等级。未设置等级的账号沿用原大厅的省份默认目录。
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='t_sec_user' AND column_name='agent_level'), 'SELECT 1', 'ALTER TABLE t_sec_user ADD agent_level INT NULL');
PREPARE migration FROM @ddl;
EXECUTE migration;
DEALLOCATE PREPARE migration;

-- 保存下单时的渠道和到账数量，运营修改商品后仍按原订单履约。
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='ims_tporders' AND column_name='joker_channel'), 'SELECT 1', 'ALTER TABLE ims_tporders ADD joker_channel VARCHAR(20) NULL');
PREPARE migration FROM @ddl;
EXECUTE migration;
DEALLOCATE PREPARE migration;

-- 保存下单时的渠道和到账数量，运营修改商品后仍按原订单履约。
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='ims_tporders' AND column_name='joker_units'), 'SELECT 1', 'ALTER TABLE ims_tporders ADD joker_units INT NULL');
PREPARE migration FROM @ddl;
EXECUTE migration;
DEALLOCATE PREPARE migration;
