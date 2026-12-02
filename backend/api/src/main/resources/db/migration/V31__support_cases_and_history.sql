-- 历史反馈可能没有 UID，且正文可超过手工工单的 500 字。转单时完整保存原文。
ALTER TABLE joker_ops_case
    MODIFY uid BIGINT NULL,
    MODIFY opened_by VARCHAR(40) NOT NULL,
    MODIFY resolved_by VARCHAR(40),
    MODIFY description TEXT NOT NULL,
    ADD assignee VARCHAR(40),
    ADD source_kind VARCHAR(16),
    ADD source_id BIGINT,
    ADD UNIQUE KEY uq_case_source (source_kind, source_id),
    ADD KEY ix_case_assignee_state (assignee, state, id);

CREATE TABLE joker_ops_case_event (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    case_id BIGINT NOT NULL,
    action VARCHAR(20) NOT NULL,
    operator_name VARCHAR(40) NOT NULL,
    detail VARCHAR(500) NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    KEY ix_case_event (case_id, id),
    FOREIGN KEY (case_id) REFERENCES joker_ops_case(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 给原有工单补齐可以从历史记录确定的两个节点。
INSERT INTO joker_ops_case_event(case_id,action,operator_name,detail,created_at)
SELECT id,'登记',opened_by,category,created_at FROM joker_ops_case;
INSERT INTO joker_ops_case_event(case_id,action,operator_name,detail,created_at)
SELECT id,'结单',resolved_by,COALESCE(resolution,''),resolved_at FROM joker_ops_case
WHERE state='resolved' AND resolved_by IS NOT NULL AND resolved_at IS NOT NULL;

-- 旧牌谱没有逐次封存时间，保留 NULL，旧桌仍可按最后活动时间查询。
ALTER TABLE joker_friend_replay ADD archived_at DATETIME(3) NULL,
    ADD KEY ix_friend_archive_time (code, archived_at);
