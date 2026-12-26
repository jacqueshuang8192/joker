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
import org.springframework.core.env.Environment;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/** 运营后台工单处理控制器：负责工单流转记录查询、反馈转单、认领指派、内部跟进与玩家公开回复。 */
@RestController
@RequestMapping("/ops/workbench/cases")
@RequiredArgsConstructor
public class SupportCases {
    private final FlexStore db;
    private final OperationsController access;
    private final Environment env;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private SupportQualityService supportQuality;

    @ModelAttribute
    void noCache(HttpServletResponse res) { res.setHeader("Cache-Control","no-store"); }

    /** 写入默认仅后台内部可见的工单流转事件。 */
    static void event(FlexStore db, long id, String action, String who, String detail) {
        event(db, id, action, who, detail, false);
    }

    /** 写入工单流转事件，通过 visibleToPlayer 控制是否同步展示在玩家客户端「我的工单」详情中。 */
    static void event(FlexStore db, long id, String action, String who, String detail, boolean visibleToPlayer) {
        db.insert("joker_ops_case_event",Row.of("case_id",id).set("action",action)
                .set("operator_name",who).set("detail",detail).set("visible_to_player",visibleToPlayer)
                .set("created_at", LocalDateTime.now(AgentDailyReports.BUSINESS_ZONE)));
    }

    /** 汇总工单队列实时统计指标（待处理、未分配、当前客服负责、玩家自助待处理、玩家新回复未读、已结单）。 */
    @GetMapping("/stats")
    public Map<String, Long> stats(HttpServletRequest req) {
        String who = access.permit(req, "tickets");
        long open = db.count(select("joker_ops_case", "id").where(field("state").eq("open")));
        long unclaimed = db.count(select("joker_ops_case", "id")
                .where(field("state").eq("open")).and(field("assignee").isNull()));
        long mine = db.count(select("joker_ops_case", "id")
                .where(field("state").eq("open")).and(field("assignee").eq(who)));
        long playerOpen = db.count(select("joker_ops_case", "id")
                .where(field("state").eq("open")).and(field("source_kind").in("player", "chat_msg")));
        long staffUnread = db.count(select("joker_ops_case", "id")
                .where(field("state").eq("open")).and(field("staff_unread").gt(0)));
        long resolved = db.count(select("joker_ops_case", "id").where(field("state").eq("resolved")));
        Map<String, Long> out = new LinkedHashMap<>();
        out.put("open", open);
        out.put("unclaimed", unclaimed);
        out.put("mine", mine);
        out.put("playerOpen", playerOpen);
        out.put("staffUnread", staffUnread);
        out.put("resolved", resolved);
        return out;
    }

