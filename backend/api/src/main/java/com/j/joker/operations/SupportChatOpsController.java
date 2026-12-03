package com.j.joker.operations;

import static com.j.joker.datasource.FlexStore.field;
import static com.j.joker.datasource.FlexStore.select;
import static org.springframework.http.HttpStatus.*;

import com.j.joker.datasource.FlexStore;
import com.mybatisflex.core.row.Row;
import com.mybatisflex.core.row.RowKey;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.LocalDateTime;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/** 运营后台在线客服接待台：会话队列、实时回复、认领转派、结单及一键转工单。 */
@RestController
@RequestMapping("/ops/workbench/chat")
@RequiredArgsConstructor
public class SupportChatOpsController {
    private final FlexStore db;
    private final OperationsController access;
    private final SupportCases supportCases;

    @ModelAttribute
    void noCache(HttpServletResponse res) {
        res.setHeader("Cache-Control", "no-store");
    }

    public record ReplyInput(String content) {}

    public record StatusInput(String status) {}

    public record ConvertCaseInput(String category, String title, String description, String roomKind, String roomCode) {}

    /** 会话列表（支持按状态、归属范围、玩家 UID/昵称检索与未读统计）。 */
    @GetMapping("/sessions")
    public Map<String, Object> sessions(
            HttpServletRequest req,
            @RequestParam(defaultValue = "open") String status,
            @RequestParam(defaultValue = "all") String scope,
            @RequestParam(defaultValue = "") String key,
            @RequestParam(defaultValue = "50") int limit) {
        String who = access.permit(req, "tickets");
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
            var cond = field("t_user.nick_name").like(trimmed);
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
            row.put("last_message_at", PlayerSupportController.formatTime(row.get("last_message_at")));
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

    /** 拉取单个客服会话的完整或增量消息，并在客服打开阅读时清零客服未读数。 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    @GetMapping("/sessions/{id}/messages")
    public Map<String, Object> messages(
            HttpServletRequest req,
            @PathVariable long id,
            @RequestParam(defaultValue = "0") long afterId,
            @RequestParam(defaultValue = "true") boolean markRead) {
        access.permit(req, "tickets");
        if (id <= 0 || afterId < 0) throw new ResponseStatusException(BAD_REQUEST);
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
        session.put("last_message_at", PlayerSupportController.formatTime(session.get("last_message_at")));
        if (markRead && session.get("unread_for_staff") instanceof Number n && n.intValue() > 0) {
            db.update("joker_support_session", Row.of("unread_for_staff", 0), field("id").eq(id));
            session.put("unread_for_staff", 0);
        }
        var q = select("joker_support_message", "id", "sender_type", "sender_name", "content", "created_at")
                .where(field("session_id").eq(id));
        List<Map<String, Object>> rows;
        if (afterId > 0) {
            rows = db.list(q.and(field("id").gt(afterId)).orderBy(field("id").asc()).limit(100));
        } else {
            rows = new ArrayList<>(db.list(q.orderBy(field("id").desc()).limit(100)));
            Collections.reverse(rows);
        }
        long lastId = afterId;
        for (var row : rows) {
            long msgId = ((Number) row.get("id")).longValue();
            if (msgId > lastId) lastId = msgId;
            row.put("created_at", PlayerSupportController.formatTime(row.get("created_at")));
        }
        return Map.of("session", session, "messages", rows, "lastId", lastId);
    }

    /** 客服在线回复玩家（未分配会话自动由当前客服认领，未读数累加到玩家端）。 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    @PostMapping(value = "/sessions/{id}/reply", headers = "X-Joker-Ops=1", consumes = "application/json")
    public Map<String, Object> reply(HttpServletRequest req, @PathVariable long id, @RequestBody ReplyInput input) {
        String who = access.permit(req, "tickets");
        if (id <= 0 || input == null || input.content() == null) {
            throw new ResponseStatusException(BAD_REQUEST, "请输入回复内容");
        }
        String content = input.content().replace("\r\n", "\n").replace('\r', '\n').trim();
        if (content.isEmpty() || content.length() > 1000
                || content.chars().anyMatch(c -> Character.isISOControl(c) && c != '\n')) {
            throw new ResponseStatusException(BAD_REQUEST, "回复内容须为 1 至 1000 字");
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
                        .set("last_message", PlayerSupportController.snippet(content, 200))
                        .set("last_sender", "staff")
                        .set("last_message_at", now)
                        .set("unread_for_staff", 0)
                        .setRaw("unread_for_player", field("unread_for_player").add(1)),
                field("id").eq(id));
        access.audit(who, "客服在线回复", "玩家 " + session.getLong("uid"), PlayerSupportController.snippet(content, 120));
        return Map.of(
                "id", msg.getLong("id"),
                "sender_type", "staff",
                "sender_name", who,
                "content", content,
                "created_at", PlayerSupportController.DATE.format(now),
                "assignee", nextAssignee);
    }

    /** 认领或转派客服会话，复用工单同一套在用客服权限校验。 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    @PostMapping(value = "/sessions/{id}/assignment", headers = "X-Joker-Ops=1", consumes = "application/json")
    public void assign(HttpServletRequest req, @PathVariable long id, @RequestBody SupportCases.Assignment change) {
        String who = access.permit(req, "tickets");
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

    /** 结束或重新开启在线客服会话。 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    @PostMapping(value = "/sessions/{id}/status", headers = "X-Joker-Ops=1", consumes = "application/json")
    public void changeStatus(HttpServletRequest req, @PathVariable long id, @RequestBody StatusInput input) {
        String who = access.permit(req, "tickets");
        if (id <= 0 || input == null || !Set.of("open", "closed").contains(input.status())) {
            throw new ResponseStatusException(BAD_REQUEST, "会话状态无效");
        }
        var rows = db.rows(select("joker_support_session", "id", "uid", "status")
                .where(field("id").eq(id)).forUpdate());
        if (rows.isEmpty()) throw new ResponseStatusException(NOT_FOUND, "客服会话不存在");
        if (input.status().equals(rows.getFirst().getString("status"))) return;
        LocalDateTime now = LocalDateTime.now();
        String notice = "closed".equals(input.status())
                ? "本次客服接待已结束，如仍有疑问可直接发送消息继续咨询。"
                : "客服已重新开启会话，为您继续跟进。";
        db.insert("joker_support_message", Row.of("session_id", id)
                .set("sender_type", "system")
                .set("sender_name", "系统提示")
                .set("content", notice)
                .set("created_at", now));
        db.update("joker_support_session",
                Row.of("status", input.status())
                        .set("last_message", notice)
                        .set("last_sender", "system")
                        .set("last_message_at", now)
                        .set("unread_for_staff", 0),
                field("id").eq(id));
        access.audit(who, "closed".equals(input.status()) ? "结束客服会话" : "重开客服会话",
                String.valueOf(id), "玩家 " + rows.getFirst().getLong("uid"));
    }

    /** 将在线客服会话一键转为正式工单，并在聊天窗同步告知玩家工单号。 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    @PostMapping(value = "/sessions/{id}/to-case", headers = "X-Joker-Ops=1", consumes = "application/json")
    public Map<String, Long> convertToCase(HttpServletRequest req, @PathVariable long id, @RequestBody ConvertCaseInput input) {
        String who = access.permit(req, "tickets");
        if (id <= 0 || input == null) throw new ResponseStatusException(BAD_REQUEST, "请填写工单信息");
        String category = input.category() == null ? "" : input.category().trim();
        if (!OperationsRecords.CASE_CATEGORIES.contains(category)) {
            throw new ResponseStatusException(BAD_REQUEST, "工单类别无效");
        }
        String description = input.description() == null ? "" : input.description().trim();
        if (description.isEmpty() || description.length() > 1000) {
            throw new ResponseStatusException(BAD_REQUEST, "情况说明须为 1 至 1000 字");
        }
        String title = input.title() == null || input.title().isBlank()
                ? PlayerSupportController.snippet(description, 32)
                : input.title().trim();
        if (title.length() > 100) throw new ResponseStatusException(BAD_REQUEST, "工单标题不能超过 100 字");
        String roomCode = input.roomCode() == null || input.roomCode().isBlank() ? null : input.roomCode().trim();
        String roomKind = input.roomKind() == null || input.roomKind().isBlank() ? "friend" : input.roomKind().trim();
        if (roomCode != null && !OperationsRooms.validReference(roomKind, roomCode)) {
            throw new ResponseStatusException(BAD_REQUEST, "关联牌桌编号格式无效");
        }
        var sessions = db.rows(select("joker_support_session", "id", "uid")
                .where(field("id").eq(id)).forUpdate());
        if (sessions.isEmpty()) throw new ResponseStatusException(NOT_FOUND, "客服会话不存在");
        long uid = sessions.getFirst().getLong("uid");
        var latestMsg = db.rows(select("joker_support_message", "id")
                .where(field("session_id").eq(id)).orderBy(field("id").desc()).limit(1));
        Long sourceId = latestMsg.isEmpty() ? null : latestMsg.getFirst().getLong("id");
        if (sourceId != null) {
            var existing = db.rows(select("joker_ops_case", "id")
                    .where(field("source_kind").eq("chat_msg")).and(field("source_id").eq(sourceId)));
            if (!existing.isEmpty()) return Map.of("id", existing.getFirst().getLong("id"));
        }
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
        db.insert("joker_support_message", Row.of("session_id", id)
                .set("sender_type", "system")
                .set("sender_name", "系统提示")
                .set("content", notice)
                .set("created_at", now));
        db.update("joker_support_session",
                Row.of("last_message", notice)
                        .set("last_sender", "system")
                        .set("last_message_at", now)
                        .set("unread_for_staff", 0)
                        .setRaw("unread_for_player", field("unread_for_player").add(1)),
                field("id").eq(id));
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
}
