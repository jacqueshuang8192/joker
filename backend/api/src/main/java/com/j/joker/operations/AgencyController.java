package com.j.joker.operations;

import com.j.joker.datasource.FlexStore;

import static com.j.joker.datasource.FlexStore.*;
import static org.springframework.http.HttpStatus.*;

import com.j.joker.service.player.AgentRegistration;
import com.mybatisflex.core.query.QueryWrapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import org.apache.commons.codec.digest.DigestUtils;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/** 代理使用旧代理账号。每个自助查询均从服务端会话取得代理号，运营账号使用独立入口。 */
@RestController
@RequestMapping("/ops/agency")
public class AgencyController {
    private final FlexStore store;
    private final CardDispatch cards;
    private final AgentRegistration registration;
    private final OperationsController ops;
    private final Map<Long,ArrayDeque<Long>> attempts = new LinkedHashMap<>();
    private static final String TABLE="ims_tpuser";

    AgencyController(FlexStore store,CardDispatch cards,AgentRegistration registration,OperationsController ops) {
        this.store=store; this.cards=cards; this.registration=registration; this.ops=ops;
    }
    @ModelAttribute void privateResponse(HttpServletResponse res){res.setHeader("Cache-Control","no-store");}
    public record Login(String username,String password) {}
    public record Agent(long id,long uid,String username,int cards) {}
    private QueryWrapper agents() {
        return select(TABLE,"id","userid","username","password","cardcount").where(field("status").eq(1))
            .and(field("typeid").eq(0)).and(field("id").gt(1));
    }
    private static boolean equal(String a,String b) {
        return a!=null && b!=null && MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }
    private static Agent agent(Map<String,Object> row) {
        long id=((Number)row.get("id")).longValue();
        Long uid=row.get("userid") instanceof Number n && n.longValue()>0 ? n.longValue() : id;
        return new Agent(id,uid,(String)row.get("username"),row.get("cardcount") instanceof Number n?n.intValue():0);
    }

    @PostMapping(value="/login",headers="X-Joker-Ops=1",consumes="application/json")
    public synchronized Agent login(@RequestBody Login input,HttpServletRequest req) {
        if(input.username()==null||!input.username().matches("[A-Za-z0-9_]{3,32}")||input.password()==null||input.password().length()>128)
            throw new ResponseStatusException(UNAUTHORIZED);
        var rows=store.list(agents().and(field("username").eq(input.username())).limit(2));
        if(rows.size()!=1)throw new ResponseStatusException(UNAUTHORIZED);
        long now=System.currentTimeMillis();
        attempts.entrySet().removeIf(e->e.getValue().isEmpty()||e.getValue().getLast()<=now-60000);
        // 同一代理在历史库中可用不同大小写登录，失败次数按数据库主键累计。
        var row=rows.getFirst();
        long accountId=((Number)row.get("id")).longValue();
        var failures=attempts.computeIfAbsent(accountId,key->new ArrayDeque<>());
        while(!failures.isEmpty()&&failures.getFirst()<=now-60000)failures.removeFirst();
        if(failures.size()>=8)throw new ResponseStatusException(TOO_MANY_REQUESTS);
        String hash=(String)row.get("password");
        if(!equal(hash,DigestUtils.md5Hex(input.password()))){failures.add(now);throw new ResponseStatusException(UNAUTHORIZED);}
        var result=agent(row);
        if(store.list(select("t_user","userid").where(field("userid").eq(result.uid()))).isEmpty())throw new ResponseStatusException(UNAUTHORIZED);
        attempts.remove(accountId);
        if(req.getSession(false)!=null) req.getSession(false).invalidate();
        var session=req.getSession();session.setMaxInactiveInterval(1800);
        session.setAttribute("joker.agencyId",result.id());session.setAttribute("joker.agencyTag",DigestUtils.sha256Hex(hash));
        return result;
    }