    /** 查询单条工单完整信息，并在负责客服或未认领工单打开详情时自动清零客服侧未读计数（staff_unread）。 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    @GetMapping("/{id}")
    public Map<String, Object> detail(
            HttpServletRequest req,
            @PathVariable long id,
            @RequestParam(defaultValue = "true") boolean markRead) {
        String who = access.permit(req, "tickets");
        if (id <= 0) throw new ResponseStatusException(BAD_REQUEST);
        if (markRead) {
            var locked = db.rows(select("joker_ops_case", "id", "assignee", "staff_unread")
                    .where(field("id").eq(id)).forUpdate());
            if (locked.isEmpty()) throw new ResponseStatusException(NOT_FOUND, "未找到该工单");
            String assignee = locked.getFirst().getString("assignee");
            if ((assignee == null || assignee.equals(who))
                    && SupportText.nonNegativeInt(locked.getFirst().get("staff_unread")) > 0) {
                db.update("joker_ops_case", Row.of("staff_unread", 0), field("id").eq(id));
            }
        }
        var rows = db.list(select("joker_ops_case",
                "id", "uid", "room_code", "room_kind", "category", "title", "contact",
                "description", "state", "opened_by", "assignee", "source_kind", "source_id",
                "player_unread", "staff_unread", "created_at", "last_activity_at",
                "resolved_at", "resolved_by", "resolution")
                .where(field("id").eq(id)));
        if (rows.isEmpty()) throw new ResponseStatusException(NOT_FOUND, "未找到该工单");
        Map<String, Object> ticket = rows.getFirst();
        enrichCaseContext(req, ticket);
        return ticket;
    }

    /** 按权限附加关联俱乐部编号与原始崩溃日志堆栈，支撑工单详情工作台一键穿透核查。 */
    private void enrichCaseContext(HttpServletRequest req, Map<String, Object> ticket) {
        String roomCode = Objects.toString(ticket.get("room_code"), "").strip();
        String roomKind = Objects.toString(ticket.get("room_kind"), "friend").strip();
        if (!roomCode.isEmpty() && roomCode.matches("[1-9][0-9]{0,17}")) {
            Long activityId = null;
            if ("activity".equals(roomKind)) {
                activityId = Long.parseLong(roomCode);
            } else if ("douniu".equals(roomKind)) {
                // 仅经由已建索引 idx_t_free_game_activity_invite 反查活动主键，杜绝对 t_activity.invite_code 做无索引全表扫。
                var inviteRows = db.rows(select("t_free_game_activity", "activity_id")
                        .where(field("invite_code").eq(roomCode))
                        .orderBy(field("activity_id").desc()).limit(1));
                if (!inviteRows.isEmpty()) {
                    long resolved = inviteRows.getFirst().getLong("activity_id", 0L);
                    if (resolved > 0L) activityId = resolved;
                }
            }
            if (activityId != null && activityId > 0L) {
                var acts = db.rows(select("t_activity", "group_id")
                        .where(field("activity_id").eq(activityId)).limit(1));
                if (!acts.isEmpty()) {
                    int gid = acts.getFirst().getInt("group_id", 0);
                    if (gid > 0) ticket.put("linked_club_id", gid);
                }
            }
        }
        if ("game_message".equals(ticket.get("source_kind"))
                && ticket.get("source_id") instanceof Number sid
                && access.hasPermission(req, "system")) {
            var logs = db.rows(select("t_game_message", "level", "type", "msg", "date")
                    .where(field("id").eq(sid.longValue())));
            if (!logs.isEmpty()) {
                var logRow = logs.getFirst();
                ticket.put("source_crash_msg", Objects.toString(logRow.getString("msg"), ""));
                ticket.put("source_crash_level", logRow.getInt("level", 0));
                ticket.put("source_crash_date", logRow.get("date"));
            }
        }
    }

    /** 分页查询单条工单的全部流转历史（包含内部记录与玩家可见回复）。 */
    @GetMapping("/{id}/history")
    public List<Map<String,Object>> history(HttpServletRequest req,@PathVariable long id,@RequestParam(defaultValue="0") long before) {
        access.permit(req,"tickets");
        if (id<=0 || before<0) throw new ResponseStatusException(BAD_REQUEST);
        var q=select("joker_ops_case_event","id","action","operator_name","detail","visible_to_player","created_at").where(field("case_id").eq(id));
        if (before>0) q.and(field("id").lt(before));
        return db.list(q.orderBy(field("id").desc()).limit(51));
    }

    private List<String> operators() {
        var names=new TreeSet<String>();
        for (String name:List.of("admin","support"))
            if (env.getProperty("JOKER_OPS_"+name.toUpperCase(Locale.ROOT)+"_PASSWORD","").length()>=12) names.add(name);
        var rows=db.rows(select("joker_ops_account","login","joker_ops_role.permissions")
                .innerJoin("joker_ops_role").on(field("joker_ops_role.id").eq(field("role_id")))
                .where(field("enabled").eq(true)));
        for (var row:rows)
            if (Arrays.asList(row.getString("permissions").split(",")).contains("tickets")) names.add(row.getString("login"));
        return List.copyOf(names);
    }

    @GetMapping("/operators")
    public List<String> operators(HttpServletRequest req) {
        access.permit(req,"tickets");
        return operators();
    }

