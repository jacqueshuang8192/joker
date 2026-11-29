-- 类型 3 的历史已付订单继续有效。按购买人读取下单时保存的商品类别和付款状态。
CREATE INDEX idx_joker_agent_paid ON ims_tporders (player_id,good_type,ordersstatus,orderid);

-- 仅记录新登记的账号。历史代理仍从 ims_tpuser 识别，升级时不会补发房卡或覆盖旧资料。
CREATE TABLE joker_agent_registration (
  uid BIGINT NOT NULL PRIMARY KEY,
  login_name VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  order_id BIGINT NOT NULL,
  registered_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  UNIQUE KEY uk_agent_login (login_name),
  UNIQUE KEY uk_agent_order (order_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 纯 Java 的一笔房卡或代理礼包订单对应一条分销流水。保留原有无订单编号的记录。
ALTER TABLE ims_tpcard ADD COLUMN joker_order_id INT NULL,
  ADD UNIQUE KEY uk_joker_card_order (joker_order_id);
