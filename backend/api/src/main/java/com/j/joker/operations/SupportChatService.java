package com.j.joker.operations;

import static com.j.joker.datasource.FlexStore.field;
import static com.j.joker.datasource.FlexStore.select;
import static org.springframework.http.HttpStatus.*;

import com.j.joker.datasource.FlexStore;
import com.j.joker.mapper.TUserMapper;
import com.j.joker.model.TUser;
import com.mybatisflex.core.row.Row;
import com.mybatisflex.core.row.RowKey;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/**
 * 在线客服领域服务：统一承接玩家端实时咨询与运营后台客服接待台的会话、消息、转派及转工单逻辑。
 */
@Service
public class SupportChatService {
    private static final int MAX_CHAT_PER_MINUTE = 20;

    private final FlexStore db;
    private final SupportConfigStore configStore;
    private final TUserMapper users;
    private final OperationsController access;
    private final SupportCases supportCases;
    private final TransactionTemplate tx;
    /** 按玩家 UID 记录 60 秒滑动窗口内的发消息时间戳，防止刷屏。 */
    private final Map<Long, ArrayDeque<Long>> chatRateWindow = new ConcurrentHashMap<>();

    public SupportChatService(
            FlexStore db,
            SupportConfigStore configStore,
            TUserMapper users,
            OperationsController access,
            SupportCases supportCases,
            @Qualifier("transactionManager") PlatformTransactionManager manager) {
        this.db = db;
        this.configStore = configStore;
        this.users = users;
        this.access = access;
        this.supportCases = supportCases;
        this.tx = new TransactionTemplate(manager);
        this.tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    /** 客服侧“会话转工单”入参。 */
    public record ConvertCaseInput(String category, String title, String description, String roomKind, String roomCode) {}

    /** 玩家侧结果封装：成功返回 data，业务拒绝返回 error 文案。 */
    public record PlayerResult(Map<String, Object> data, String error) {
        static PlayerResult ok(Map<String, Object> data) { return new PlayerResult(data, null); }
        static PlayerResult fail(String error) { return new PlayerResult(null, error); }
    }

    /** 读取玩家对外展示昵称，缺失时回退为“玩家+UID”。 */
    String playerDisplayName(long uid) {
        TUser user = users.findById(uid);
        if (user != null && user.getNickName() != null && !user.getNickName().isBlank()) {
            return SupportText.truncate(user.getNickName().trim(), 40);
        }
        return "玩家" + uid;
    }

    /** 玩家端拉取客服会话历史或增量消息，并在 markRead=true 时清零玩家未读红点。 */
    public PlayerResult playerMessages(long uid, long afterId, boolean markRead) {
        if (afterId < 0) return PlayerResult.fail("消息偏移量无效");
        Map<String, Object> data = tx.execute(status -> {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("config", configStore.publicView());
            var sessionQuery = select("joker_support_session",
                    "id", "status", "assignee", "unread_for_player", "last_message_at")
                    .where(field("uid").eq(uid));
            if (markRead) sessionQuery.forUpdate();
            var sessions = db.rows(sessionQuery);
            if (sessions.isEmpty()) {
                out.put("session", Map.of("exists", false, "status", "none", "assignee", "", "unreadForPlayer", 0));
                out.put("messages", List.of());
                out.put("lastId", 0L);
                return out;
            }
            Row session = sessions.getFirst();
            long sessionId = session.getLong("id");
            int unread = SupportText.nonNegativeInt(session.get("unread_for_player"));
            if (markRead && unread > 0) {
                db.update("joker_support_session", Row.of("unread_for_player", 0), field("id").eq(sessionId));
                unread = 0;
            }
            List<Row> rows = fetchOrderedMessageRows(sessionId, afterId, afterId > 0 ? 50 : 60);
            List<Map<String, Object>> messages = new ArrayList<>(rows.size());
            long lastId = afterId;
            for (Row row : rows) {
                long id = row.getLong("id");
                if (id > lastId) lastId = id;
                messages.add(formatPlayerMessage(row));
            }
            Map<String, Object> sessionInfo = new LinkedHashMap<>();
            sessionInfo.put("exists", true);
            sessionInfo.put("id", sessionId);
            sessionInfo.put("status", Objects.toString(session.getString("status"), "open"));
            sessionInfo.put("assignee", Objects.toString(session.getString("assignee"), ""));
            sessionInfo.put("unreadForPlayer", unread);
            sessionInfo.put("lastMessageAt", SupportText.formatTime(session.get("last_message_at")));
            out.put("session", sessionInfo);
            out.put("messages", messages);
            out.put("lastId", lastId);
            return out;
        });
        return PlayerResult.ok(data);
    }

    /** 玩家发送在线客服消息（支持 clientMsgId 幂等防重；已结束会话再次发言会自动重开）。 */
    public PlayerResult sendPlayerMessage(long uid, String rawContent, String rawClientMsgId) {
        var cfg = configStore.current();
        if (!cfg.enabled() || !cfg.onlineChatEnabled()) {
            return PlayerResult.fail(cfg.offlineMessage());
        }
        String content = SupportText.cleanMessage(rawContent, 1, 500);
        if (content == null) return PlayerResult.fail("请输入 1 至 500 字的咨询内容");
        String clientMsgId = SupportText.normalizeOptional(rawClientMsgId);
        if (clientMsgId != null && !SupportText.validClientToken(clientMsgId)) {
            return PlayerResult.fail("消息请求号格式无效");
        }
        if (!allowChatSend(uid)) {
            return PlayerResult.fail("发送过于频繁，请稍后再试");
        }
        String senderName = playerDisplayName(uid);
        // 并发首次建会话或重复提交同一 clientMsgId 时最多重试一次，保证幂等返回同一条消息
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                Map<String, Object> sent = tx.execute(status -> {
                    long sessionId = ensureLockedSession(uid);
                    if (clientMsgId != null) {
                        var dup = db.rows(select("joker_support_message",
                                "id", "sender_type", "sender_name", "content", "created_at")
                                .where(field("session_id").eq(sessionId))
                                .and(field("client_msg_id").eq(clientMsgId)));
                        if (!dup.isEmpty()) {
                            return Map.of("sessionId", sessionId, "message", formatPlayerMessage(dup.getFirst()), "duplicate", true);
                        }
                    }
                    LocalDateTime now = LocalDateTime.now();
                    Row msg = Row.ofKey(RowKey.AUTO)
                            .set("session_id", sessionId)
                            .set("sender_type", "player")
                            .set("sender_name", senderName)
                            .set("content", content)
                            .set("created_at", now);
                    if (clientMsgId != null) msg.set("client_msg_id", clientMsgId);
                    db.insert("joker_support_message", msg);
                    db.update("joker_support_session",
                            Row.of("status", "open")
                                    .set("last_message", SupportText.snippet(content, 200))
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
                    formatted.put("createdAt", SupportText.DATE.format(now));
                    return Map.of("sessionId", sessionId, "message", formatted, "duplicate", false);
                });
                if (Boolean.TRUE.equals(sent.get("duplicate"))) {
                    refundChatRate(uid);
                }
                return PlayerResult.ok(sent);
            } catch (DataIntegrityViolationException ex) {
                if (attempt == 1) return PlayerResult.fail("消息发送冲突，请刷新重试");
            }
        }
        return PlayerResult.fail("消息发送失败，请重试");
    }