    public record Source(long id,String kind) {}
    @Transactional(isolation=Isolation.READ_COMMITTED)
    @PostMapping(value="/from-source",headers="X-Joker-Ops=1",consumes="application/json")
    public Map<String,Long> convert(HttpServletRequest req,@RequestBody Source source) {
        String who=access.permit(req,"tickets");
        if (source == null || source.id<=0 || source.kind == null || !Set.of("complaints", "feedback", "game_message").contains(source.kind))
            throw new ResponseStatusException(BAD_REQUEST,"未知的反馈来源");
        if ("game_message".equals(source.kind)) {
            access.permit(req, "system");
            var logs = db.rows(select("t_game_message", "uid", "level", "type", "msg")
                    .where(field("id").eq(source.id)).forUpdate());
            if (logs.isEmpty()) throw new ResponseStatusException(NOT_FOUND, "原始异常日志不存在");
            var existing = db.rows(select("joker_ops_case", "id")
                    .where(field("source_kind").eq("game_message")).and(field("source_id").eq(source.id)));
            if (!existing.isEmpty()) return Map.of("id", existing.getFirst().getLong("id"));
            var logRow = logs.getFirst();
            Long uid = logRow.getLong("uid");
            if (uid == null || uid <= 0) {
                throw new ResponseStatusException(BAD_REQUEST, "该异常日志未关联有效玩家 UID，无法直接转为玩家工单");
            }
            int level = logRow.getInt("level", 0);
            String title = "客户端异常上报 #" + source.id + (level > 0 ? (" · Level " + level) : "");
            String desc = SupportText.snippet(Objects.toString(logRow.getString("msg"), "客户端异常上报"), 950);
            LocalDateTime now = LocalDateTime.now(AgentDailyReports.BUSINESS_ZONE);
            var ticket = Row.ofKey(RowKey.AUTO)
                    .set("uid", uid)
                    .set("category", "其他问题")
                    .set("title", title)
                    .set("description", desc.isEmpty() ? title : desc)
                    .set("opened_by", who)
                    .set("source_kind", "game_message")
                    .set("source_id", source.id)
                    .set("staff_unread", 0)
                    .set("last_activity_at", now);
            db.insert("joker_ops_case", ticket);
            long id = ticket.getLong("id");
            String detail = "客户端异常日志 #" + source.id;
            event(db, id, "转为工单", who, detail);
            access.audit(who, "异常日志转工单", String.valueOf(id), detail);
            return Map.of("id", id);
        }
        boolean complaint=source.kind.equals("complaints");
        String text=complaint?"advice":"content";
        // 锁住原记录后再查工单。并发点击同一来源时，各经办人得到同一张工单。
        var records=db.rows(select(complaint?"ims_tpcomplaint":"t_feedback","user_id",text)
                .where(field("id").eq(source.id)).forUpdate());
        if(records.isEmpty()) throw new ResponseStatusException(NOT_FOUND,"原始记录不存在");
        var existing=db.rows(select("joker_ops_case","id").where(field("source_kind").eq(source.kind)).and(field("source_id").eq(source.id)));
        if(!existing.isEmpty()) return Map.of("id",existing.getFirst().getLong("id"));
        var original=records.getFirst();
        String category=complaint?"玩家投诉":"玩家反馈";
        LocalDateTime now = LocalDateTime.now(AgentDailyReports.BUSINESS_ZONE);
        var ticket=Row.ofKey(RowKey.AUTO).set("uid",original.getLong("user_id")).set("category",category)
                .set("description",Objects.toString(original.getString(text),"")).set("opened_by",who)
                .set("source_kind",source.kind).set("source_id",source.id)
                .set("staff_unread", 0).set("last_activity_at", now);
        db.insert("joker_ops_case",ticket);
        long id=ticket.getLong("id");
        String detail=category+" #"+source.id;
        event(db,id,"转为工单",who,detail);
        access.audit(who,"反馈转工单",String.valueOf(id),detail);
        return Map.of("id",id);
    }

