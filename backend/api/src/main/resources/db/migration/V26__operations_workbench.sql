-- 新后台保留岗位、账号、文章和房卡派发的独立记录。内置岗位仍由部署环境配置。
CREATE TABLE joker_ops_role (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, title VARCHAR(64) NOT NULL UNIQUE, permissions VARCHAR(1000) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE joker_ops_account (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, login VARCHAR(40) CHARACTER SET ascii COLLATE ascii_bin UNIQUE NOT NULL,
 password_hash VARCHAR(160) NOT NULL, role_id BIGINT NOT NULL, enabled BOOLEAN NOT NULL DEFAULT TRUE,
 revision BIGINT NOT NULL DEFAULT 1, FOREIGN KEY(role_id) REFERENCES joker_ops_role(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE joker_ops_article (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, title VARCHAR(160) NOT NULL, content TEXT NOT NULL,
 published BOOLEAN NOT NULL DEFAULT FALSE, updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE joker_ops_card_issue (
 request_id VARCHAR(64) CHARACTER SET ascii PRIMARY KEY, operator_name VARCHAR(64) NOT NULL,
 kind VARCHAR(10) NOT NULL, agent_id BIGINT NOT NULL DEFAULT 0, uid BIGINT NOT NULL, cards INT NOT NULL, reason VARCHAR(200) NOT NULL,
 balance_after INT NULL, created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, KEY(uid, created_at), KEY(agent_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
-- 保存运营更正与删除标记。支付回调使用原始订单及发货凭据，已到账房卡和佣金保留原账。
CREATE TABLE joker_ops_order_edit (
 order_id INT PRIMARY KEY, note VARCHAR(200) NOT NULL, hidden BOOLEAN NOT NULL DEFAULT FALSE,
 display_price DECIMAL(20,4) NULL, changed_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 唯一键只约束运营创建的订单。旧支付订单保留 NULL，可继续使用原有订单号格式。
ALTER TABLE ims_tporders
    ADD COLUMN joker_ops_request_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
    ADD UNIQUE KEY uk_joker_ops_order_request (joker_ops_request_id);
