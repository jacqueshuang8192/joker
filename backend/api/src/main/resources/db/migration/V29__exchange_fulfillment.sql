-- 原记录的 0 / 1 / 2 分别为待发放、已发放和已确认。历史状态和兑换码保持原值。
ALTER TABLE t_exchange_history
  ADD COLUMN fulfilled_by VARCHAR(64) NULL,
  ADD COLUMN fulfilled_at DATETIME NULL,
  ADD INDEX idx_exchange_status_id (status, id),
  ADD INDEX idx_exchange_user_id (user_id, id),
  ADD INDEX idx_exchange_code (exchange_code(64));
