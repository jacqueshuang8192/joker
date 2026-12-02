-- 旧客户端继续读取纯文本 content，更新后的大厅还可以读取段落与加粗信息。
ALTER TABLE t_announcement ADD rich_content MEDIUMTEXT NULL;
