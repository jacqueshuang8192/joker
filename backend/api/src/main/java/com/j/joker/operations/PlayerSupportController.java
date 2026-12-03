package com.j.joker.operations;

import static com.j.joker.datasource.FlexStore.field;
import static com.j.joker.datasource.FlexStore.select;

import com.j.joker.datasource.FlexStore;
import com.j.joker.interceptor.PlayerSessionRequired;
import com.j.joker.mapper.TUserMapper;
import com.j.joker.model.TUser;
import com.j.joker.vo.response.Response;
import com.mybatisflex.core.query.QueryCondition;
import com.mybatisflex.core.row.Row;
import com.mybatisflex.core.row.RowKey;
import jakarta.servlet.http.HttpServletResponse;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;

/** 玩家端在线客服实时对话与工单提交、查询、回复接口。 */
@RestController
@PlayerSessionRequired
@RequestMapping("/support")
public class PlayerSupportController {
    static final Set<String> PLAYER_CATEGORIES = Set.of(
            "账号申诉", "结算争议", "充值问题", "兑换核销", "玩法建议", "其他问题");
    static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final int MAX_OPEN_TICKETS_PER_PLAYER = 8;
    private static final int MAX_CHAT_PER_MINUTE = 20;

    private final FlexStore db;
    private final SupportConfigStore configStore;
    private final TUserMapper users;
    private final TransactionTemplate tx;
    private final Map<Long, ArrayDeque<Long>> chatRateWindow = new ConcurrentHashMap<>();

