-- 按值班人员、营业日回查历史操作，保留已有审计内容及编号。
ALTER TABLE joker_ops_audit
    ADD INDEX idx_audit_operator_id (operator_name, id),
    ADD INDEX idx_audit_created_id (created_at, id);