    /** 运营后台：按状态、认领范围与关键字查询客服会话队列，并附带待回复/接待中/待认领统计。 */
    public Map<String, Object> listOpsSessions(String who, String status, String scope, String key, int limit) {
        if (!Set.of("open", "closed", "all").contains(status)
                || !Set.of("all", "mine", "unclaimed", "unread").contains(scope)
                || key.length() > 64 || limit <= 0 || limit > 100) {
            throw new ResponseStatusException(BAD_REQUEST, "筛选参数无效");
        }
        var q = select("joker_support_session",
                "joker_support_session.id",
                "joker_support_session.uid",
                "t_user.nick_name",
                "joker_support_session.status",
                "joker_support_session.assignee",
                "joker_support_session.last_message",
                "joker_support_session.last_sender",
                "joker_support_session.last_message_at",
                "joker_support_session.unread_for_staff",
                "joker_support_session.unread_for_player")
                .leftJoin("t_user").on(field("t_user.userid").eq(field("joker_support_session.uid")));
        if (!"all".equals(status)) q.and(field("joker_support_session.status").eq(status));
        switch (scope) {
            case "mine" -> q.and(field("joker_support_session.assignee").eq(who));
            case "unclaimed" -> q.and(field("joker_support_session.assignee").isNull());
            case "unread" -> q.and(field("joker_support_session.unread_for_staff").gt(0));
            default -> { }
        }
        String trimmed = key.trim();
        if (!trimmed.isEmpty()) {
            var cond = field("t_user.nick_name").like(SupportText.escapeLike(trimmed));
            if (trimmed.matches("[0-9]{1,18}")) {
                cond = cond.or(field("joker_support_session.uid").eq(Long.parseLong(trimmed)));
            }
            q.and(cond);
        }
        var rows = db.list(q.orderBy(
                field("joker_support_session.unread_for_staff").desc(),
                field("joker_support_session.last_message_at").desc(),
                field("joker_support_session.id").desc()).limit(limit));
        for (var row : rows) {
            row.put("last_message_at", SupportText.formatTime(row.get("last_message_at")));
        }
        long openCount = db.count(select("joker_support_session", "id").where(field("status").eq("open")));
        long unreadCount = db.count(select("joker_support_session", "id")
                .where(field("status").eq("open")).and(field("unread_for_staff").gt(0)));
        long unclaimedCount = db.count(select("joker_support_session", "id")
                .where(field("status").eq("open")).and(field("assignee").isNull()));
        return Map.of(
                "sessions", rows,
                "stats", Map.of("open", openCount, "unread", unreadCount, "unclaimed", unclaimedCount));
    }

