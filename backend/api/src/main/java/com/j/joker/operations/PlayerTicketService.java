package com.j.joker.operations;

import static com.j.joker.datasource.FlexStore.field;
import static com.j.joker.datasource.FlexStore.select;

import com.j.joker.datasource.FlexStore;
import com.mybatisflex.core.query.QueryCondition;
import com.mybatisflex.core.row.Row;
import com.mybatisflex.core.row.RowKey;
import java.time.LocalDateTime;
import java.util.*;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 玩家自助工单与客服概览领域服务：
 * 承接客服中心配置/未读数聚合、玩家自助建单（幂等与上限控制）、工单列表、详情进度与补充说明。
 */
@Service
public class PlayerTicketService {
    /** 单个玩家同时允许存在的待处理工单上限，避免重复恶意刷单。 */
    private static final int MAX_OPEN_TICKETS_PER_PLAYER = 8;
    private static final int MAX_TICKET_REPLIES_PER_MINUTE = 10;

    private final FlexStore db;
    private final SupportConfigStore configStore;
    private final SupportChatService chatService;
    private final TransactionTemplate tx;
    private final Map<Long, ArrayDeque<Long>> replyRateWindow = new java.util.concurrent.ConcurrentHashMap<>();

    public PlayerTicketService(
            FlexStore db,
            SupportConfigStore configStore,
            SupportChatService chatService,
            @Qualifier("transactionManager") PlatformTransactionManager manager) {
        this.db = db;
        this.configStore = configStore;
        this.chatService = chatService;
        this.tx = new TransactionTemplate(manager);
        this.tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    /** 玩家提交工单入参。 */
    public record TicketCreateRequest(
            String category,
            String title,
            String description,
            String roomKind,
            String roomCode,
            String contact,
            String requestId) {}

    /** 玩家可见工单范围：玩家自助提交、客服对话转单、归属该玩家提交，或已产生玩家可见回复/结单结论的工单。 */
    static QueryCondition playerVisibleCases(long uid) {
        return field("uid").eq(uid).and(
                field("source_kind").in("player", "chat_msg")
                        .or(field("opened_by").eq("player:" + uid))
                        .or(new com.mybatisflex.core.query.RawQueryCondition(
                                "EXISTS (SELECT 1 FROM joker_ops_case_event e WHERE e.case_id = joker_ops_case.id AND e.visible_to_player = 1)")));
    }

    /** 汇总客服中心公开配置、常见问题与未读红点计数（供大厅顶栏红点与客服中心首屏复用）。 */
    public Map<String, Object> summary(long uid) {
        Map<String, Object> out = new LinkedHashMap<>(configStore.publicView());
        int chatUnread = 0;
        var sessions = db.rows(select("joker_support_session", "id", "status", "unread_for_player")
                .where(field("uid").eq(uid)));
        if (!sessions.isEmpty()) {
            chatUnread = SupportText.nonNegativeInt(sessions.getFirst().get("unread_for_player"));
            out.put("sessionStatus", Objects.toString(sessions.getFirst().getString("status"), "open"));
        } else {
            out.put("sessionStatus", "none");
        }
        int ticketUnread = 0;
        int openTickets = 0;
        var cases = db.rows(select("joker_ops_case", "state", "player_unread")
                .where(playerVisibleCases(uid))
                .and(field("state").eq("open").or(field("player_unread").gt(0))));
        for (Row row : cases) {
            if ("open".equals(row.getString("state"))) openTickets++;
            ticketUnread += SupportText.nonNegativeInt(row.get("player_unread"));
        }
        out.put("chatUnread", chatUnread);
        out.put("ticketUnread", ticketUnread);
        out.put("openTickets", openTickets);
        out.put("totalUnread", chatUnread + ticketUnread);
        out.put("categories", List.of("账号申诉", "结算争议", "充值问题", "兑换核销", "玩法建议", "其他问题"));
        return out;
    }

    /** 玩家自助提交工单：校验字段与牌桌格式，支持 requestId 幂等并限制进行中工单数量。 */
    public SupportChatService.PlayerResult createTicket(long uid, TicketCreateRequest input) {
        var cfg = configStore.current();
        if (!cfg.enabled() || !cfg.ticketEnabled()) {
            return SupportChatService.PlayerResult.fail("当前暂未开放自助提交工单，请稍后再试");
        }
        if (input == null) return SupportChatService.PlayerResult.fail("请填写工单内容");
        String category = input.category() == null ? "" : input.category().trim();
        if (!SupportText.PLAYER_CATEGORIES.contains(category)) {
            return SupportChatService.PlayerResult.fail("请选择有效的工单类型");
        }
        String description = SupportText.cleanMessage(input.description(), 5, 1000);
        if (description == null) {
            return SupportChatService.PlayerResult.fail("问题描述须为 5 至 1000 字");
        }
        String rawTitle = SupportText.normalizeOptional(input.title());
        String title = rawTitle == null ? SupportText.snippet(description, 32) : SupportText.cleanMessage(rawTitle, 1, 100);
        if (title == null) {
            return SupportChatService.PlayerResult.fail("工单标题不能超过 100 字且不能含特殊控制字符");
        }
        String contact = input.contact() == null ? "" : input.contact().trim();
        if (contact.length() > 64 || contact.chars().anyMatch(Character::isISOControl)) {
            return SupportChatService.PlayerResult.fail("联系方式不能超过 64 字");
        }
        String roomCode = SupportText.normalizeOptional(input.roomCode());
        String roomKind = input.roomKind() == null || input.roomKind().isBlank() ? "friend" : input.roomKind().trim();
        if (roomCode != null && !OperationsRooms.validReference(roomKind, roomCode)) {
            return SupportChatService.PlayerResult.fail("关联牌桌编号格式无效，请检查类型与数字编号");
        }
        String requestId = SupportText.normalizeOptional(input.requestId());
        if (requestId != null && !SupportText.validClientToken(requestId)) {
            return SupportChatService.PlayerResult.fail("工单请求号格式无效");
        }

        String playerTag = chatService.playerDisplayName(uid);
        try {
            Map<String, Object> result = tx.execute(status -> {
                // 锁定玩家主键行串行化同玩家并发建单，杜绝 TOCTOU 绕过 MAX_OPEN_TICKETS_PER_PLAYER 上限
                db.rows(select("t_user", "userid").where(field("userid").eq(uid)).forUpdate());
                if (requestId != null) {
                    var existing = findByRequestId(uid, requestId);
                    if (existing != null) return formatTicketSummary(existing);
                }
                long openCount = db.count(select("joker_ops_case", "id")
                        .where(playerVisibleCases(uid)).and(field("state").eq("open")));
                if (openCount >= MAX_OPEN_TICKETS_PER_PLAYER) {
                    return null;
                }
                LocalDateTime now = LocalDateTime.now(AgentDailyReports.BUSINESS_ZONE);
                Row row = Row.ofKey(RowKey.AUTO)
                        .set("uid", uid)
                        .set("room_code", roomCode)
                        .set("room_kind", roomCode == null ? "friend" : roomKind)
                        .set("category", category)
                        .set("title", title)
                        .set("contact", contact)
                        .set("description", description)
                        .set("state", "open")
                        .set("opened_by", "player:" + uid)
                        .set("source_kind", "player")
                        .set("player_unread", 0)
                        .set("staff_unread", 1)
                        .set("last_activity_at", now);
                if (requestId != null) row.set("request_id", requestId);
                db.insert("joker_ops_case", row);
                long caseId = row.getLong("id");
                String eventDetail = title.isEmpty() ? category : ("【" + category + "】" + title);
                SupportCases.event(db, caseId, "玩家提交", playerTag, SupportText.snippet(eventDetail, 500), true);
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("id", caseId);
                out.put("title", title);
                out.put("category", category);
                out.put("state", "open");
                out.put("roomCode", Objects.toString(roomCode, ""));
                out.put("roomKind", roomCode == null ? "friend" : roomKind);
                out.put("contact", contact);
                out.put("description", description);
                out.put("playerUnread", 0);
                out.put("createdAt", SupportText.DATE.format(now));
                return out;
            });
            if (result == null) {
                return SupportChatService.PlayerResult.fail(
                        "您当前待处理工单已达上限（" + MAX_OPEN_TICKETS_PER_PLAYER + " 条），请在现有工单内补充或等待结单");
            }
            return SupportChatService.PlayerResult.ok(result);
        } catch (DataIntegrityViolationException ex) {
            if (requestId != null) {
                var existing = findByRequestId(uid, requestId);
                if (existing != null) return SupportChatService.PlayerResult.ok(formatTicketSummary(existing));
            }
            return SupportChatService.PlayerResult.fail("工单提交繁忙，请刷新我的工单确认");
        }
    }

    private boolean allowTicketReply(long uid) {
        long now = System.currentTimeMillis();
        long cutoff = now - 60_000L;
        if (replyRateWindow.size() > 1024) {
            replyRateWindow.entrySet().removeIf(e -> {
                ArrayDeque<Long> q = e.getValue();
                synchronized (q) {
                    while (!q.isEmpty() && q.peekFirst() < cutoff) q.pollFirst();
                    return q.isEmpty();
                }
            });
        }
        ArrayDeque<Long> window = replyRateWindow.computeIfAbsent(uid, k -> new ArrayDeque<>());
        synchronized (window) {
            while (!window.isEmpty() && window.peekFirst() < cutoff) window.pollFirst();
            if (window.size() >= MAX_TICKET_REPLIES_PER_MINUTE) return false;
            window.addLast(now);
            return true;
        }
    }

    /** 玩家端工单游标分页列表（按工单号倒序，每次最多返回 20 条）。 */
    public SupportChatService.PlayerResult listTickets(long uid, String state, long before) {
        if (!Set.of("all", "open", "resolved").contains(state) || before < 0) {
            return SupportChatService.PlayerResult.fail("查询参数无效");
        }
        var q = select("joker_ops_case",
                "id", "title", "category", "state", "room_code", "room_kind", "description",
                "resolution", "contact", "player_unread", "created_at", "resolved_at")
                .where(playerVisibleCases(uid));
        if (!"all".equals(state)) q.and(field("state").eq(state));
        if (before > 0) q.and(field("id").lt(before));
        var rows = db.rows(q.orderBy(field("id").desc()).limit(21));
        boolean hasMore = rows.size() > 20;
        List<Map<String, Object>> items = new ArrayList<>();
        for (Row row : hasMore ? rows.subList(0, 20) : rows) {
            items.add(formatTicketSummary(row));
        }
        return SupportChatService.PlayerResult.ok(Map.of("tickets", items, "hasMore", hasMore));
    }

    /** 玩家查看单条工单详情与公开回复进展，并清零该工单未读提醒。 */
    public SupportChatService.PlayerResult ticketDetail(long uid, long id) {
        if (id <= 0) return SupportChatService.PlayerResult.fail("工单编号无效");
        return tx.execute(status -> {
            var rows = db.rows(select("joker_ops_case",
                    "id", "uid", "title", "category", "state", "room_code", "room_kind",
                    "description", "resolution", "contact", "player_unread", "created_at", "resolved_at")
                    .where(field("id").eq(id)).and(playerVisibleCases(uid)).forUpdate());
            if (rows.isEmpty()) return SupportChatService.PlayerResult.fail("未找到该工单");
            Row ticket = rows.getFirst();
            if (SupportText.nonNegativeInt(ticket.get("player_unread")) > 0) {
                db.update("joker_ops_case", Row.of("player_unread", 0), field("id").eq(id));
            }
            // 按最新 100 条玩家可见事件倒序截取再翻转为时间正序，避免长工单丢弃最新客服回复
            List<Row> eventRows = new ArrayList<>(db.rows(select("joker_ops_case_event",
                    "id", "action", "operator_name", "detail", "created_at")
                    .where(field("case_id").eq(id)).and(field("visible_to_player").eq(true))
                    .orderBy(field("id").desc()).limit(100)));
            Collections.reverse(eventRows);
            List<Map<String, Object>> events = new ArrayList<>(eventRows.size());
            for (Row e : eventRows) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("id", e.getLong("id"));
                item.put("action", Objects.toString(e.getString("action"), ""));
                item.put("operatorName", Objects.toString(e.getString("operator_name"), ""));
                item.put("detail", Objects.toString(e.getString("detail"), ""));
                item.put("createdAt", SupportText.formatTime(e.get("created_at")));
                events.add(item);
            }
            Map<String, Object> summary = formatTicketSummary(ticket);
            summary.put("playerUnread", 0);
            return SupportChatService.PlayerResult.ok(Map.of("ticket", summary, "events", events));
        });
    }