    public record BatchGameMessagesInput(List<Long> ids) {}

    /** 批量将客户端异常日志转为客服工单（同时校验 tickets + system 权限，单次最多 20 条，主键升序加锁幂等去重）。 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    @PostMapping(value = "/from-game-messages", headers = "X-Joker-Ops=1", consumes = "application/json")
    public Map<String, Object> batchConvertGameMessages(HttpServletRequest req, @RequestBody BatchGameMessagesInput input) {
        String who = access.permit(req, "tickets");
        access.permit(req, "system");
        if (input == null || input.ids() == null || input.ids().isEmpty() || input.ids().size() > 20) {
            throw new ResponseStatusException(BAD_REQUEST, "单次批量转单的异常日志数须在 1 至 20 之间");
        }
        List<Long> sortedIds = input.ids().stream().filter(Objects::nonNull).distinct().sorted().toList();
        if (sortedIds.isEmpty() || sortedIds.stream().anyMatch(id -> id <= 0L)) {
            throw new ResponseStatusException(BAD_REQUEST, "包含无效的异常日志编号");
        }
        var lockedLogs = db.rows(select("t_game_message", "id", "uid", "level", "type", "msg")
                .where(field("id").in(sortedIds)).orderBy(field("id").asc()).forUpdate());
        Map<Long, Long> existingBySource = new HashMap<>();
        for (var ex : db.rows(select("joker_ops_case", "id", "source_id")
                .where(field("source_kind").eq("game_message")).and(field("source_id").in(sortedIds)))) {
            existingBySource.put(ex.getLong("source_id"), ex.getLong("id"));
        }
        LocalDateTime now = LocalDateTime.now(AgentDailyReports.BUSINESS_ZONE);
        List<Long> createdIds = new ArrayList<>();
        List<Long> existingIds = new ArrayList<>();
        int skippedInvalidUid = 0;
        for (var logRow : lockedLogs) {
            long sourceId = logRow.getLong("id");
            Long existingCaseId = existingBySource.get(sourceId);
            if (existingCaseId != null) {
                existingIds.add(existingCaseId);
                continue;
            }
            Long uid = logRow.getLong("uid");
            if (uid == null || uid <= 0L) {
                skippedInvalidUid++;
                continue;
            }
            int level = logRow.getInt("level", 0);
            String title = "客户端异常上报 #" + sourceId + (level > 0 ? (" · Level " + level) : "");
            String desc = SupportText.snippet(Objects.toString(logRow.getString("msg"), "客户端异常上报"), 950);
            var ticket = Row.ofKey(RowKey.AUTO)
                    .set("uid", uid)
                    .set("category", "其他问题")
                    .set("title", title)
                    .set("description", desc.isEmpty() ? title : desc)
                    .set("opened_by", who)
                    .set("source_kind", "game_message")
                    .set("source_id", sourceId)
                    .set("staff_unread", 0)
                    .set("last_activity_at", now);
            db.insert("joker_ops_case", ticket);
            long cid = ticket.getLong("id");
            event(db, cid, "转为工单", who, "批量客户端异常日志 #" + sourceId);
            createdIds.add(cid);
        }
        if (!createdIds.isEmpty()) {
            String summary = createdIds.stream().limit(10).map(id -> "#" + id)
                    .reduce((a, b) -> a + ", " + b).orElse("");
            if (createdIds.size() > 10) summary += " 等共 " + createdIds.size() + " 单";
            access.audit(who, "批量异常日志转工单", String.valueOf(createdIds.size()), summary);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("createdIds", createdIds);
        out.put("existingIds", existingIds);
        out.put("skippedInvalidUid", skippedInvalidUid);
        return out;
    }

    private Row openCase(long id) {
        var rows=db.rows(select("joker_ops_case","state","assignee").where(field("id").eq(id)).forUpdate());
        if(rows.isEmpty()) throw new ResponseStatusException(NOT_FOUND,"未找到该工单");
        var ticket=rows.getFirst();
        if(!"open".equals(ticket.getString("state"))) throw new ResponseStatusException(CONFLICT,"该工单已结单");
        return ticket;
    }

    /** 所有负责人变更都先锁目标岗位和账号，最后锁工单。撤权提交之后不能再指派给旧登录名。 */
    boolean lockEligibleOperator(String login) {
        if (login == null) return false;
        if (OperatorAccounts.BUILT_INS.contains(login)) {
            return !login.equals("finance") && env.getProperty("JOKER_OPS_"+login.toUpperCase(Locale.ROOT)+"_PASSWORD","").length()>=12;
        }
        var lookup=db.rows(select("joker_ops_account","id","role_id").where(field("login").eq(login)));
        if (lookup.isEmpty()) return false;
        long role=lookup.getFirst().getLong("role_id");
        var roles=db.rows(select("joker_ops_role","permissions").where(field("id").eq(role)).forUpdate());
        if (roles.isEmpty() || !Arrays.asList(roles.getFirst().getString("permissions").split(",")).contains("tickets")) return false;
        return !db.rows(select("joker_ops_account","id").where(field("id").eq(lookup.getFirst().getLong("id")))
                .and(field("role_id").eq(role)).and(field("login").eq(login)).and(field("enabled").eq(true)).forUpdate()).isEmpty();
    }