    /** 运营后台：拉取单会话历史或增量消息，并在客服查看时清零客服侧未读计数。 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Map<String, Object> opsSessionMessages(long id, long afterId, boolean markRead) {
        if (id <= 0 || afterId < 0) throw new ResponseStatusException(BAD_REQUEST);
        if (markRead) {
            var locked = db.rows(select("joker_support_session", "id", "unread_for_staff")
                    .where(field("id").eq(id)).forUpdate());
            if (locked.isEmpty()) throw new ResponseStatusException(NOT_FOUND, "未找到该客服会话");
            if (SupportText.nonNegativeInt(locked.getFirst().get("unread_for_staff")) > 0) {
                db.update("joker_support_session", Row.of("unread_for_staff", 0), field("id").eq(id));
            }
        }
        var sessions = db.list(select("joker_support_session",
                "joker_support_session.id",
                "joker_support_session.uid",
                "t_user.nick_name",
                "joker_support_session.status",
                "joker_support_session.assignee",
                "joker_support_session.unread_for_staff",
                "joker_support_session.unread_for_player",
                "joker_support_session.last_message_at")
                .leftJoin("t_user").on(field("t_user.userid").eq(field("joker_support_session.uid")))
                .where(field("joker_support_session.id").eq(id)));
        if (sessions.isEmpty()) throw new ResponseStatusException(NOT_FOUND, "未找到该客服会话");
        var session = sessions.getFirst();
        session.put("last_message_at", SupportText.formatTime(session.get("last_message_at")));
        if (markRead) {
            session.put("unread_for_staff", 0);
        }
        List<Row> rawRows = fetchOrderedMessageRows(id, afterId, 100);
        List<Map<String, Object>> rows = new ArrayList<>(rawRows.size());
        long lastId = afterId;
        for (Row row : rawRows) {
            long msgId = row.getLong("id");
            if (msgId > lastId) lastId = msgId;
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", msgId);
            item.put("sender_type", Objects.toString(row.getString("sender_type"), "system"));
            item.put("sender_name", Objects.toString(row.getString("sender_name"), ""));
            item.put("content", Objects.toString(row.getString("content"), ""));
            item.put("created_at", SupportText.formatTime(row.get("created_at")));
            rows.add(item);
        }
        return Map.of("session", session, "messages", rows, "lastId", lastId);
    }

    /** 运营后台：客服回复玩家消息，若会话尚未分配则自动由当前客服认领。 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Map<String, Object> staffReply(String who, long id, String rawContent) {
        if (id <= 0 || rawContent == null) {
            throw new ResponseStatusException(BAD_REQUEST, "请输入回复内容");
        }
        String content = SupportText.cleanMessage(rawContent, 1, 1000);
        if (content == null) {
            throw new ResponseStatusException(BAD_REQUEST, "回复内容须为 1 至 1000 字");
        }
        if (!supportCases.lockEligibleOperator(who)) {
            throw new ResponseStatusException(FORBIDDEN, "当前账号已失去客服权限");
        }
        var rows = db.rows(select("joker_support_session", "id", "uid", "assignee")
                .where(field("id").eq(id)).forUpdate());
        if (rows.isEmpty()) throw new ResponseStatusException(NOT_FOUND, "客服会话不存在");
        Row session = rows.getFirst();
        String nextAssignee = session.getString("assignee") == null ? who : session.getString("assignee");
        LocalDateTime now = LocalDateTime.now();
        Row msg = Row.ofKey(RowKey.AUTO)
                .set("session_id", id)
                .set("sender_type", "staff")
                .set("sender_name", who)
                .set("content", content)
                .set("created_at", now);
        db.insert("joker_support_message", msg);
        db.update("joker_support_session",
                Row.of("status", "open")
                        .set("assignee", nextAssignee)
                        .set("last_message", SupportText.snippet(content, 200))
                        .set("last_sender", "staff")
                        .set("last_message_at", now)
                        .set("unread_for_staff", 0)
                        .setRaw("unread_for_player", field("unread_for_player").add(1)),
                field("id").eq(id));
        access.audit(who, "客服在线回复", "玩家 " + session.getLong("uid"), SupportText.snippet(content, 120));
        return Map.of(
                "id", msg.getLong("id"),
                "sender_type", "staff",
                "sender_name", who,
                "content", content,
                "created_at", SupportText.DATE.format(now),
                "assignee", nextAssignee);
    }

    /** 运营后台：认领或转派客服会话（先锁目标客服岗位/账号，再锁会话行避免并发覆盖）。 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void assignSession(String who, long id, SupportCases.Assignment change) {
        if (id <= 0 || change == null || !supportCases.lockEligibleOperator(change.next())) {
            throw new ResponseStatusException(BAD_REQUEST, "请指定有客服权限的在用账号");
        }
        var rows = db.rows(select("joker_support_session", "id", "uid", "assignee")
                .where(field("id").eq(id)).forUpdate());
        if (rows.isEmpty()) throw new ResponseStatusException(NOT_FOUND, "客服会话不存在");
        String current = rows.getFirst().getString("assignee");
        if (change.next().equals(current)) return;
        if (!Objects.equals(change.previous(), current)) {
            throw new ResponseStatusException(CONFLICT, "接待负责人已变更，请刷新后重试");
        }
        db.update("joker_support_session", Row.of("assignee", change.next()), field("id").eq(id));
        access.audit(who, current == null && change.next().equals(who) ? "认领客服会话" : "转派客服会话",
                String.valueOf(id), Objects.toString(current, "未分配") + " → " + change.next());
    }

    /** 运营后台：结束或重开在线客服会话，并自动向对话流插入系统提示消息。 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void changeSessionStatus(String who, long id, String nextStatus) {
        if (id <= 0 || !Set.of("open", "closed").contains(nextStatus)) {
            throw new ResponseStatusException(BAD_REQUEST, "会话状态无效");
        }
        var rows = db.rows(select("joker_support_session", "id", "uid", "status")
                .where(field("id").eq(id)).forUpdate());
        if (rows.isEmpty()) throw new ResponseStatusException(NOT_FOUND, "客服会话不存在");
        if (nextStatus.equals(rows.getFirst().getString("status"))) return;
        LocalDateTime now = LocalDateTime.now();
        String notice = "closed".equals(nextStatus)
                ? "本次客服接待已结束，如仍有疑问可直接发送消息继续咨询。"
                : "客服已重新开启会话，为您继续跟进。";
        insertSystemNotice(id, notice, now, false);
        db.update("joker_support_session",
                Row.of("status", nextStatus)
                        .set("last_message", notice)
                        .set("last_sender", "system")
                        .set("last_message_at", now)
                        .set("unread_for_staff", 0),
                field("id").eq(id));
        access.audit(who, "closed".equals(nextStatus) ? "结束客服会话" : "重开客服会话",
                String.valueOf(id), "玩家 " + rows.getFirst().getLong("uid"));
    }

    /** 运营后台：将在线客服会话一键转为正式工单，并在聊天窗内向玩家发送工单号提示。 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Map<String, Long> convertSessionToCase(String who, long id, ConvertCaseInput input) {
        if (id <= 0 || input == null) throw new ResponseStatusException(BAD_REQUEST, "请填写工单信息");
        String category = input.category() == null ? "" : input.category().trim();
        if (!OperationsRecords.CASE_CATEGORIES.contains(category)) {
            throw new ResponseStatusException(BAD_REQUEST, "工单类别无效");
        }
        String description = SupportText.cleanMessage(input.description(), 1, 1000);
        if (description == null) {
            throw new ResponseStatusException(BAD_REQUEST, "情况说明须为 1 至 1000 字");
        }
        String rawTitle = SupportText.normalizeOptional(input.title());
        String title = rawTitle == null ? SupportText.snippet(description, 32) : SupportText.cleanMessage(rawTitle, 1, 100);
        if (title == null) throw new ResponseStatusException(BAD_REQUEST, "工单标题不能超过 100 字");
        String roomCode = SupportText.normalizeOptional(input.roomCode());
        String roomKind = input.roomKind() == null || input.roomKind().isBlank() ? "friend" : input.roomKind().trim();
        if (roomCode != null && !OperationsRooms.validReference(roomKind, roomCode)) {
            throw new ResponseStatusException(BAD_REQUEST, "关联牌桌编号格式无效");
        }
        if (!supportCases.lockEligibleOperator(who)) {
            throw new ResponseStatusException(FORBIDDEN, "当前账号已失去客服权限");
        }
        var sessions = db.rows(select("joker_support_session", "id", "uid")
                .where(field("id").eq(id)).forUpdate());
        if (sessions.isEmpty()) throw new ResponseStatusException(NOT_FOUND, "客服会话不存在");
        long uid = sessions.getFirst().getLong("uid");
        // 以当前最新非系统消息 ID 作为来源键防重：写入系统转单提示后重复点击仍命中同一工单号
        var latestMsg = db.rows(select("joker_support_message", "id")
                .where(field("session_id").eq(id))
                .and(field("sender_type").ne("system"))
                .orderBy(field("id").desc()).limit(1));
        long sourceId = latestMsg.isEmpty() ? -id : latestMsg.getFirst().getLong("id");
        var existing = db.rows(select("joker_ops_case", "id")
                .where(field("source_kind").eq("chat_msg")).and(field("source_id").eq(sourceId)));
        if (!existing.isEmpty()) return Map.of("id", existing.getFirst().getLong("id"));
        Row ticket = Row.ofKey(RowKey.AUTO)
                .set("uid", uid)
                .set("room_code", roomCode)
                .set("room_kind", roomCode == null ? "friend" : roomKind)
                .set("category", category)
                .set("title", title)
                .set("description", description)
                .set("state", "open")
                .set("opened_by", who)
                .set("assignee", who)
                .set("source_kind", "chat_msg")
                .set("source_id", sourceId)
                .set("player_unread", 1);
        db.insert("joker_ops_case", ticket);
        long caseId = ticket.getLong("id");
        SupportCases.event(db, caseId, "客服转工单", who, "来自在线客服会话 #" + id + "：" + title, true);
        LocalDateTime now = LocalDateTime.now();
        String notice = "客服已为您创建工单 #" + caseId + "（" + category + "），您可在「我的工单」随时查看处理进度。";
        insertSystemNotice(id, notice, now, true);
        access.audit(who, "客服会话转工单", String.valueOf(caseId), "会话 #" + id + " / 玩家 " + uid);
        return Map.of("id", caseId);
    }

    /** 账号改名、停用、删除或撤销客服权限时同步移交/释放进行中的客服会话。 */
    static void handoff(FlexStore db, String previous, String next) {
        if (Objects.equals(previous, next)) return;
        var open = field("status").eq("open").and(field("assignee").eq(previous));
        var pending = db.rows(select("joker_support_session", "id").where(open).orderBy(field("id").asc()).forUpdate());
        if (pending.isEmpty()) return;
        var update = next == null ? new Row().setRaw("assignee", "NULL") : Row.of("assignee", next);
        db.update("joker_support_session", update, open);
    }