    /** 玩家在待处理工单中追加补充说明（对客服和玩家均可见，含每分钟限流防刷屏）。 */
    public SupportChatService.PlayerResult replyTicket(long uid, long id, String rawContent) {
        if (id <= 0) return SupportChatService.PlayerResult.fail("工单编号无效");
        String content = SupportText.cleanMessage(rawContent, 1, 500);
        if (content == null) return SupportChatService.PlayerResult.fail("补充说明须为 1 至 500 字");
        if (!allowTicketReply(uid)) {
            return SupportChatService.PlayerResult.fail("补充说明发送过于频繁，请稍后再试");
        }
        String playerTag = chatService.playerDisplayName(uid);
        return tx.execute(status -> {
            var rows = db.rows(select("joker_ops_case", "id", "state")
                    .where(field("id").eq(id)).and(playerVisibleCases(uid)).forUpdate());
            if (rows.isEmpty()) return SupportChatService.PlayerResult.fail("未找到该工单");
            if (!"open".equals(rows.getFirst().getString("state"))) {
                return SupportChatService.PlayerResult.fail("该工单已结单，如需继续咨询请使用在线客服或提交新工单");
            }
            LocalDateTime now = LocalDateTime.now(AgentDailyReports.BUSINESS_ZONE);
            SupportCases.event(db, id, "玩家补充", playerTag, content, true);
            db.update("joker_ops_case", new Row()
                    .set("last_activity_at", now)
                    .setRaw("staff_unread", field("staff_unread").add(1)), field("id").eq(id));
            return SupportChatService.PlayerResult.ok(Map.of(
                    "caseId", id,
                    "action", "玩家补充",
                    "detail", content,
                    "createdAt", SupportText.DATE.format(now)));
        });
    }

