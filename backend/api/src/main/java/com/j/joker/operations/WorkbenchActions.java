package com.j.joker.operations;

import com.j.joker.datasource.FlexStore;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.apache.commons.codec.digest.DigestUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.annotation.Isolation;
import com.j.joker.mapper.OperationsWriteMapper;
import com.j.joker.utils.InfServerException;
import com.mybatisflex.core.row.Row;
import static com.j.joker.datasource.FlexStore.field;
import static com.j.joker.datasource.FlexStore.select;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import com.j.joker.service.player.AgentRegistration;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/ops/workbench")
public class WorkbenchActions {
    private final FlexStore db;
    private final OperationsWriteMapper writes;
    private final OperationsController auth;
    private final AgentRegistration agents;
    private final boolean pureJava;
    WorkbenchActions(FlexStore db, OperationsWriteMapper writes, OperationsController auth, AgentRegistration agents,
                     @Value("${JOKER_PURE_JAVA:false}") boolean pureJava) {
        this.db=db; this.writes=writes; this.auth=auth; this.agents=agents; this.pureJava=pureJava;
    }
    @ModelAttribute void noCache(HttpServletResponse res) { res.setHeader("Cache-Control", "no-store"); }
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
        require(a!=null&&a.uid>0&&a.login!=null&&a.password!=null&&a.phone!=null,"请填写完整的玩家及代理资料");
        try {
            agents.registerByAdmin(a.uid,a.login,a.password,a.phone);
        } catch (InfServerException ex) {
            throw new ResponseStatusException(BAD_REQUEST, ex.getErrorMsg());
        }
        auth.audit(who,"登记代理",Long.toString(a.uid),a.login);
    }
    record Review(long id,boolean approve,String reason) {}
    @Transactional
    @PostMapping(value="/agents/review",headers="X-Joker-Ops=1",consumes="application/json")
    public void review(HttpServletRequest req,@RequestBody Review r) {
        var who=auth.permit(req,"agents");require(r != null && r.id > 1 && reason(r.reason),"请填写审核理由");
        if(db.update("ims_tpuser",Row.of("status",r.approve?1:-1),
                field("id").eq(r.id).and(field("status").eq(0)).and(field("typeid").eq(0)))!=1)
            throw new ResponseStatusException(CONFLICT,"该申请已处理或不存在");
        auth.audit(who,r.approve?"通过代理申请":"驳回代理申请",String.valueOf(r.id),r.reason);
    }

    /** 运营管理员冻结或恢复已审核代理账号（停用后该代理已登录会话立即失效）。 */
    record AgentStateInput(boolean enabled, String reason) {}
    @Transactional
    @PostMapping(value="/agents/{id}/state",headers="X-Joker-Ops=1",consumes="application/json")
    public void updateAgentState(HttpServletRequest req,@PathVariable long id,@RequestBody AgentStateInput input) {
        var who = auth.permit(req, "agents");
        require(id > 1 && input != null && reason(input.reason), "请填写 1 至 200 字的操作原因");
        var rows = db.rows(select("ims_tpuser", "id", "username", "status")
                .where(field("id").eq(id)).and(field("typeid").eq(0)).forUpdate());
        if (rows.isEmpty()) throw new ResponseStatusException(NOT_FOUND, "代理账号不存在");
        int currentStatus = rows.getFirst().getInt("status", 0);
        if (currentStatus == 0) {
            throw new ResponseStatusException(CONFLICT, "该代理尚处于待审核状态，请前往「代理审核」处理");
        }
        int targetStatus = input.enabled ? 1 : -1;
        if (currentStatus != targetStatus) {
            db.update("ims_tpuser", Row.of("status", targetStatus), field("id").eq(id));
        }
        auth.audit(who, input.enabled ? "启用代理账号" : "停用代理账号", String.valueOf(id),
                Objects.toString(rows.getFirst().getString("username"), "") + " · " + input.reason.strip());
    }

    /** 运营管理员重置代理后台登录密码（重置后该代理现有会话因指纹变更立即下线）。 */
    record AgentPasswordInput(String password, String reason) {}
    @Transactional
    @PostMapping(value="/agents/{id}/reset-password",headers="X-Joker-Ops=1",consumes="application/json")
    public void resetAgentPassword(HttpServletRequest req,@PathVariable long id,@RequestBody AgentPasswordInput input) {
        var who = auth.permit(req, "agents");
        require(id > 1 && input != null && input.password != null && reason(input.reason), "请填写新密码与操作原因");
        int bytes = input.password.getBytes(StandardCharsets.UTF_8).length;
        require(bytes >= 8 && bytes <= 64 && !input.password.isBlank(), "新密码长度须为 8 至 64 位");
        var rows = db.rows(select("ims_tpuser", "id", "username")
                .where(field("id").eq(id)).and(field("typeid").eq(0)).forUpdate());
        if (rows.isEmpty()) throw new ResponseStatusException(NOT_FOUND, "代理账号不存在");
        String encoded = pureJava
                ? ("pbkdf2:" + OperatorAccounts.encode(input.password))
                : DigestUtils.md5Hex(input.password);
        db.update("ims_tpuser", Row.of("password", encoded), field("id").eq(id));
        auth.audit(who, "重置代理密码", String.valueOf(id),
                Objects.toString(rows.getFirst().getString("username"), "") + " · " + input.reason.strip());
    }

    /** 系统维护：新增或更新游戏测试白名单配置（t_test_config）。 */
    record TestConfigInput(long uid, int level, Integer isTest, Integer status) {}
    @Transactional
    @PostMapping(value="/test-configs/save",headers="X-Joker-Ops=1",consumes="application/json")
    public void saveTestConfig(HttpServletRequest req,@RequestBody TestConfigInput input) {
        var who = auth.permit(req, "system");
        require(input != null && input.uid > 0 && input.level > 0, "请填写有效的玩家 UID 与游戏 Level");
        int isTest = input.isTest == null ? 1 : input.isTest;
        int status = input.status == null ? 1 : input.status;
        require((isTest == 0 || isTest == 1) && (status == 0 || status == 1), "测试标记与状态仅支持 0 或 1");
        if (db.rows(select("t_user", "userid").where(field("userid").eq(input.uid))).isEmpty()) {
            throw new ResponseStatusException(NOT_FOUND, "玩家 UID 不存在");
        }
        var key = field("userid").eq(input.uid).and(field("level").eq(input.level));
        var existing = db.rows(select("t_test_config", "userid").where(key).forUpdate());
        if (existing.isEmpty()) {
            db.insert("t_test_config", Row.of("userid", input.uid)
                    .set("level", input.level)
                    .set("isTest", isTest)
                    .set("status", status)
                    .set("create_time", java.time.LocalDateTime.now(AgentDailyReports.BUSINESS_ZONE)));
        } else {
            db.update("t_test_config", Row.of("isTest", isTest).set("status", status), key);
        }
        auth.audit(who, "保存测试名单", input.uid + ":L" + input.level, "isTest=" + isTest + ", status=" + status);
    }

    /** 系统维护：移除指定玩家与游戏 Level 的测试白名单配置。 */
    record TestConfigKey(long uid, int level) {}
    @Transactional
    @PostMapping(value="/test-configs/delete",headers="X-Joker-Ops=1",consumes="application/json")
    public void deleteTestConfig(HttpServletRequest req,@RequestBody TestConfigKey input) {
        var who = auth.permit(req, "system");
        require(input != null && input.uid > 0 && input.level > 0, "参数无效");
        int deleted = db.delete("t_test_config", field("userid").eq(input.uid).and(field("level").eq(input.level)));
        if (deleted > 0) {
            auth.audit(who, "移除测试名单", input.uid + ":L" + input.level, "已删除 " + deleted + " 条记录");
        }
    }

    /** 俱乐部治理：清理俱乐部违规公告（t_group_notice），保留原公告摘要到操作审计日志。 */
    record ClearClubNoticeInput(String reason) {}
    @Transactional
    @PostMapping(value="/clubs/{groupId}/clear-notice",headers="X-Joker-Ops=1",consumes="application/json")
    public void clearClubNotice(HttpServletRequest req,@PathVariable int groupId,@RequestBody ClearClubNoticeInput input) {
        var who = auth.permit(req, "clubs");
        require(groupId > 0 && input != null && reason(input.reason), "请填写 1 至 200 字的清理原因");
        var clubs = db.rows(select("t_group_player", "group_id", "group_name")
                .where(field("group_id").eq(groupId)).forUpdate());
        if (clubs.isEmpty()) throw new ResponseStatusException(NOT_FOUND, "俱乐部不存在");
        var notices = db.rows(select("t_group_notice", "id", "notice")
                .where(field("group_id").eq(groupId)).orderBy(field("id").desc()));
        String previous = "";
        for (var n : notices) {
            String text = Objects.toString(n.getString("notice"), "").strip();
            if (!text.isEmpty() && previous.isEmpty()) {
                previous = text.length() > 60 ? text.substring(0, 60) + "…" : text;
            }
        }
        db.update("t_group_notice", Row.of("notice", ""), field("group_id").eq(groupId));
        String detail = "原因：" + input.reason.strip() + (previous.isEmpty() ? "" : "；原公告：" + previous);
        auth.audit(who, "清理俱乐部公告", String.valueOf(groupId), detail);
    }
    // 沿用旧代理按主键关联玩家的约定，只修补明确归属且尚未绑定的行。
    @Transactional
    @PostMapping(value="/agents/sync",headers="X-Joker-Ops=1",consumes="application/json")
    public Map<String,Integer> sync(HttpServletRequest req) {
        var who=auth.permit(req,"agents");
        int count=writes.syncAgentLinks();
        auth.audit(who,"同步代理关联","玩家账号",String.valueOf(count));return Map.of("count",count);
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
        if(!remove)require(v.price!=null&&v.price.signum()>=0&&v.price.scale()>=0&&v.price.scale()<=4&&v.price.precision()-v.price.scale()<=16,"金额格式无效");
        writes.editOrder(v.id,v.note,remove,remove ? null : v.price);
        String changeText = remove ? "隐藏订单" : ("更正 " + v.price);
        auth.audit(who,remove?"删除订单":"更正订单",String.valueOf(v.id),rows.getFirst().get("order_no")+" · 原始金额 "+rows.getFirst().get("price")+" · "+changeText+" · "+v.note);
    }

    private void createOrder(String who, Order order) {
        require(order.requestId != null && order.requestId.matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")
                && order.uid > 0 && order.quantity > 0 && order.quantity <= 1000, "订单参数无效");
        // 重试可能发生在商品下架之后，优先用首次提交的玩家、商品和数量核对。
        if (existingOrder(order)) return;
        var products = db.rows(select("ims_tpgoods", "goodsprice", "category_type", "cardnum")
                .where(field("goodsid").eq(order.goodsId)).and(field("goodsstatus").eq("1")));
        var users = db.rows(select("t_user", "userid", "agent_id")
                .where(field("userid").eq(order.uid)).forUpdate());
        require(!products.isEmpty() && !users.isEmpty(), "玩家或在售商品不存在");
        var product = products.getFirst();
        var userRow = users.getFirst();
        BigDecimal total = product.getBigDecimal("goodsprice").multiply(BigDecimal.valueOf(order.quantity));
        int unitAmount = product.getInt("cardnum", 0);
        int jokerUnits = unitAmount > 0 ? Math.multiplyExact(unitAmount, order.quantity) : 0;
        var nowTime = java.time.ZonedDateTime.now(AgentDailyReports.BUSINESS_ZONE);
        String number = "OPS-" + order.requestId;
        var row = Row.of("joker_ops_request_id", order.requestId).set("order_no", number)
                .set("goodsid", order.goodsId).set("player_id", order.uid).set("count", order.quantity)
                .set("price", total).set("ordersstatus", 0).set("good_type", product.get("category_type"))
                .set("type", 1).set("user_id", 0)
                .set("year", nowTime.getYear()).set("month", nowTime.getMonthValue())
                .set("create_at", nowTime.toEpochSecond());
        if (jokerUnits > 0) row.set("joker_units", jokerUnits);
        Object parentAgent = userRow.get("agent_id");
        if (parentAgent instanceof Number n && n.intValue() > 0) row.set("parentid", n.intValue());
        try {
            db.insert("ims_tporders", row);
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
