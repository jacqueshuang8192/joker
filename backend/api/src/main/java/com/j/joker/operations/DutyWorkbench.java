package com.j.joker.operations;

import static com.j.joker.datasource.FlexStore.field;
import static com.j.joker.datasource.FlexStore.select;
import static com.mybatisflex.core.query.QueryMethods.now;
import static org.springframework.http.HttpStatus.*;

import com.j.joker.datasource.FlexStore;
import com.j.joker.mapper.DutyMapper;
import com.mybatisflex.core.row.Row;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.core.env.Environment;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/ops/workbench/duty/{kind}")
@RequiredArgsConstructor
public class DutyWorkbench {
    private static final String FOLLOW="joker_ops_duty_follow";
    private final FlexStore db;
    private final DutyMapper mapper;
    private final OperationsController access;
    private final Environment env;

    @ModelAttribute void noCache(HttpServletResponse res) { res.setHeader("Cache-Control","no-store"); }

    private record Queue(String read,String write) {}
    private static final Map<String,Queue> QUEUES=Map.of(
            "cases",new Queue("tickets","tickets"),"unassigned",new Queue("ledger","financeWrite"),
            "recon",new Queue("ledger","financeWrite"),"redemptions",new Queue("content","fulfill"));

    private DutyMapper.Filter filter(HttpServletRequest req,String kind,String scope,Long before,Long id,boolean write) {
        var user=access.session(req);
        var queue=QUEUES.get(kind);
        if(queue==null) throw new ResponseStatusException(NOT_FOUND);
        if(write ? !user.permissions().contains(queue.write):
                (!user.permissions().contains(queue.read) && !user.permissions().contains(queue.write))) throw new ResponseStatusException(FORBIDDEN);
        if(!Set.of("all","mine","unclaimed","stale").contains(scope) || (before!=null&&before<=0) || (id!=null&&id<=0))
            throw new ResponseStatusException(BAD_REQUEST);
        return new DutyMapper.Filter(kind,scope,user.username(),queue.write,
                env.getProperty("JOKER_OPS_ADMIN_PASSWORD","").length()>=12,
                env.getProperty("JOKER_OPS_FINANCE_PASSWORD","").length()>=12,before,id);
    }

    @GetMapping
    public List<Map<String,Object>> pending(HttpServletRequest req,@PathVariable String kind,
            @RequestParam(defaultValue="all") String scope,@RequestParam(required=false) Long before) {
        return mapper.pending(filter(req,kind,scope,before,null,false));
    }

    /** 撤销经办权限后永久释放对应待办，重新启用账号或恢复岗位不会使旧认领复活。 */
    static void releaseLostAccess(FlexStore db,long account,Set<String> permissions) {
        var kinds=QUEUES.entrySet().stream().filter(entry->!entry.getKey().equals("cases")
                && !permissions.contains(entry.getValue().write)).map(Map.Entry::getKey).toList();
        if(kinds.isEmpty()) return;
        var values=new Row().setRaw("owner_id","NULL").setRaw("revision",field("revision").add(1));
        db.update(FOLLOW,values,field("owner_id").eq(account).and(field("kind").in(kinds)));
    }

    /** 与账号管理使用相同锁序。撤权事务提交后，旧会话不能再为自己登记一笔新认领。 */
    private long lockOperator(HttpServletRequest req,DutyMapper.Filter filter) {
        if(filter.login().equals("admin")) return -1;
        if(filter.login().equals("finance")) return -3;
        var session=req.getSession(false);
        long id=((Number)session.getAttribute("joker.operatorId")).longValue();
        var account=field("id").eq(id);
        var roles=db.rows(select("joker_ops_account","role_id").where(account));
        if(roles.isEmpty()) throw new ResponseStatusException(UNAUTHORIZED);
        long role=roles.getFirst().getLong("role_id");
        var grants=db.rows(select("joker_ops_role","permissions").where(field("id").eq(role)).forUpdate());
        if(grants.isEmpty() || !List.of(grants.getFirst().getString("permissions").split(",")).contains(filter.writer()))
            throw new ResponseStatusException(FORBIDDEN);
        var current=db.rows(select("joker_ops_account","id").where(account).and(field("role_id").eq(role))
                .and(field("revision").eq(session.getAttribute("joker.revision"))).and(field("enabled").eq(true)).forUpdate());
        if(current.isEmpty()) throw new ResponseStatusException(UNAUTHORIZED);
        return id;
    }

    public record Handoff(String action,long revision,String note) {}

    @Transactional(isolation=Isolation.READ_COMMITTED)
    @PostMapping(value="/{id}/handoff",headers="X-Joker-Ops=1",consumes="application/json")
    public void handoff(HttpServletRequest req, @PathVariable String kind,@PathVariable long id,@RequestBody Handoff input) {
        var filter=filter(req,kind,"all",null,id,true);
        if(kind.equals("cases")) throw new ResponseStatusException(BAD_REQUEST,"请通过原工单认领或填写跟进");
        if(input.action==null || !Set.of("claim","release","note").contains(input.action) || input.revision<0)
            throw new ResponseStatusException(BAD_REQUEST,"操作或版本无效");
        String note=input.note==null?"":input.note.strip();
        if(note.length()>500 || (!input.action.equals("claim") && note.isEmpty()))
            throw new ResponseStatusException(BAD_REQUEST,"请填写 1 至 500 字的交接说明");
        // 同源的财务或核销操作也锁原记录。先锁业务行，避免业务已经完成后又产生一条新交接。
        long operatorId=lockOperator(req,filter);
        if(mapper.lockPending(kind,id)==null) throw new ResponseStatusException(CONFLICT,"该记录已结束或不存在");
        var row=mapper.pending(filter).getFirst();
        long revision=((Number)row.get("revision")).longValue();
        if(revision!=input.revision) throw new ResponseStatusException(CONFLICT,"交接记录已有更新，请刷新后重试");
        String owner=(String)row.get("owner");
        String who=filter.login();
        // 后续认领不改写上一段交接文字的署名。
        var values=Row.of("revision",revision+1).setRaw("updated_at",now());
        if(!note.isEmpty()) values.set("note",note).set("operator_name",who);
        else if(revision==0) values.set("operator_name",who);
        String action=switch(input.action) {
            case "claim" -> {
                if(owner!=null) throw new ResponseStatusException(CONFLICT,"该记录已有人认领");
                values.set("owner_id",operatorId);
                yield "认领待办";
            }
            case "release" -> {
                if(!who.equals(owner)) throw new ResponseStatusException(CONFLICT,"仅当前经办人可以交回待办");
                values.setRaw("owner_id","NULL");
                yield "交回待办";
            }
            default -> "值班交接";
        };
        var key=field("kind").eq(kind).and(field("source_id").eq(id));
        if(revision==0) db.insert(FOLLOW,values.set("kind",kind).set("source_id",id));
        else db.update(FOLLOW,values,key);
        access.audit(who,action,kind+"/"+id,note);
    }
}
