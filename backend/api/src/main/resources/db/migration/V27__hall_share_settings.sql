-- 大厅分享单例。管理员修改后，客户端下次打开分享面板时读取。
CREATE TABLE joker_hall_share (
    id TINYINT UNSIGNED NOT NULL PRIMARY KEY,
    title VARCHAR(64) NOT NULL,
    description VARCHAR(256) NOT NULL,
    url VARCHAR(1024) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT INTO joker_hall_share (id, title, description, url)
VALUES (1, '强运 · 好友邀约', '来强运和我一起开一局。', 'https://joker.sk29.pw');