    /** 调用方已锁住受影响岗位。历史结单署名、既有事件与操作者名称均为当时快照。 */
    static void handoff(FlexStore db,String previous,String next,String who,String reason) {
        if (Objects.equals(previous,next)) return;
        var open=field("state").eq("open").and(field("assignee").eq(previous));
        var pending=db.rows(select("joker_ops_case","id").where(open).orderBy(field("id").asc()).forUpdate());
        if (pending.isEmpty()) return;
        var update=next==null ? new Row().setRaw("assignee","NULL") : Row.of("assignee",next);
        db.update("joker_ops_case",update,open);
        String detail=reason+"："+previous+" → "+Objects.toString(next,"待认领");
        for (var row:pending)
            event(db,row.getLong("id"),next==null?"释放工单":"负责人改名",who,detail);
    }

    public record BatchClaimInput(List<Long> ids) {}

    /** 批量认领待分配工单（单次最多 50 张，按主键升序加锁防死锁，跳过已被他人抢先认领或已结单工单）。 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    @PostMapping(value = "/batch-claim", headers = "X-Joker-Ops=1", consumes = "application/json")
    public Map<String, Object> batchClaim(HttpServletRequest req, @RequestBody BatchClaimInput input) {
        String who = access.permit(req, "tickets");
        if (input == null || input.ids() == null || input.ids().isEmpty() || input.ids().size() > 50) {
            throw new ResponseStatusException(BAD_REQUEST, "单次批量认领工单数须在 1 至 50 之间");
        }
        List<Long> sortedIds = input.ids().stream().filter(Objects::nonNull).distinct().sorted().toList();
        if (sortedIds.isEmpty() || sortedIds.stream().anyMatch(cid -> cid <= 0)) {
            throw new ResponseStatusException(BAD_REQUEST, "包含无效的工单编号");
        }
        if (!lockEligibleOperator(who)) {
            throw new ResponseStatusException(BAD_REQUEST, "当前账号不具备可指派的客服权限");
        }
        var locked = db.rows(select("joker_ops_case", "id", "state", "assignee")
                .where(field("id").in(sortedIds)).orderBy(field("id").asc()).forUpdate());
        LocalDateTime now = LocalDateTime.now(AgentDailyReports.BUSINESS_ZONE);
        List<Long> claimedIds = new ArrayList<>();
        for (var row : locked) {
            long cid = row.getLong("id");
            if ("open".equals(row.getString("state")) && row.getString("assignee") == null) {
                db.update("joker_ops_case",
                        Row.of("assignee", who).set("last_activity_at", now),
                        field("id").eq(cid));
                event(db, cid, "认领", who, "未分配 → " + who);
                claimedIds.add(cid);
            }
        }
        if (!claimedIds.isEmpty()) {
            String summary = claimedIds.stream().limit(12).map(id -> "#" + id)
                    .reduce((a, b) -> a + ", " + b).orElse("");
            if (claimedIds.size() > 12) summary += " 等共 " + claimedIds.size() + " 单";
            access.audit(who, "批量认领工单", String.valueOf(claimedIds.size()), summary);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("claimed", claimedIds.size());
        out.put("skipped", sortedIds.size() - claimedIds.size());
        out.put("claimedIds", claimedIds);
        return out;
    }

    public record BatchAssignInput(List<Long> ids, String next) {}

    /** 批量改派或释放进行中工单（单次最多 50 张，按角色/账号 -> 工单主键升序加锁防死锁，next 为空表示释放回待认领池）。 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    @PostMapping(value = "/batch-assign", headers = "X-Joker-Ops=1", consumes = "application/json")
    public Map<String, Object> batchAssign(HttpServletRequest req, @RequestBody BatchAssignInput input) {
        String who = access.permit(req, "tickets");
        if (input == null || input.ids() == null || input.ids().isEmpty() || input.ids().size() > 50) {
            throw new ResponseStatusException(BAD_REQUEST, "单次批量指派工单数须在 1 至 50 之间");
        }
        List<Long> sortedIds = input.ids().stream().filter(Objects::nonNull).distinct().sorted().toList();
        if (sortedIds.isEmpty() || sortedIds.stream().anyMatch(cid -> cid <= 0)) {
            throw new ResponseStatusException(BAD_REQUEST, "包含无效的工单编号");
        }
        String target = (input.next() == null || input.next().isBlank()) ? null : input.next().strip();
        if (target != null && !lockEligibleOperator(target)) {
            throw new ResponseStatusException(BAD_REQUEST, "请指定有客服权限的在用账号");
        }
        var locked = db.rows(select("joker_ops_case", "id", "state", "assignee")
                .where(field("id").in(sortedIds)).orderBy(field("id").asc()).forUpdate());
        LocalDateTime now = LocalDateTime.now(AgentDailyReports.BUSINESS_ZONE);
        List<Long> updatedIds = new ArrayList<>();
        for (var row : locked) {
            long cid = row.getLong("id");
            if (!"open".equals(row.getString("state"))) continue;
            String current = row.getString("assignee");
            if (Objects.equals(current, target)) continue;
            Row update = target == null
                    ? new Row().setRaw("assignee", "NULL").set("last_activity_at", now)
                    : Row.of("assignee", target).set("last_activity_at", now);
            db.update("joker_ops_case", update, field("id").eq(cid));
            String action = target == null ? "释放工单" : (current == null && target.equals(who) ? "认领" : "指派");
            String detail = Objects.toString(current, "未分配") + " → " + Objects.toString(target, "未分配");
            event(db, cid, action, who, detail);
            updatedIds.add(cid);
        }
        if (!updatedIds.isEmpty()) {
            String targetLabel = target == null ? "释放回待认领池" : ("→ " + target);
            String summary = targetLabel + " · " + updatedIds.stream().limit(12).map(id -> "#" + id)
                    .reduce((a, b) -> a + ", " + b).orElse("");
            if (updatedIds.size() > 12) summary += " 等共 " + updatedIds.size() + " 单";
            access.audit(who, "批量指派工单", String.valueOf(updatedIds.size()), summary);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("updated", updatedIds.size());
        out.put("skipped", sortedIds.size() - updatedIds.size());
        out.put("target", target);
        out.put("updatedIds", updatedIds);
        return out;
    }

    public record Assignment(String previous,String next) {}
    @Transactional(isolation=Isolation.READ_COMMITTED)
    @PostMapping(value="/{id}/assignment",headers="X-Joker-Ops=1",consumes="application/json")
    public void assign(HttpServletRequest req,@PathVariable long id,@RequestBody Assignment change) {
        String who=access.permit(req,"tickets");
        if (change == null) throw new ResponseStatusException(BAD_REQUEST, "缺少指派参数");
        String target = (change.next == null || change.next.isBlank()) ? null : change.next.strip();
        if (target != null && !lockEligibleOperator(target)) {
            throw new ResponseStatusException(BAD_REQUEST, "请指定有客服权限的在用账号");
        }
        var ticket=openCase(id);
        String current=ticket.getString("assignee");
        if(Objects.equals(target, current)) return;
        if(!Objects.equals(change.previous,current)) throw new ResponseStatusException(CONFLICT,"负责人已变更，请刷新后重试");
        Row update = target == null
                ? new Row().setRaw("assignee", "NULL").set("last_activity_at", LocalDateTime.now(AgentDailyReports.BUSINESS_ZONE))
                : Row.of("assignee", target).set("last_activity_at", LocalDateTime.now(AgentDailyReports.BUSINESS_ZONE));
        db.update("joker_ops_case", update, field("id").eq(id));
        String action = target == null ? "释放工单" : (current == null && target.equals(who) ? "认领" : "指派");
        String detail = Objects.toString(current, "未分配") + " → " + Objects.toString(target, "未分配");
        event(db,id,action,who,detail);
        access.audit(who, target == null ? "工单指派" : ("工单" + action), String.valueOf(id), detail);
    }

    public record Note(String text) {}
    @Transactional
    @PostMapping(value="/{id}/notes",headers="X-Joker-Ops=1",consumes="application/json")
    public void note(HttpServletRequest req,@PathVariable long id,@RequestBody Note input) {
        String who=access.permit(req,"tickets");
        String cleaned = input == null ? null : SupportText.cleanMessage(input.text, 1, 500);
        if(cleaned==null) throw new ResponseStatusException(BAD_REQUEST,"跟进记录须为 1 至 500 字");
        openCase(id);
        event(db,id,"跟进",who,cleaned,false);
        db.update("joker_ops_case", Row.of("last_activity_at", LocalDateTime.now(AgentDailyReports.BUSINESS_ZONE)), field("id").eq(id));
        access.audit(who,"工单跟进",String.valueOf(id),"已添加处理记录");
    }

    /** 向玩家发送对玩家可见的工单公开回复（未分配工单自动认领），清零客服侧未读并累加玩家端工单未读提醒。 */
    @Transactional(isolation=Isolation.READ_COMMITTED)
    @PostMapping(value="/{id}/reply",headers="X-Joker-Ops=1",consumes="application/json")
    public void replyPlayer(HttpServletRequest req,@PathVariable long id,@RequestBody Note input) {
        String who=access.permit(req,"tickets");
        String text = input == null ? null : SupportText.cleanMessage(input.text, 1, 500);
        if(text==null)
            throw new ResponseStatusException(BAD_REQUEST,"回复内容须为 1 至 500 字");
        boolean canClaim = lockEligibleOperator(who);
        var ticket = openCase(id);
        Row update = new Row()
                .set("staff_unread", 0)
                .set("last_activity_at", LocalDateTime.now(AgentDailyReports.BUSINESS_ZONE))
                .setRaw("player_unread",field("player_unread").add(1));
        if (ticket.getString("assignee") == null && canClaim) {
            update.set("assignee", who);
            event(db, id, "认领", who, "未分配 → " + who, false);
        }
        event(db,id,"客服回复",who,text,true);
        db.update("joker_ops_case",update,field("id").eq(id));
        access.audit(who,"工单回复玩家",String.valueOf(id),SupportText.snippet(text,120));
    }

