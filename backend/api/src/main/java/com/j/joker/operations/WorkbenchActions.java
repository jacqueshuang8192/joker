package com.j.joker.operations;

import com.j.joker.datasource.FlexStore;

import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.annotation.Isolation;
import com.j.joker.mapper.OperationsWriteMapper;
import com.mybatisflex.core.row.Row;
import static com.j.joker.datasource.FlexStore.field;
import static com.j.joker.datasource.FlexStore.select;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import com.j.joker.service.player.AgentRegistration;
import com.j.joker.wallet.RoomCardAccounts;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/ops/workbench")
public class WorkbenchActions {
    private final FlexStore db;
    private final OperationsWriteMapper writes;
    private final OperationsController auth;
    private final AgentRegistration agents;
    private final RoomCardAccounts wallet;
    private final boolean pureJava;
    WorkbenchActions(FlexStore db, OperationsWriteMapper writes, OperationsController auth, AgentRegistration agents, RoomCardAccounts wallet,
                     @Value("${JOKER_PURE_JAVA:false}") boolean pureJava) {
        this.db=db; this.writes=writes; this.auth=auth; this.agents=agents; this.wallet=wallet; this.pureJava=pureJava;
    }
    static void require(boolean test,String reason){if(!test)throw new ResponseStatusException(BAD_REQUEST,reason);}
    static boolean reason(String value){return value!=null && !value.isBlank() && value.length()<=200;}
    record Rates(int first,int second,int third) {}
    @GetMapping("/commissions") public Rates rates(HttpServletRequest req) {
        auth.permit(req,"agents");
        var rates=db.list(select("ims_tpcommissions","commissions1","commissions2","commissions3").where(field("id").eq(0)));
        if (rates.isEmpty()) return new Rates(0,0,0);
        var row=rates.getFirst();
        return new Rates(percent(row,"commissions1"),percent(row,"commissions2"),percent(row,"commissions3"));
    }

    private static int percent(Map<String,Object> row,String field) {
        return row.get(field) instanceof Number n ? n.intValue() : 0;
    }
    @Transactional
    @PostMapping(value="/commissions",headers="X-Joker-Ops=1",consumes="application/json")
    public void rates(HttpServletRequest req,@RequestBody Rates r) {
        var who=auth.permit(req,"agents"); require(r.first>=0&&r.second>=0&&r.third>=0&&(long)r.first+r.second+r.third<=100,"三级佣金合计不能超过 100%");
        writes.saveCommissions(r.first,r.second,r.third);
        auth.audit(who,"编辑三级分佣","房卡订单",r.first+" / "+r.second+" / "+r.third);
    }
    record Agent(long uid,String login,String password,String phone) {}
    @Transactional(rollbackFor=Exception.class)
    @PostMapping(value="/agents/add",headers="X-Joker-Ops=1",consumes="application/json")
    public void addAgent(HttpServletRequest req,@RequestBody Agent a) throws Exception {
        var who=auth.permit(req,"agents");
        require(a.uid>0&&a.login!=null&&a.password!=null&&a.phone!=null,"请填写完整的玩家及代理资料");
        agents.register(a.uid,a.login,a.password,a.phone);
        auth.audit(who,"登记代理",Long.toString(a.uid),a.login);
    }
    record Review(long id,boolean approve,String reason) {}
    @Transactional
    @PostMapping(value="/agents/review",headers="X-Joker-Ops=1",consumes="application/json")
    public void review(HttpServletRequest req,@RequestBody Review r) {
        var who=auth.permit(req,"agents");require(reason(r.reason),"请填写审核理由");
        if(db.update("ims_tpuser",Row.of("status",r.approve?1:-1),field("id").eq(r.id).and(field("status").eq(0)))!=1)
            throw new ResponseStatusException(CONFLICT,"该申请已处理或不存在");
        auth.audit(who,r.approve?"通过代理申请":"驳回代理申请",String.valueOf(r.id),r.reason);
    }
    // 沿用旧代理按主键关联玩家的约定，只修补明确归属且尚未绑定的行。
    @Transactional
    @PostMapping(value="/agents/sync",headers="X-Joker-Ops=1",consumes="application/json")
    public Map<String,Integer> sync(HttpServletRequest req) {
        var who=auth.permit(req,"agents");
        int count=writes.syncAgentLinks();
        auth.audit(who,"同步代理关联","玩家账号",String.valueOf(count));return Map.of("count",count);
    }

    record Issue(String requestId, long uid,long agentId,int cards,String reason,String kind) {}
    @Transactional
    @PostMapping(value="/cards",headers="X-Joker-Ops=1",consumes="application/json")
    public Map<String,Integer> issue(HttpServletRequest req,@RequestBody Issue r){
        return issueFor(auth.permit(req,"issue"), r);
    }

