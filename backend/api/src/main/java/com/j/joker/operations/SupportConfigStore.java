package com.j.joker.operations;

import static com.j.joker.datasource.FlexStore.field;
import static com.j.joker.datasource.FlexStore.select;
import static org.springframework.http.HttpStatus.BAD_REQUEST;

import com.j.joker.datasource.FlexStore;
import com.mybatisflex.core.row.Row;
import java.net.URI;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/** 在线客服与玩家工单的全局配置存储（服务时间、欢迎语、备用联系、外链及常见问题快捷回复）。 */
@Service
public class SupportConfigStore {
    public static final String TABLE = "joker_support_config";
    public static final String DEFAULT_TITLE = "客服中心";
    public static final String DEFAULT_HOURS = "每日 09:00 - 24:00";
    public static final String DEFAULT_WELCOME = "您好，欢迎联系强运在线客服！请直接发送您遇到的问题，或切换至「提交工单」发起正式处理。";
    public static final String DEFAULT_OFFLINE = "当前在线客服暂忙，请直接留言或提交工单，客服上线后将第一时间回复您。";
    public static final String DEFAULT_FAQ = """
            积分商城兑换码怎么领奖？|兑换商品后请在「积分商城 → 兑换记录」复制兑换码，发送给在线客服或提交「兑换核销」工单即可核销发放。
            房卡、金币和百人筹码有什么区别？|房卡用于创建好友桌；钱包金币（原钻石）用于牛牛金币场及按 1200 金币 = 1000 筹码兑换百人场筹码。
            牌局结算有疑问怎么申诉？|请切换至「提交工单」，选择「结算争议」并填写对应 8 位房号或牛牛邀请码，客服将调取牌谱核查。
            忘记密码或更换设备怎么登录？|可在登录页使用一次性恢复码重置密码；若尚未配置用户名或丢失恢复码，请提交「账号申诉」工单。""";

    private final FlexStore db;

    public SupportConfigStore(FlexStore db) {
        this.db = db;
    }

    /** 单条常见问题快捷问答项（问题 | 回答）。 */
    public record FaqItem(String question, String answer) {}

    /** 当前生效的客服中心配置快照。 */
    public record Snapshot(
            boolean enabled,
            boolean onlineChatEnabled,
            boolean ticketEnabled,
            String serviceTitle,
            String serviceHours,
            String welcomeMessage,
            String offlineMessage,
            String contactHint,
            String externalUrl,
            String quickQuestionsRaw,
            List<FaqItem> quickQuestions) {}

    /** 运营后台保存客服配置时的入参结构。 */
    public record UpdateRequest(
            Boolean enabled,
            Boolean onlineChatEnabled,
            Boolean ticketEnabled,
            String serviceTitle,
            String serviceHours,
            String welcomeMessage,
            String offlineMessage,
            String contactHint,
            String externalUrl,
            String quickQuestionsRaw) {}

    /** 读取数据库中的全局客服配置（若未初始化则回退至默认文案与常见问答）。 */
    public Snapshot current() {
        var rows = db.rows(select(TABLE,
                "enabled", "online_chat_enabled", "ticket_enabled",
                "service_title", "service_hours", "welcome_message", "offline_message",
                "contact_hint", "external_url", "quick_questions")
                .where(field("id").eq(1)));
        if (rows.isEmpty()) {
            return new Snapshot(true, true, true, DEFAULT_TITLE, DEFAULT_HOURS,
                    DEFAULT_WELCOME, DEFAULT_OFFLINE, "", "", DEFAULT_FAQ, parseFaq(DEFAULT_FAQ));
        }
        var row = rows.getFirst();
        String faqRaw = safe(row.getString("quick_questions"));
        return new Snapshot(
                asBool(row.get("enabled"), true),
                asBool(row.get("online_chat_enabled"), true),
                asBool(row.get("ticket_enabled"), true),
                nonBlank(row.getString("service_title"), DEFAULT_TITLE),
                nonBlank(row.getString("service_hours"), DEFAULT_HOURS),
                nonBlank(row.getString("welcome_message"), DEFAULT_WELCOME),
                nonBlank(row.getString("offline_message"), DEFAULT_OFFLINE),
                safe(row.getString("contact_hint")),
                safe(row.getString("external_url")),
                faqRaw,
                parseFaq(faqRaw));
    }

    /** 构建面向玩家客户端的公开配置视图（自动联动总开关与分项开关）。 */
    public Map<String, Object> publicView() {
        Snapshot s = current();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("enabled", s.enabled());
        out.put("onlineChatEnabled", s.enabled() && s.onlineChatEnabled());
        out.put("ticketEnabled", s.enabled() && s.ticketEnabled());
        out.put("serviceTitle", s.serviceTitle());
        out.put("serviceHours", s.serviceHours());
        out.put("welcomeMessage", s.welcomeMessage());
        out.put("offlineMessage", s.offlineMessage());
        out.put("contactHint", s.contactHint());
        out.put("externalUrl", s.externalUrl());
        List<Map<String, String>> faq = new ArrayList<>();
        for (FaqItem item : s.quickQuestions()) {
            faq.add(Map.of("question", item.question(), "answer", item.answer()));
        }
        out.put("quickQuestions", faq);
        return out;
    }

    /** 构建面向运营后台配置页的完整管理视图（保留原始多行 FAQ 文本便于编辑）。 */
    public Map<String, Object> adminView() {
        Snapshot s = current();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("enabled", s.enabled());
        out.put("onlineChatEnabled", s.onlineChatEnabled());
        out.put("ticketEnabled", s.ticketEnabled());
        out.put("serviceTitle", s.serviceTitle());
        out.put("serviceHours", s.serviceHours());
        out.put("welcomeMessage", s.welcomeMessage());
        out.put("offlineMessage", s.offlineMessage());
        out.put("contactHint", s.contactHint());
        out.put("externalUrl", s.externalUrl());
        out.put("quickQuestionsRaw", s.quickQuestionsRaw());
        return out;
    }