    /** 重新开启已结单工单（如玩家二次申诉或需补充核查），清空结单快照并通知玩家。 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    @PostMapping(value = "/{id}/reopen", headers = "X-Joker-Ops=1", consumes = "application/json")
    public void reopen(HttpServletRequest req, @PathVariable long id, @RequestBody Note input) {
        String who = access.permit(req, "tickets");
        String reason = input == null ? null : SupportText.cleanMessage(input.text, 1, 500);
        if (reason == null) {
            throw new ResponseStatusException(BAD_REQUEST, "请填写 1 至 500 字的重开说明");
        }
        // 严格遵循“先按确定顺序锁角色/账号，再锁工单行”的锁序，避免与 OperatorAccounts 岗位变更发生 AB-BA 死锁。
        var peek = db.rows(select("joker_ops_case", "assignee").where(field("id").eq(id)));
        if (peek.isEmpty()) throw new ResponseStatusException(NOT_FOUND, "未找到该工单");
        String peekAssignee = peek.getFirst().getString("assignee");
        var candidates = new TreeSet<String>();
        candidates.add(who);
        if (peekAssignee != null && !peekAssignee.isBlank()) candidates.add(peekAssignee);
        Map<String, Boolean> eligible = new HashMap<>();
        for (String login : candidates) {
            eligible.put(login, lockEligibleOperator(login));
        }
        boolean canClaim = Boolean.TRUE.equals(eligible.get(who));
        var rows = db.rows(select("joker_ops_case", "state", "assignee").where(field("id").eq(id)).forUpdate());
        if (rows.isEmpty()) throw new ResponseStatusException(NOT_FOUND, "未找到该工单");
        var ticket = rows.getFirst();
        if (!"resolved".equals(ticket.getString("state"))) {
            throw new ResponseStatusException(CONFLICT, "仅已结单工单可重新开启");
        }
        String currentAssignee = ticket.getString("assignee");
        if (currentAssignee != null && !eligible.containsKey(currentAssignee)) {
            throw new ResponseStatusException(CONFLICT, "工单负责人状态刚发生变更，请刷新后重试");
        }
        LocalDateTime now = LocalDateTime.now(AgentDailyReports.BUSINESS_ZONE);
        Row update = new Row()
                .set("state", "open")
                .setRaw("resolved_at", "NULL")
                .setRaw("resolved_by", "NULL")
                .setRaw("resolution", "NULL")
                .set("staff_unread", 0)
                .set("last_activity_at", now)
                .setRaw("player_unread", field("player_unread").add(1));
        boolean currentInvalid = currentAssignee != null && !Boolean.TRUE.equals(eligible.get(currentAssignee));
        if ((currentAssignee == null || currentInvalid) && canClaim) {
            update.set("assignee", who);
        } else if (currentInvalid) {
            update.setRaw("assignee", "NULL");
        }
        db.update("joker_ops_case", update, field("id").eq(id));
        event(db, id, "重开工单", who, reason, true);
        access.audit(who, "重开工单", String.valueOf(id), SupportText.snippet(reason, 120));
    }

    /** 客服服务质量、重开/乒乓转派、快捷话术采纳与历史反馈/投诉转化漏斗（零财务表，100% support 安全）。 */
    @GetMapping("/quality")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String, Object> quality(HttpServletRequest req,
                                       @RequestParam(defaultValue = "14") int days,
                                       @RequestParam(defaultValue = "false") boolean refresh) {
        access.permit(req, "tickets");
        if (supportQuality == null) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "客服质量分析服务未就绪");
        return supportQuality.analyze(days, refresh);
    }

    /** 导出客服服务质量、重开转派、重复进线、反馈转化或话术采纳 CSV（零财务表）。 */
    @GetMapping("/quality.csv")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public void exportQuality(HttpServletRequest req, HttpServletResponse res,
                              @RequestParam(defaultValue = "14") int days,
                              @RequestParam(defaultValue = "rework") String section) throws java.io.IOException {
        String who = access.permit(req, "tickets");
        if (supportQuality == null) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "客服质量分析服务未就绪");
        SupportQualityService.validateCsvSection(section);
        Map<String, Object> data = supportQuality.analyze(days, false);
        var out = CsvExport.begin(res, "support-quality-" + section.strip() + "-" + days + "d.csv");
        supportQuality.writeCsv(out, section, data);
        access.auditNewTx(who, "导出客服质量与反馈转化报表", section.strip() + "/" + days + "d", "days=" + days);
    }
}
