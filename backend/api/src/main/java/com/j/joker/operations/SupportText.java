package com.j.joker.operations;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Set;

/** 客服对话与工单模块共用的文本规整、时间格式化与基础校验工具。 */
final class SupportText {
    /** 客服消息与工单时间的统一展示格式。 */
    static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    /** 玩家在客户端自助提交工单时可选的问题分类白名单。 */
    static final Set<String> PLAYER_CATEGORIES = Set.of(
            "账号申诉", "结算争议", "充值问题", "兑换核销", "玩法建议", "其他问题");

    private SupportText() {}

    /** 将数据库时间字段统一格式化为 yyyy-MM-dd HH:mm:ss 字符串。 */
    static String formatTime(Object value) {
        if (value == null) return "";
        if (value instanceof LocalDateTime local) return DATE.format(local);
        if (value instanceof Timestamp ts) return DATE.format(ts.toLocalDateTime());
        return value.toString();
    }

    /** 安全按字符上限截断文本，避免在 UTF-16 代理对中间切断导致 Emoji 写入数据库报错。 */
    static String truncate(String text, int max) {
        if (text == null || max <= 0) return "";
        if (text.length() <= max) return text;
        int end = max;
        if (end > 0 && Character.isHighSurrogate(text.charAt(end - 1))) {
            end--;
        }
        return text.substring(0, end);
    }

    /** 折叠换行并截断为定长摘要，供会话预览、工单默认标题与审计日志复用。 */
    static String snippet(String text, int max) {
        if (text == null) return "";
        String clean = text.replace('\n', ' ').trim();
        if (clean.length() <= max) return clean;
        return truncate(clean, Math.max(1, max - 1)) + "…";
    }

    /** 转义 SQL LIKE 通配符，防止用户输入 % 或 _ 触发全表误匹配。 */
    static String escapeLike(String raw) {
        if (raw == null) return "";
        return raw.strip().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    /** 规整用户或客服输入文本：统一换行符、裁剪首尾空白、校验字数范围并拦截非法控制字符。 */
    static String cleanMessage(String raw, int min, int max) {
        if (raw == null) return null;
        String value = raw.replace("\r\n", "\n").replace('\r', '\n').trim();
        if (value.length() < min || value.length() > max) return null;
        if (value.chars().anyMatch(c -> Character.isISOControl(c) && c != '\n')) return null;
        return value;
    }

    /** 规整选填字符串：null 或纯空白统一返回 null。 */
    static String normalizeOptional(String raw) {
        if (raw == null) return null;
        String trimmed = raw.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /** 校验客户端幂等请求号（clientMsgId / requestId）格式。 */
    static boolean validClientToken(String token) {
        return token != null && token.matches("[A-Za-z0-9_-]{8,64}");
    }

    /** 安全读取非负整数字段（如未读消息数）。 */
    static int nonNegativeInt(Object value) {
        return value instanceof Number n ? Math.max(0, n.intValue()) : 0;
    }
}