    // 调用方已验证运营岗位或代理会话，且必须持有派发事务。
    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.MANDATORY)
    public Map<String,Integer> issueFor(String who, Issue r){
        require(pureJava,"当前服务使用的不是纯 Java 钱包");require(r.requestId!=null&&r.requestId.matches("[a-zA-Z0-9_-]{12,64}")&&r.cards>0&&r.uid>0&&r.agentId>=0&&reason(r.reason),"请核对派发数量、对象和原因");
        require(Set.of("direct","agent","stock").contains(Objects.toString(r.kind,"")) && (r.kind.equals("agent")?r.agentId>0:r.agentId==0),"派发来源无效");
        // 重发读取原回执，代理库存、玩家余额和审计记录在同一事务提交。
        writes.reserveIssue(r.requestId,who,r.kind,r.uid,r.agentId,r.cards,r.reason);
        var saved=db.list(select("joker_ops_card_issue","operator_name","kind","reason","uid","agent_id","cards","balance_after")
                .where(field("request_id").eq(r.requestId)).forUpdate()).getFirst();
        if(!who.equals(saved.get("operator_name"))||!r.kind.equals(saved.get("kind"))||!r.reason.equals(saved.get("reason"))||
            r.uid!=((Number)saved.get("uid")).longValue()||r.agentId!=((Number)saved.get("agent_id")).longValue()||r.cards!=((Number)saved.get("cards")).intValue())
            throw new ResponseStatusException(CONFLICT,"相同请求号已用于另一笔派发");
        if(saved.get("balance_after") instanceof Number previous)return Map.of("balance",previous.intValue());
        int balance;
        if(r.kind.equals("stock")) {
            if(writes.creditStock(r.uid,r.cards)!=1)
                throw new ResponseStatusException(CONFLICT,"代理不存在、未启用或库存超限");
            balance=((Number)db.list(select("ims_tpuser","cardcount").where(field("id").eq(r.uid))).getFirst().get("cardcount")).intValue();
        } else {
            if(r.agentId>0 && writes.debitStock(r.agentId,r.cards)!=1)
                throw new ResponseStatusException(CONFLICT,"代理库存不足或未启用");
            wallet.adjust(r.uid,r.cards); balance=wallet.balance(r.uid);
        }
        db.update("joker_ops_card_issue",Row.of("balance_after",balance),field("request_id").eq(r.requestId));
        auth.audit(who,"房卡"+r.kind,Long.toString(r.uid),r.cards+" 张 · "+r.reason+" · "+r.requestId);
        return Map.of("balance",balance);
    }

    record Order(Integer id,long uid,int goodsId,int quantity,BigDecimal price,String note,String requestId) {}
    // 唯一键冲突的请求需要在同一事务内读到刚提交的原单，以便区分重试和请求号误用。
    @Transactional(isolation = Isolation.READ_COMMITTED)
    @PostMapping(value="/orders/{action}",headers="X-Joker-Ops=1",consumes="application/json")
    public void order(HttpServletRequest req,@PathVariable String action,@RequestBody Order v) {
        String who = auth.permit(req, "orderWrite");
        require(reason(v.note), "请填写变更原因");
        if (action.equals("create")) {
            createOrder(who, v);
            return;
        }
        require(v.id!=null && Set.of("edit","delete").contains(action),"操作无效");
        var rows=db.list(select("ims_tporders","order_no","price","ordersstatus").where(field("orderid").eq(v.id)).forUpdate());
        if(rows.isEmpty())throw new ResponseStatusException(NOT_FOUND);
        boolean remove=action.equals("delete");
        // 先锁住原订单再读删除标记；迟到的编辑不能恢复已经删除的展示记录。
        var edits = db.rows(select("joker_ops_order_edit", "hidden").where(field("order_id").eq(v.id)));
        if (!edits.isEmpty() && edits.getFirst().getBoolean("hidden", false)) {
            if (remove) return;
            throw new ResponseStatusException(CONFLICT, "该订单已删除");
        }
        if(!remove)require(v.price!=null&&v.price.signum()>=0&&v.price.scale()<=4&&v.price.precision()<=16,"金额格式无效");
        writes.editOrder(v.id,v.note,remove,remove ? null : v.price);
        auth.audit(who,remove?"删除订单":"更正订单",String.valueOf(v.id),rows.getFirst().get("order_no")+" · 原始金额 "+rows.getFirst().get("price")+" · 更正 "+v.price+" · "+v.note);
    }

    private void createOrder(String who, Order order) {
        require(order.requestId != null && order.requestId.matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")
                && order.uid > 0 && order.quantity > 0 && order.quantity <= 1000, "订单参数无效");
        // 重试可能发生在商品下架之后，优先用首次提交的玩家、商品和数量核对。
        if (existingOrder(order)) return;
        var products = db.rows(select("ims_tpgoods", "goodsprice", "category_type")
                .where(field("goodsid").eq(order.goodsId)).and(field("goodsstatus").eq("1")));
        require(!products.isEmpty() && !db.rows(select("t_user", "userid")
                .where(field("userid").eq(order.uid)).forUpdate()).isEmpty(), "玩家或在售商品不存在");
        var product = products.getFirst();
        BigDecimal total = product.getBigDecimal("goodsprice").multiply(BigDecimal.valueOf(order.quantity));
        String number = "OPS-" + order.requestId;
        try {
            db.insert("ims_tporders", Row.of("joker_ops_request_id", order.requestId).set("order_no", number)
                    .set("goodsid", order.goodsId).set("player_id", order.uid).set("count", order.quantity)
                    .set("price", total).set("ordersstatus", 0).set("good_type", product.get("category_type"))
                    .set("create_at", java.time.Instant.now().getEpochSecond()));
        } catch (DuplicateKeyException duplicate) {
            if (existingOrder(order)) return;
            throw duplicate;
        }
        auth.audit(who, "新增待付订单", number, order.note);
    }

    private boolean existingOrder(Order order) {
        var rows = db.rows(select("ims_tporders", "player_id", "goodsid", "count")
                .where(field("joker_ops_request_id").eq(order.requestId)));
        if (rows.isEmpty()) return false;
        var saved = rows.getFirst();
        if (saved.getLong("player_id") != order.uid || saved.getInt("goodsid") != order.goodsId
                || saved.getInt("count") != order.quantity)
            throw new ResponseStatusException(CONFLICT, "请求号已用于其他订单");
        return true;
    }
}
