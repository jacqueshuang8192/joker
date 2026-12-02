-- 每条渠道链接只记录文章、渠道、累计访问及最近访问时间。
CREATE TABLE joker_ops_article_channel (
    token CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL PRIMARY KEY,
    article_id BIGINT NOT NULL,
    channel VARCHAR(64) NOT NULL,
    visits BIGINT NOT NULL DEFAULT 0,
    last_visited_at TIMESTAMP NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uq_article_channel(article_id, channel),
    FOREIGN KEY (article_id) REFERENCES joker_ops_article(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 老桌的最后操作时间会不断变化，不能用来回填开房时间。
ALTER TABLE joker_friend_table ADD created_ms BIGINT NULL, ADD KEY ix_friend_created(created_ms, level);
ALTER TABLE joker_friend_replay ADD KEY ix_replay_business_day(archived_at, outcome);
ALTER TABLE joker_hundred_round ADD KEY ix_hundred_business_day(closed_at, tid);
ALTER TABLE t_activity ADD KEY ix_activity_business_day(level, create_date);
