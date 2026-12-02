-- 渠道账单按内容保留快照，重复导入沿用原核查结果；账单更正可作为独立批次追溯。
CREATE TABLE joker_recon_batch (
    id CHAR(64) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
    business_day DATE NOT NULL, channel VARCHAR(20) NOT NULL,
    created_by VARCHAR(80) NOT NULL, created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    imported BOOLEAN NOT NULL DEFAULT FALSE, bill_count INT NOT NULL DEFAULT 0,
    issue_count INT NOT NULL DEFAULT 0,
    KEY ix_recon_day (business_day, channel)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE joker_recon_item (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    batch_id CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    order_no VARCHAR(255), bill_amount DECIMAL(20,2), local_id INT, local_amount DECIMAL(20,4),
    local_paid_at BIGINT, local_channel VARCHAR(20), result VARCHAR(32) NOT NULL,
    resolution VARCHAR(300), resolved_by VARCHAR(80), resolved_at TIMESTAMP NULL,
    KEY ix_recon_batch (batch_id, id), KEY ix_recon_order (batch_id, order_no(80)),
    CONSTRAINT fk_recon_item_batch FOREIGN KEY (batch_id) REFERENCES joker_recon_batch(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 旧日报保留原有统计口径。新版由已付款订单及实际分佣凭据生成，按营业日幂等重建。
CREATE TABLE joker_agent_report_cursor (
    id INT PRIMARY KEY, next_day DATE NOT NULL
) ENGINE=InnoDB;
INSERT INTO joker_agent_report_cursor VALUES (1, DATE(UTC_TIMESTAMP() + INTERVAL 8 HOUR) - INTERVAL 1 DAY);

CREATE TABLE joker_agent_report_day (
    business_day DATE PRIMARY KEY, generated_at TIMESTAMP NULL, generated_by VARCHAR(80) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE joker_agent_report_detail (
    business_day DATE NOT NULL, agent_id BIGINT NOT NULL, source_kind VARCHAR(16) NOT NULL, source_id BIGINT NOT NULL,
    order_no VARCHAR(255), player_id BIGINT, direct_orders INT NOT NULL,
    paid_amount DECIMAL(20,4) NOT NULL, commission_cents BIGINT NOT NULL,
    PRIMARY KEY (business_day,agent_id,source_kind,source_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE joker_agent_report_total (
    business_day DATE NOT NULL, agent_id BIGINT NOT NULL, payer_count BIGINT NOT NULL, order_count BIGINT NOT NULL,
    paid_amount DECIMAL(24,4) NOT NULL, commission_cents BIGINT NOT NULL,
    PRIMARY KEY (business_day,agent_id), KEY ix_agent_report (agent_id,business_day)
) ENGINE=InnoDB;