    /** 按时间升序拉取单会话消息：全量加载取最近 N 条后翻转，增量加载直接按 id > afterId 升序。 */
    private List<Row> fetchOrderedMessageRows(long sessionId, long afterId, int limit) {
        var q = select("joker_support_message", "id", "sender_type", "sender_name", "content", "created_at")
                .where(field("session_id").eq(sessionId));
        if (afterId > 0) {
            return db.rows(q.and(field("id").gt(afterId)).orderBy(field("id").asc()).limit(limit));
        }
        List<Row> rows = new ArrayList<>(db.rows(q.orderBy(field("id").desc()).limit(limit)));
        Collections.reverse(rows);
        return rows;
    }

    /** 向指定会话插入一条系统提示消息；可选同步刷新会话预览与玩家未读计数。 */
    private void insertSystemNotice(long sessionId, String notice, LocalDateTime now, boolean updateSessionSummary) {
        db.insert("joker_support_message", Row.of("session_id", sessionId)
                .set("sender_type", "system")
                .set("sender_name", "系统提示")
                .set("content", notice)
                .set("created_at", now));
        if (updateSessionSummary) {
            db.update("joker_support_session",
                    Row.of("last_message", notice)
                            .set("last_sender", "system")
                            .set("last_message_at", now)
                            .set("unread_for_staff", 0)
                            .setRaw("unread_for_player", field("unread_for_player").add(1)),
                    field("id").eq(sessionId));
        }
    }

