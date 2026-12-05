package com.j.joker.operations;

import static com.j.joker.datasource.FlexStore.field;
import static com.j.joker.datasource.FlexStore.select;
import static org.springframework.http.HttpStatus.*;

import com.j.joker.datasource.FlexStore;
import com.mybatisflex.core.row.Row;
import com.mybatisflex.core.row.RowKey;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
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

    @ModelAttribute
    void noCache(HttpServletResponse res) { res.setHeader("Cache-Control","no-store"); }

    /** 写入默认仅后台内部可见的工单流转事件。 */
    static void event(FlexStore db, long id, String action, String who, String detail) {
        event(db, id, action, who, detail, false);
    }

    /** 写入工单流转事件，通过 visibleToPlayer 控制是否同步展示在玩家客户端「我的工单」详情中。 */
    static void event(FlexStore db, long id, String action, String who, String detail, boolean visibleToPlayer) {
        db.insert("joker_ops_case_event",Row.of("case_id",id).set("action",action)
                .set("operator_name",who).set("detail",detail).set("visible_to_player",visibleToPlayer));
    }

    /** 汇总工单队列实时统计指标（待处理、未分配、当前客服负责、玩家自助待处理、已结单）。 */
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
        long resolved = db.count(select("joker_ops_case", "id").where(field("state").eq("resolved")));
        return Map.of(
                "open", open,
                "unclaimed", unclaimed,
                "mine", mine,
                "playerOpen", playerOpen,
                "resolved", resolved);
    }

    /** 查询单条工单完整信息，供一体化详情处理台刷新状态与负责人。 */
    @GetMapping("/{id}")
    public Map<String, Object> detail(HttpServletRequest req, @PathVariable long id) {
        access.permit(req, "tickets");
        if (id <= 0) throw new ResponseStatusException(BAD_REQUEST);
        var rows = db.list(select("joker_ops_case",
                "id", "uid", "room_code", "room_kind", "category", "title", "contact",
                "description", "state", "opened_by", "assignee", "source_kind", "source_id",
                "player_unread", "created_at", "resolved_at", "resolved_by", "resolution")
                .where(field("id").eq(id)));
        if (rows.isEmpty()) throw new ResponseStatusException(NOT_FOUND, "未找到该工单");
        return rows.getFirst();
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
        if (source.id<=0 || !("complaints".equals(source.kind) || "feedback".equals(source.kind)))
            throw new ResponseStatusException(BAD_REQUEST,"未知的反馈来源");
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
        var ticket=Row.ofKey(RowKey.AUTO).set("uid",original.getLong("user_id")).set("category",category)
                .set("description",Objects.toString(original.getString(text),"")).set("opened_by",who)
                .set("source_kind",source.kind).set("source_id",source.id);
        db.insert("joker_ops_case",ticket);
        long id=ticket.getLong("id");
        String detail=category+" #"+source.id;
        event(db,id,"转为工单",who,detail);
        access.audit(who,"反馈转工单",String.valueOf(id),detail);
        return Map.of("id",id);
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

    public record Assignment(String previous,String next) {}
    @Transactional(isolation=Isolation.READ_COMMITTED)
    @PostMapping(value="/{id}/assignment",headers="X-Joker-Ops=1",consumes="application/json")
    public void assign(HttpServletRequest req,@PathVariable long id,@RequestBody Assignment change) {
        String who=access.permit(req,"tickets");
        if(!lockEligibleOperator(change.next)) throw new ResponseStatusException(BAD_REQUEST,"请指定有客服权限的在用账号");
        var ticket=openCase(id);
        String current=ticket.getString("assignee");
        if(change.next.equals(current)) return;
        if(!Objects.equals(change.previous,current)) throw new ResponseStatusException(CONFLICT,"负责人已变更，请刷新后重试");
        db.update("joker_ops_case",Row.of("assignee",change.next),field("id").eq(id));
        String action=current==null && change.next.equals(who)?"认领":"指派";
        String detail=Objects.toString(current,"未分配")+" → "+change.next;
        event(db,id,action,who,detail);
        access.audit(who,"工单"+action,String.valueOf(id),detail);
    }

    public record Note(String text) {}
    @Transactional
    @PostMapping(value="/{id}/notes",headers="X-Joker-Ops=1",consumes="application/json")
    public void note(HttpServletRequest req,@PathVariable long id,@RequestBody Note input) {
        String who=access.permit(req,"tickets");
        if(input.text==null||input.text.isBlank()||input.text.length()>500) throw new ResponseStatusException(BAD_REQUEST,"跟进记录须为 1 至 500 字");
        openCase(id);
        event(db,id,"跟进",who,input.text.strip(),false);
        access.audit(who,"工单跟进",String.valueOf(id),"已添加处理记录");
    }

    /** 向玩家发送对玩家可见的工单公开回复，并累加玩家端工单未读提醒。 */
    @Transactional(isolation=Isolation.READ_COMMITTED)
    @PostMapping(value="/{id}/reply",headers="X-Joker-Ops=1",consumes="application/json")
    public void replyPlayer(HttpServletRequest req,@PathVariable long id,@RequestBody Note input) {
        String who=access.permit(req,"tickets");
        if(input==null||input.text==null||input.text.isBlank()||input.text.length()>500)
            throw new ResponseStatusException(BAD_REQUEST,"回复内容须为 1 至 500 字");
        String text=input.text.strip();
        openCase(id);
        event(db,id,"客服回复",who,text,true);
        db.update("joker_ops_case",new Row().setRaw("player_unread",field("player_unread").add(1)),field("id").eq(id));
        access.audit(who,"工单回复玩家",String.valueOf(id),SupportText.snippet(text,120));
    }
}