    public PlayerSupportController(
            FlexStore db,
            SupportConfigStore configStore,
            TUserMapper users,
            @Qualifier("transactionManager") PlatformTransactionManager manager) {
        this.db = db;
        this.configStore = configStore;
        this.users = users;
        this.tx = new TransactionTemplate(manager);
        this.tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    @ModelAttribute
    void noCache(HttpServletResponse res) {
        res.setHeader("Cache-Control", "no-store");
    }

    public record ChatSendRequest(String content, String clientMsgId) {}

    public record TicketCreateRequest(
            String category,
            String title,
            String description,
            String roomKind,
            String roomCode,
            String contact,
            String requestId) {}

    public record TicketReplyRequest(String content) {}

    private static Response ok(Object data) {
        Response r = new Response();
        r.setData(data);
        return r;
    }

    private static Response fail(String msg) {
        Response r = new Response();
        r.setReturnCode("1");
        r.setError(msg);
        return r;
    }

    static String formatTime(Object value) {
        if (value == null) return "";
        if (value instanceof LocalDateTime local) return DATE.format(local);
        if (value instanceof Timestamp ts) return DATE.format(ts.toLocalDateTime());
        return value.toString();
    }

    static String snippet(String text, int max) {
        if (text == null) return "";
        String clean = text.replace('\n', ' ').trim();
        return clean.length() <= max ? clean : clean.substring(0, max - 1) + "…";
    }

    private static QueryCondition playerVisibleCases(long uid) {
        return field("uid").eq(uid).and(
                field("source_kind").in("player", "chat_msg")
                        .or(field("opened_by").eq("player:" + uid)));
    }

    private boolean allowChatSend(long uid) {
        long now = System.currentTimeMillis();
        ArrayDeque<Long> window = chatRateWindow.computeIfAbsent(uid, k -> new ArrayDeque<>());
        synchronized (window) {
            while (!window.isEmpty() && window.peekFirst() < now - 60_000L) {
                window.pollFirst();
            }
            if (window.size() >= MAX_CHAT_PER_MINUTE) return false;
            window.addLast(now);
            return true;
        }
    }

    private String playerDisplayName(long uid) {
        TUser user = users.findById(uid);
        if (user != null && user.getNickName() != null && !user.getNickName().isBlank()) {
            String nick = user.getNickName().trim();
            return nick.length() > 40 ? nick.substring(0, 40) : nick;
        }
        return "玩家" + uid;
    }

    private static String cleanMessage(String raw, int min, int max) {
        if (raw == null) return null;
        String value = raw.replace("\r\n", "\n").replace('\r', '\n').trim();
        if (value.length() < min || value.length() > max) return null;
        if (value.chars().anyMatch(c -> Character.isISOControl(c) && c != '\n')) return null;
        return value;
    }

    /** 客服中心概览：返回配置、常见问题与未读红点计数。 */
    @RequestMapping(value = "/summary", method = {RequestMethod.GET, RequestMethod.POST})
    public Response summary(@RequestParam("XYUid") long uid) {
        Map<String, Object> out = new LinkedHashMap<>(configStore.publicView());
        int chatUnread = 0;
        var sessions = db.rows(select("joker_support_session", "id", "status", "unread_for_player")
                .where(field("uid").eq(uid)));
        if (!sessions.isEmpty()) {
            Object raw = sessions.getFirst().get("unread_for_player");
            if (raw instanceof Number n) chatUnread = Math.max(0, n.intValue());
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
            Object u = row.get("player_unread");
            if (u instanceof Number n) ticketUnread += Math.max(0, n.intValue());
        }
        out.put("chatUnread", chatUnread);
        out.put("ticketUnread", ticketUnread);
        out.put("openTickets", openTickets);
        out.put("totalUnread", chatUnread + ticketUnread);
        out.put("categories", List.of("账号申诉", "结算争议", "充值问题", "兑换核销", "玩法建议", "其他问题"));
        return ok(out);
    }

    /** 拉取在线客服历史消息或增量轮询新消息。 */
    @RequestMapping(value = "/chat/messages", method = {RequestMethod.GET, RequestMethod.POST})
    public Response chatMessages(
            @RequestParam("XYUid") long uid,
            @RequestParam(defaultValue = "0") long afterId,
            @RequestParam(defaultValue = "true") boolean markRead) {
        if (afterId < 0) return fail("消息偏移量无效");
        return tx.execute(status -> {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("config", configStore.publicView());
            var sessions = db.rows(select("joker_support_session",
                    "id", "status", "assignee", "unread_for_player", "last_message_at")
                    .where(field("uid").eq(uid)));
            if (sessions.isEmpty()) {
                out.put("session", Map.of("exists", false, "status", "none", "assignee", "", "unreadForPlayer", 0));
                out.put("messages", List.of());
                out.put("lastId", 0L);
                return ok(out);
            }
            Row session = sessions.getFirst();
            long sessionId = session.getLong("id");
            int unread = session.get("unread_for_player") instanceof Number n ? n.intValue() : 0;
            if (markRead && unread > 0) {
                db.update("joker_support_session", Row.of("unread_for_player", 0), field("id").eq(sessionId));
                unread = 0;
            }
            var q = select("joker_support_message", "id", "sender_type", "sender_name", "content", "created_at")
                    .where(field("session_id").eq(sessionId));
            List<Row> rows;
            if (afterId > 0) {
                rows = db.rows(q.and(field("id").gt(afterId)).orderBy(field("id").asc()).limit(50));
            } else {
                rows = new ArrayList<>(db.rows(q.orderBy(field("id").desc()).limit(60)));
                Collections.reverse(rows);
            }
            List<Map<String, Object>> messages = new ArrayList<>(rows.size());
            long lastId = afterId;
            for (Row row : rows) {
                long id = row.getLong("id");
                if (id > lastId) lastId = id;
                messages.add(formatMessage(row));
            }
            Map<String, Object> sessionInfo = new LinkedHashMap<>();
            sessionInfo.put("exists", true);
            sessionInfo.put("id", sessionId);
            sessionInfo.put("status", Objects.toString(session.getString("status"), "open"));
            sessionInfo.put("assignee", Objects.toString(session.getString("assignee"), ""));
            sessionInfo.put("unreadForPlayer", unread);
            sessionInfo.put("lastMessageAt", formatTime(session.get("last_message_at")));
            out.put("session", sessionInfo);
            out.put("messages", messages);
            out.put("lastId", lastId);
            return ok(out);
        });
    }

    /** 玩家发送在线客服消息（支持 clientMsgId 幂等防重，结束会话后再次发言自动重开）。 */
    @PostMapping(value = "/chat/send", consumes = "application/json")
    public Response chatSend(@RequestParam("XYUid") long uid, @RequestBody(required = false) ChatSendRequest input) {
        var cfg = configStore.current();
        if (!cfg.enabled() || !cfg.onlineChatEnabled()) {
            return fail(cfg.offlineMessage());
        }
        String content = cleanMessage(input == null ? null : input.content(), 1, 500);
        if (content == null) return fail("请输入 1 至 500 字的咨询内容");
        String clientMsgId = input == null || input.clientMsgId() == null ? null : input.clientMsgId().trim();
        if (clientMsgId != null && clientMsgId.isEmpty()) clientMsgId = null;
        if (clientMsgId != null && !clientMsgId.matches("[A-Za-z0-9_-]{8,64}")) {
            return fail("消息请求号格式无效");
        }
        if (!allowChatSend(uid)) {
            return fail("发送过于频繁，请稍后再试");
        }
        String senderName = playerDisplayName(uid);
        String finalClientMsgId = clientMsgId;
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                Map<String, Object> sent = tx.execute(status -> {
                    long sessionId = ensureLockedSession(uid);
                    if (finalClientMsgId != null) {
                        var dup = db.rows(select("joker_support_message",
                                "id", "sender_type", "sender_name", "content", "created_at")
                                .where(field("session_id").eq(sessionId))
                                .and(field("client_msg_id").eq(finalClientMsgId)));
                        if (!dup.isEmpty()) {
                            return Map.of("sessionId", sessionId, "message", formatMessage(dup.getFirst()), "duplicate", true);
                        }
                    }
                    LocalDateTime now = LocalDateTime.now();
                    Row msg = Row.ofKey(RowKey.AUTO)
                            .set("session_id", sessionId)
                            .set("sender_type", "player")
                            .set("sender_name", senderName)
                            .set("content", content)
                            .set("created_at", now);
                    if (finalClientMsgId != null) msg.set("client_msg_id", finalClientMsgId);
                    db.insert("joker_support_message", msg);
                    db.update("joker_support_session",
                            Row.of("status", "open")
                                    .set("last_message", snippet(content, 200))
                                    .set("last_sender", "player")
                                    .set("last_message_at", now)
                                    .set("unread_for_player", 0)
                                    .setRaw("unread_for_staff", field("unread_for_staff").add(1)),
                            field("id").eq(sessionId));
                    Map<String, Object> formatted = new LinkedHashMap<>();
                    formatted.put("id", msg.getLong("id"));
                    formatted.put("senderType", "player");
                    formatted.put("senderName", senderName);
                    formatted.put("content", content);
                    formatted.put("createdAt", DATE.format(now));
                    return Map.of("sessionId", sessionId, "message", formatted, "duplicate", false);
                });
                return ok(sent);
            } catch (DataIntegrityViolationException ex) {
                if (attempt == 1) return fail("消息发送冲突，请刷新重试");
            }
        }
        return fail("消息发送失败，请重试");
    }

    private long ensureLockedSession(long uid) {
        var existing = db.rows(select("joker_support_session", "id")
                .where(field("uid").eq(uid)).forUpdate());
        if (!existing.isEmpty()) return existing.getFirst().getLong("id");
        Row session = Row.ofKey(RowKey.AUTO)
                .set("uid", uid)
                .set("status", "open")
                .set("last_message", "")
                .set("last_sender", "player")
                .set("last_message_at", LocalDateTime.now())
                .set("unread_for_staff", 0)
                .set("unread_for_player", 0);
        db.insert("joker_support_session", session);
        return session.getLong("id");
    }

    /** 玩家自助提交工单（写入 joker_ops_case，直接进入客服工单与值班待办队列）。 */
    @PostMapping(value = "/tickets/create", consumes = "application/json")
    public Response createTicket(@RequestParam("XYUid") long uid, @RequestBody(required = false) TicketCreateRequest input) {
        var cfg = configStore.current();
        if (!cfg.enabled() || !cfg.ticketEnabled()) {
            return fail("当前暂未开放自助提交工单，请稍后再试");
        }
        if (input == null) return fail("请填写工单内容");
        String category = input.category() == null ? "" : input.category().trim();
        if (!PLAYER_CATEGORIES.contains(category)) {
            return fail("请选择有效的工单类型");
        }
        String description = cleanMessage(input.description(), 5, 1000);
        if (description == null) {
            return fail("问题描述须为 5 至 1000 字");
        }
        String rawTitle = input.title() == null ? "" : input.title().trim();
        String title = rawTitle.isEmpty() ? snippet(description, 32) : cleanMessage(rawTitle, 1, 100);
        if (title == null) {
            return fail("工单标题不能超过 100 字且不能含特殊控制字符");
        }
        String contact = input.contact() == null ? "" : input.contact().trim();
        if (contact.length() > 64 || contact.chars().anyMatch(Character::isISOControl)) {
            return fail("联系方式不能超过 64 字");
        }
        String roomCode = input.roomCode() == null ? null : input.roomCode().trim();
        if (roomCode != null && roomCode.isEmpty()) roomCode = null;
        String roomKind = input.roomKind() == null || input.roomKind().isBlank() ? "friend" : input.roomKind().trim();
        if (roomCode != null && !OperationsRooms.validReference(roomKind, roomCode)) {
            return fail("关联牌桌编号格式无效，请检查类型与数字编号");
        }
        String requestId = input.requestId() == null ? null : input.requestId().trim();
        if (requestId != null && requestId.isEmpty()) requestId = null;
        if (requestId != null && !requestId.matches("[A-Za-z0-9_-]{8,64}")) {
            return fail("工单请求号格式无效");
        }

        String finalRoomCode = roomCode;
        String finalRequestId = requestId;
        String finalTitle = title;
        String finalContact = contact;
        String playerTag = playerDisplayName(uid);
        try {
            Map<String, Object> result = tx.execute(status -> {
                if (finalRequestId != null) {
                    var existing = db.rows(select("joker_ops_case",
                            "id", "title", "category", "state", "room_code", "room_kind", "description", "contact", "created_at")
                            .where(field("uid").eq(uid)).and(field("request_id").eq(finalRequestId)));
                    if (!existing.isEmpty()) {
                        return formatTicketSummary(existing.getFirst());
                    }
                }
                long openCount = db.count(select("joker_ops_case", "id")
                        .where(playerVisibleCases(uid)).and(field("state").eq("open")));
                if (openCount >= MAX_OPEN_TICKETS_PER_PLAYER) {
                    return null;
                }
                Row row = Row.ofKey(RowKey.AUTO)
                        .set("uid", uid)
                        .set("room_code", finalRoomCode)
                        .set("room_kind", finalRoomCode == null ? "friend" : roomKind)
                        .set("category", category)
                        .set("title", finalTitle)
                        .set("contact", finalContact)
                        .set("description", description)
                        .set("state", "open")
                        .set("opened_by", "player:" + uid)
                        .set("source_kind", "player")
                        .set("player_unread", 0);
                if (finalRequestId != null) row.set("request_id", finalRequestId);
                db.insert("joker_ops_case", row);
                long caseId = row.getLong("id");
                String eventDetail = finalTitle.isEmpty() ? category : ("【" + category + "】" + finalTitle);
                SupportCases.event(db, caseId, "玩家提交", playerTag, snippet(eventDetail, 500), true);
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("id", caseId);
                out.put("title", finalTitle);
                out.put("category", category);
                out.put("state", "open");
                out.put("roomCode", Objects.toString(finalRoomCode, ""));
                out.put("roomKind", finalRoomCode == null ? "friend" : roomKind);
                out.put("contact", finalContact);
                out.put("description", description);
                out.put("playerUnread", 0);
                out.put("createdAt", DATE.format(LocalDateTime.now()));
                return out;
            });
            if (result == null) {
                return fail("您当前待处理工单已达上限（" + MAX_OPEN_TICKETS_PER_PLAYER + " 条），请在现有工单内补充或等待结单");
            }
            return ok(result);
        } catch (DataIntegrityViolationException ex) {
            if (finalRequestId != null) {
                var existing = db.rows(select("joker_ops_case",
                        "id", "title", "category", "state", "room_code", "room_kind", "description", "contact", "created_at")
                        .where(field("uid").eq(uid)).and(field("request_id").eq(finalRequestId)));
                if (!existing.isEmpty()) return ok(formatTicketSummary(existing.getFirst()));
            }
            return fail("工单提交繁忙，请刷新我的工单确认");
        }
    }

    /** 玩家查看自己提交及客服转单的工单列表。 */
    @RequestMapping(value = "/tickets", method = {RequestMethod.GET, RequestMethod.POST})
    public Response listTickets(
            @RequestParam("XYUid") long uid,
            @RequestParam(defaultValue = "all") String state,
            @RequestParam(defaultValue = "0") long before) {
        if (!Set.of("all", "open", "resolved").contains(state) || before < 0) {
            return fail("查询参数无效");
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
        return ok(Map.of("tickets", items, "hasMore", hasMore));
    }

    /** 玩家查看单条工单详情与公开回复进度，并清除该工单未读红点。 */
    @RequestMapping(value = "/tickets/{id}", method = {RequestMethod.GET, RequestMethod.POST})
    public Response ticketDetail(@RequestParam("XYUid") long uid, @PathVariable long id) {
        if (id <= 0) return fail("工单编号无效");
        return tx.execute(status -> {
            var rows = db.rows(select("joker_ops_case",
                    "id", "uid", "title", "category", "state", "room_code", "room_kind",
                    "description", "resolution", "contact", "player_unread", "created_at", "resolved_at")
                    .where(field("id").eq(id)).and(playerVisibleCases(uid)));
            if (rows.isEmpty()) return fail("未找到该工单");
            Row ticket = rows.getFirst();
            int unread = ticket.get("player_unread") instanceof Number n ? n.intValue() : 0;
            if (unread > 0) {
                db.update("joker_ops_case", Row.of("player_unread", 0), field("id").eq(id));
            }
            var eventRows = db.rows(select("joker_ops_case_event",
                    "id", "action", "operator_name", "detail", "created_at")
                    .where(field("case_id").eq(id)).and(field("visible_to_player").eq(true))
                    .orderBy(field("id").asc()).limit(100));
            List<Map<String, Object>> events = new ArrayList<>(eventRows.size());
            for (Row e : eventRows) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("id", e.getLong("id"));
                item.put("action", Objects.toString(e.getString("action"), ""));
                item.put("operatorName", Objects.toString(e.getString("operator_name"), ""));
                item.put("detail", Objects.toString(e.getString("detail"), ""));
                item.put("createdAt", formatTime(e.get("created_at")));
                events.add(item);
            }
            Map<String, Object> summary = formatTicketSummary(ticket);
            summary.put("playerUnread", 0);
            return ok(Map.of("ticket", summary, "events", events));
        });
    }

    /** 玩家在待处理工单下补充说明。 */
    @PostMapping(value = "/tickets/{id}/reply", consumes = "application/json")
    public Response replyTicket(
            @RequestParam("XYUid") long uid,
            @PathVariable long id,
            @RequestBody(required = false) TicketReplyRequest input) {
        if (id <= 0) return fail("工单编号无效");
        String content = cleanMessage(input == null ? null : input.content(), 1, 500);
        if (content == null) return fail("补充说明须为 1 至 500 字");
        String playerTag = playerDisplayName(uid);
        return tx.execute(status -> {
            var rows = db.rows(select("joker_ops_case", "id", "state")
                    .where(field("id").eq(id)).and(playerVisibleCases(uid)).forUpdate());
            if (rows.isEmpty()) return fail("未找到该工单");
            if (!"open".equals(rows.getFirst().getString("state"))) {
                return fail("该工单已结单，如需继续咨询请使用在线客服或提交新工单");
            }
            SupportCases.event(db, id, "玩家补充", playerTag, content, true);
            return ok(Map.of("caseId", id, "action", "玩家补充", "detail", content, "createdAt", DATE.format(LocalDateTime.now())));
        });
    }

    private static Map<String, Object> formatMessage(Row row) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", row.getLong("id"));
        m.put("senderType", Objects.toString(row.getString("sender_type"), "system"));
        m.put("senderName", Objects.toString(row.getString("sender_name"), ""));
        m.put("content", Objects.toString(row.getString("content"), ""));
        m.put("createdAt", formatTime(row.get("created_at")));
        return m;
    }

    private static Map<String, Object> formatTicketSummary(Row row) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", row.getLong("id"));
        String title = Objects.toString(row.getString("title"), "");
        String desc = Objects.toString(row.getString("description"), "");
        item.put("title", title.isBlank() ? snippet(desc, 28) : title);
        item.put("category", Objects.toString(row.getString("category"), ""));
        item.put("state", Objects.toString(row.getString("state"), "open"));
        item.put("roomCode", Objects.toString(row.getString("room_code"), ""));
        item.put("roomKind", Objects.toString(row.getString("room_kind"), "friend"));
        item.put("description", desc);
        item.put("resolution", Objects.toString(row.getString("resolution"), ""));
        item.put("contact", Objects.toString(row.getString("contact"), ""));
        item.put("playerUnread", row.get("player_unread") instanceof Number n ? n.intValue() : 0);
        item.put("createdAt", formatTime(row.get("created_at")));
        item.put("resolvedAt", formatTime(row.get("resolved_at")));
        return item;
    }
}