    /** 锁定或首次创建玩家专属在线客服会话（单玩家单会话，便于历史连续追踪）。 */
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

    /** 单玩家每分钟最多发送 20 条在线咨询消息的滑动窗口限流，并定期清理过期空桶防止内存泄漏。 */
    private boolean allowChatSend(long uid) {
        long now = System.currentTimeMillis();
        long cutoff = now - 60_000L;
        if (chatRateWindow.size() > 1024) {
            chatRateWindow.entrySet().removeIf(entry -> {
                ArrayDeque<Long> q = entry.getValue();
                synchronized (q) {
                    while (!q.isEmpty() && q.peekFirst() < cutoff) q.pollFirst();
                    return q.isEmpty();
                }
            });
        }
        ArrayDeque<Long> window = chatRateWindow.computeIfAbsent(uid, k -> new ArrayDeque<>());
        synchronized (window) {
            while (!window.isEmpty() && window.peekFirst() < cutoff) {
                window.pollFirst();
            }
            if (window.size() >= MAX_CHAT_PER_MINUTE) return false;
            window.addLast(now);
            return true;
        }
    }

    /** 幂等重复消息不消耗玩家每分钟发送配额。 */
    private void refundChatRate(long uid) {
        ArrayDeque<Long> window = chatRateWindow.get(uid);
        if (window == null) return;
        synchronized (window) {
            if (!window.isEmpty()) window.pollLast();
            if (window.isEmpty()) chatRateWindow.remove(uid, window);
        }
    }

    /** 将数据库消息行转换为玩家客户端约定的驼峰结构。 */
    private static Map<String, Object> formatPlayerMessage(Row row) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", row.getLong("id"));
        m.put("senderType", Objects.toString(row.getString("sender_type"), "system"));
        m.put("senderName", Objects.toString(row.getString("sender_name"), ""));
        m.put("content", Objects.toString(row.getString("content"), ""));
        m.put("createdAt", SupportText.formatTime(row.get("created_at")));
        return m;
    }
}