    /** 按玩家 UID + 客户端幂等号检索已提交工单。 */
    private Row findByRequestId(long uid, String requestId) {
        var existing = db.rows(select("joker_ops_case",
                "id", "title", "category", "state", "room_code", "room_kind",
                "description", "resolution", "contact", "player_unread", "created_at", "resolved_at")
                .where(field("uid").eq(uid)).and(field("request_id").eq(requestId)));
        return existing.isEmpty() ? null : existing.getFirst();
    }

    /** 将数据库工单行转换为玩家客户端约定的驼峰摘要结构。 */
    private static Map<String, Object> formatTicketSummary(Row row) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", row.getLong("id"));
        String title = Objects.toString(row.getString("title"), "");
        String desc = Objects.toString(row.getString("description"), "");
        item.put("title", title.isBlank() ? SupportText.snippet(desc, 28) : title);
        item.put("category", Objects.toString(row.getString("category"), ""));
        item.put("state", Objects.toString(row.getString("state"), "open"));
        item.put("roomCode", Objects.toString(row.getString("room_code"), ""));
        item.put("roomKind", Objects.toString(row.getString("room_kind"), "friend"));
        item.put("description", desc);
        item.put("resolution", Objects.toString(row.getString("resolution"), ""));
        item.put("contact", Objects.toString(row.getString("contact"), ""));
        item.put("playerUnread", SupportText.nonNegativeInt(row.get("player_unread")));
        item.put("createdAt", SupportText.formatTime(row.get("created_at")));
        item.put("resolvedAt", SupportText.formatTime(row.get("resolved_at")));
        return item;
    }
}