    @GetMapping("/session")
    public Agent current(HttpServletRequest req){
        var session=req.getSession(false);
        if(session==null||!(session.getAttribute("joker.agencyId") instanceof Long id))throw new ResponseStatusException(UNAUTHORIZED);
        var rows=store.list(agents().and(field("id").eq(id)));
        if(rows.size()!=1||!equal((String)session.getAttribute("joker.agencyTag"),DigestUtils.sha256Hex(Objects.toString(rows.getFirst().get("password"),""))))
            throw new ResponseStatusException(UNAUTHORIZED);
        return agent(rows.getFirst());
    }
    @PostMapping(value="/logout",headers="X-Joker-Ops=1")
    public void logout(HttpServletRequest req){if(req.getSession(false)!=null)req.getSession(false).invalidate();}

    @GetMapping("/lists/{kind}")
    public List<Map<String,Object>> records(HttpServletRequest req,@PathVariable String kind,@RequestParam(defaultValue="0") int page){
        long id=current(req).id(); if(page<0||page>100000)throw new ResponseStatusException(BAD_REQUEST);
        var q=switch(kind){
            case "members" -> select("t_user","userid","nick_name","create_date","last_login").where(field("agent_id").eq(id)).orderBy(field("userid").desc());
            case "agents" -> select(TABLE,"id","username","userid","status","addtime").where(field("parentid").eq(id)).orderBy(field("id").desc());
            case "issued" -> select("joker_ops_card_issue","request_id","uid","cards","reason","review_state","review_reason","created_at").where(field("agent_id").eq(id)).orderBy(field("created_at").desc(),field("request_id").desc());
            case "rebates" -> select("ims_tpcard","id","create_time","agentid","agentincome","parentid","parentincome","grandparentid","grandparentincome")
                .where(field("agentid").eq(id).or(field("parentid").eq(id)).or(field("grandparentid").eq(id))).orderBy(field("id").desc());
            case "products" -> select("ims_tpgoods","goodsid","goodsname","goodsprice","cardnum").where(field("goodsstatus").eq("1")).and(field("category_type").eq("0")).orderBy(field("goodsid").desc());
            default -> throw new ResponseStatusException(NOT_FOUND);
        };
        var rows=store.list(q.limit((long)page*50,51));
        if(!kind.equals("rebates"))return rows;
        // 展示本人应得金额，不把上级、下级代理的账目送到浏览器。
        for(var row:rows) {
            long income=0;
            for(String level:List.of("agent","parent","grandparent")){
                Object recipient=row.remove(level+"id"), amount=row.remove(level+"income");
                if(recipient instanceof Number n && n.longValue()==id && amount instanceof Number a)income+=a.longValue();
            }
            row.put("income",income);
        }
        return rows;
    }
    private void member(long uid,long id){
        if(store.list(select("t_user","userid").where(field("userid").eq(uid)).and(field("agent_id").eq(id)).forUpdate()).isEmpty())
            throw new ResponseStatusException(FORBIDDEN,"该玩家不属于此代理");
    }
    public record Cards(long uid,int cards,String reason,String requestId) {}
    @Transactional
    @PostMapping(value="/cards",headers="X-Joker-Ops=1",consumes="application/json")
    public CardDispatch.Receipt issue(HttpServletRequest req,@RequestBody Cards c){
        var agent=current(req);
        return cards.fromAgency(agent.id(),new CardDispatch.Issue(c.requestId(),c.uid(),agent.id(),c.cards(),c.reason(),"agent"),
                CardDispatch.acceptsReviewReceipt(req));
    }
    @Transactional(rollbackFor=Exception.class)
    @PostMapping(value="/agents",headers="X-Joker-Ops=1",consumes="application/json")
    public void add(HttpServletRequest req,@RequestBody WorkbenchActions.Agent input)throws Exception{
        var agent=current(req);
        if(input.login()==null||input.phone()==null||input.password()==null)throw new ResponseStatusException(BAD_REQUEST);
        member(input.uid(),agent.id());
        registration.register(input.uid(),input.login(),input.password(),input.phone());
        ops.audit("代理#"+agent.id(),"登记下级代理",Long.toString(input.uid()),input.login());
    }
}