    /** 校验并持久化运营后台提交的客服配置，返回保存后的最新快照。 */
    @org.springframework.transaction.annotation.Transactional
    public Snapshot save(UpdateRequest input) {
        if (input == null) throw new ResponseStatusException(BAD_REQUEST, "缺少客服配置参数");
        boolean enabled = input.enabled() == null || input.enabled();
        boolean onlineChat = input.onlineChatEnabled() == null || input.onlineChatEnabled();
        boolean ticket = input.ticketEnabled() == null || input.ticketEnabled();
        String title = cleanText(input.serviceTitle(), 1, 64, "客服标题", false);
        String hours = cleanText(input.serviceHours(), 1, 120, "服务时间", false);
        String welcome = cleanText(input.welcomeMessage(), 1, 500, "欢迎语", true);
        String offline = cleanText(input.offlineMessage(), 1, 500, "暂忙提示语", true);
        String contact = cleanText(input.contactHint(), 0, 255, "备用联系方式", true);
        String url = cleanUrl(input.externalUrl());
        String faqRaw = cleanFaq(input.quickQuestionsRaw());

        Row row = Row.of("enabled", enabled)
                .set("online_chat_enabled", onlineChat)
                .set("ticket_enabled", ticket)
                .set("service_title", title)
                .set("service_hours", hours)
                .set("welcome_message", welcome)
                .set("offline_message", offline)
                .set("contact_hint", contact)
                .set("external_url", url)
                .set("quick_questions", faqRaw);

        var existing = db.rows(select(TABLE, "id").where(field("id").eq(1)).forUpdate());
        if (existing.isEmpty()) {
            db.insert(TABLE, row.set("id", 1));
        } else {
            db.update(TABLE, row, field("id").eq(1));
        }
        return current();
    }

    /** 解析“问题|回答”多行文本为结构化常见问答列表，最多保留 12 条。 */
    public static List<FaqItem> parseFaq(String raw) {
        if (raw == null || raw.isBlank()) return List.of();
        List<FaqItem> result = new ArrayList<>();
        for (String line : raw.replace("\r\n", "\n").replace('\r', '\n').split("\n")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) continue;
            int sep = trimmed.indexOf('|');
            if (sep <= 0 || sep >= trimmed.length() - 1) continue;
            String q = trimmed.substring(0, sep).trim();
            String a = trimmed.substring(sep + 1).trim();
            if (!q.isEmpty() && !a.isEmpty()) {
                result.add(new FaqItem(q, a));
                if (result.size() >= 12) break;
            }
        }
        return List.copyOf(result);
    }

    private static String cleanFaq(String raw) {
        String normalized = raw == null ? "" : raw.replace("\r\n", "\n").replace('\r', '\n').trim();
        if (normalized.length() > 4000) {
            throw new ResponseStatusException(BAD_REQUEST, "常见问题配置不能超过 4000 字");
        }
        if (normalized.chars().anyMatch(c -> Character.isISOControl(c) && c != '\n')) {
            throw new ResponseStatusException(BAD_REQUEST, "常见问题包含无效控制字符");
        }
        List<String> lines = new ArrayList<>();
        for (String line : normalized.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) continue;
            int sep = trimmed.indexOf('|');
            if (sep <= 0 || sep >= trimmed.length() - 1) {
                throw new ResponseStatusException(BAD_REQUEST, "每行常见问题须按「问题|回答」格式填写");
            }
            String q = trimmed.substring(0, sep).trim();
            String a = trimmed.substring(sep + 1).trim();
            if (q.isEmpty() || a.isEmpty() || q.length() > 80 || a.length() > 300) {
                throw new ResponseStatusException(BAD_REQUEST, "常见问题标题须在 80 字内，回答须在 300 字内");
            }
            lines.add(q + "|" + a);
            if (lines.size() > 12) {
                throw new ResponseStatusException(BAD_REQUEST, "最多可配置 12 条常见问题");
            }
        }
        return String.join("\n", lines);
    }

    private static String cleanText(String raw, int min, int max, String label, boolean allowNewline) {
        String value = raw == null ? "" : raw.replace("\r\n", "\n").replace('\r', '\n').trim();
        if (value.length() < min || value.length() > max) {
            throw new ResponseStatusException(BAD_REQUEST, label + "长度须为 " + min + " 至 " + max + " 字");
        }
        if (value.chars().anyMatch(c -> Character.isISOControl(c) && (!allowNewline || c != '\n'))) {
            throw new ResponseStatusException(BAD_REQUEST, label + "包含无效字符");
        }
        return value;
    }

    private static String cleanUrl(String raw) {
        String value = raw == null ? "" : raw.trim();
        if (value.isEmpty()) return "";
        if (value.length() > 512) throw new ResponseStatusException(BAD_REQUEST, "外部客服链接不能超过 512 字符");
        try {
            URI uri = URI.create(value);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null) {
                throw new IllegalArgumentException();
            }
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(BAD_REQUEST, "外部客服链接必须为有效的 HTTPS 地址");
        }
        return value;
    }

    static boolean asBool(Object value, boolean fallback) {
        if (value == null) return fallback;
        if (value instanceof Boolean b) return b;
        if (value instanceof Number n) return n.intValue() != 0;
        return Boolean.parseBoolean(String.valueOf(value));
    }

    private static String safe(String v) {
        return v == null ? "" : v.trim();
    }

    private static String nonBlank(String v, String fallback) {
        return v == null || v.isBlank() ? fallback : v.trim();
    }
}
