package com.j.joker.operations;

import com.fasterxml.jackson.databind.JsonNode;
import com.j.joker.datasource.FlexStore;
import com.j.joker.mapper.OperationsWriteMapper;
import com.j.joker.wallet.RoomCardAccounts;
import com.mybatisflex.core.row.Row;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import static com.j.joker.datasource.FlexStore.field;
import static com.j.joker.datasource.FlexStore.select;
import static com.j.joker.operations.WorkbenchActions.reason;
import static com.j.joker.operations.WorkbenchActions.require;
import static com.mybatisflex.core.query.QueryMethods.now;
import static org.springframework.http.HttpStatus.*;

/** 共用一笔派发记录锁定申请、审批决定及实际到账回执。待审和退回均不占用库存。 */
@RestController
@RequestMapping("/ops/workbench")
public class CardDispatch {
    private static final String ISSUES = "joker_ops_card_issue";
    private static final String POLICY = "joker_ops_card_policy";
    private static final String[] COLUMNS = {"request_id","operator_name","kind","uid","agent_id","cards",
            "reason","review_state","threshold_cards","reviewer_name","review_reason","reviewed_at","balance_after","created_at","applicant_key"};
    private final FlexStore db;
    private final OperationsWriteMapper writes;
    private final OperationsController auth;
    private final RoomCardAccounts wallet;
    private final org.springframework.core.env.Environment env;
    private final boolean pureJava;

    CardDispatch(FlexStore db, OperationsWriteMapper writes, OperationsController auth, RoomCardAccounts wallet,
                 org.springframework.core.env.Environment env,
                 @Value("${JOKER_PURE_JAVA:false}") boolean pureJava) {
        this.db = db;
        this.writes = writes;
        this.auth = auth;
        this.wallet = wallet;
        this.env = env;
        this.pureJava = pureJava;
    }

    @ModelAttribute void noCache(HttpServletResponse res) { res.setHeader("Cache-Control", "no-store"); }

    public record Issue(String requestId, long uid, long agentId, int cards, String reason, String kind) {
        static Issue from(Row row) {
            return new Issue(row.getString("request_id"), row.getLong("uid"), row.getLong("agent_id"),
                    row.getInt("cards"), row.getString("reason"), row.getString("kind"));
        }
    }
    public record Receipt(String requestId, String status, Integer balance) {}
    public record Decision(String decision, String reason) {}
    private record Actor(String key, String name) {}

    private Actor operator(HttpServletRequest req, String module) {
        var identity = auth.session(req);
        if (!identity.permissions().contains(module)) throw new ResponseStatusException(FORBIDDEN);
        return new Actor(identity.operatorKey(), identity.username());
    }
    @Transactional
    @PostMapping(value="/cards", headers="X-Joker-Ops=1", consumes="application/json")
    public Receipt issue(HttpServletRequest req, @RequestBody Issue input) {
        return submit(operator(req, "issue"), input, acceptsReviewReceipt(req));
    }
    @Transactional(propagation=Propagation.MANDATORY)
    public Receipt fromAgency(long id, Issue input, boolean acceptsReviewReceipt) {
        return submit(new Actor("agency:" + id, "代理#" + id), input, acceptsReviewReceipt);
    }

    static boolean acceptsReviewReceipt(HttpServletRequest req) {
        return "review-v1".equals(req.getHeader("X-Joker-Card-Receipt"));
    }

    private Row lockIssue(String requestId) {
        var query = select(ISSUES, "request_id","operator_name","kind","uid","agent_id","cards","reason","balance_after",
                "applicant_key","review_state","reviewer_key","review_reason")
                .where(field("request_id").eq(requestId)).forUpdate();
        return db.rows(query).stream().findFirst().orElseThrow(() -> new ResponseStatusException(NOT_FOUND,"派发申请不存在"));
    }

    private Receipt submit(Actor applicant, Issue input, boolean acceptsReviewReceipt) {
        require(pureJava, "当前部署未启用纯 Java 钱包");
        require(input.requestId != null && input.requestId.matches("[a-zA-Z0-9_-]{12,64}")
                && input.cards > 0 && input.uid > 0 && input.agentId >= 0 && reason(input.reason), "请核对派发数量、对象和原因");
        require(Set.of("direct","agent","stock").contains(Objects.toString(input.kind,""))
                && ("agent".equals(input.kind) ? input.agentId > 0 : input.agentId == 0), "派发来源无效");

        writes.reserveIssue(input.requestId, applicant.name, input.kind, input.uid, input.agentId, input.cards, input.reason);
        Row row = lockIssue(input.requestId);
        String savedKey = row.getString("applicant_key");
        // 迁移前的回执没有账号主键，只按旧经办人核验；新申请使用稳定身份，改名后仍能重试。
        boolean owner = savedKey == null ? applicant.name.equals(row.getString("operator_name")) : applicant.key.equals(savedKey);
        if (!owner || !input.equals(Issue.from(row))) throw new ResponseStatusException(CONFLICT,"相同请求号已用于另一笔派发");
        if (savedKey != null || row.get("balance_after") != null) {
            if (!acceptsReviewReceipt && row.get("balance_after") == null)
                throw new CardReceiptCompatibility.RefreshRequired(input.requestId);
            return new Receipt(input.requestId, row.getString("review_state"), row.getInt("balance_after"));
        }

        int threshold = writes.sharedCardThreshold();
        validateTarget(input, applicant.key);
        boolean review = threshold > 0 && input.cards > threshold;
        var values = Row.of("applicant_key", applicant.key).set("threshold_cards", threshold);
        if (review) {
            // V32 页面把所有 HTTP 200 当作到账。拒绝旧客户端并回滚请求号占位，刷新后可安全重试。
            if (!acceptsReviewReceipt) throw new CardReceiptCompatibility.RefreshRequired(input.requestId);
            values.set("review_state","pending");
            db.update(ISSUES, values, field("request_id").eq(input.requestId));
            auth.audit(applicant.name, "申请大额派卡", input.requestId, input.cards + " 张 · " + input.reason);
            return new Receipt(input.requestId,"pending",null);
        }
        int balance = transfer(input, applicant.name);
        db.update(ISSUES, values.set("balance_after",balance), field("request_id").eq(input.requestId));
        return new Receipt(input.requestId,"issued",balance);
    }

    private void validateTarget(Issue issue, String applicantKey) {
        if (!"stock".equals(issue.kind)) {
            var user = select("t_user", "userid").where(field("userid").eq(issue.uid));
            if (applicantKey.startsWith("agency:")) {
                user.and(field("agent_id").eq(issue.agentId));
                if (db.rows(user.forUpdate()).isEmpty()) throw new ResponseStatusException(FORBIDDEN,"该玩家不属于此代理");
            } else if (db.rows(user.forUpdate()).isEmpty()) {
                throw new ResponseStatusException(CONFLICT,"玩家不存在");
            }
        }
        long agent = "stock".equals(issue.kind) ? issue.uid : issue.agentId;
        if (agent != 0) {
            // 代理补库与代理库存派发均仅允许作用于有效代理行（id > 1 且 typeid = 0），防止误充管理员保留行。
            var source = select("ims_tpuser","id")
                    .where(field("id").eq(agent))
                    .and(field("id").gt(1))
                    .and(field("typeid").eq(0))
                    .and(field("status").eq(1));
            if (db.rows(source.forUpdate()).isEmpty()) throw new ResponseStatusException(CONFLICT,"代理不存在或未启用");
        }
    }

    private int transfer(Issue issue, String who) {
        int balance;
        if ("stock".equals(issue.kind)) {
            if (writes.creditStock(issue.uid,issue.cards) != 1) throw new ResponseStatusException(CONFLICT,"代理库存超限或未启用");
            balance = db.one(select("ims_tpuser","cardcount").where(field("id").eq(issue.uid)).forUpdate()).getInt("cardcount");
        } else {
            if (issue.agentId > 0 && writes.debitStock(issue.agentId,issue.cards) != 1)
                throw new ResponseStatusException(CONFLICT,"代理库存不足或未启用");
            if ((long) wallet.balance(issue.uid) + issue.cards > Integer.MAX_VALUE)
                throw new ResponseStatusException(CONFLICT,"玩家房卡余额超限");
            wallet.adjust(issue.uid,issue.cards);
            balance = wallet.balance(issue.uid);
        }
        auth.audit(who,"房卡"+issue.kind,Long.toString(issue.uid),issue.cards+" 张 · "+issue.reason+" · "+issue.requestId);
        return balance;
    }

    @Transactional
    @PostMapping(value="/card-reviews/{requestId}/decision", headers="X-Joker-Ops=1", consumes="application/json")
    public Receipt decide(HttpServletRequest req, @PathVariable String requestId, @RequestBody Decision input) {
        Actor reviewer = operator(req,"issueReview");
        require(Set.of("approve","reject").contains(Objects.toString(input.decision,"")) && reason(input.reason),"请选择决定并填写复核理由");
        Row row = lockIssue(requestId);
        String applicant = row.getString("applicant_key");
        if (reviewer.key.equals(applicant)) throw new ResponseStatusException(FORBIDDEN,"须由另一名复核人员处理");
        String target = input.decision.equals("approve") ? "approved" : "rejected";
        if (!"pending".equals(row.getString("review_state"))) {
            if (target.equals(row.getString("review_state")) && reviewer.key.equals(row.getString("reviewer_key"))
                    && input.reason.equals(row.getString("review_reason")))
                return new Receipt(requestId,target,row.getInt("balance_after"));
            throw new ResponseStatusException(CONFLICT,"该申请已处理或无需复核");
        }
        Issue issue = Issue.from(row);
        var values = Row.of("review_state",target).set("reviewer_key",reviewer.key).set("reviewer_name",reviewer.name)
                .set("review_reason",input.reason);
        values.setRaw("reviewed_at",now());
        Integer balance = null;
        if (target.equals("approved")) {
            require(pureJava,"当前部署未启用纯 Java 钱包");
            checkApplicant(applicant);
            validateTarget(issue,applicant);
            balance = transfer(issue,row.getString("operator_name"));
            values.set("balance_after",balance);
        }
        db.update(ISSUES,values,field("request_id").eq(requestId));
        auth.audit(reviewer.name,target.equals("approved") ? "批准大额派卡" : "退回大额派卡",requestId,input.reason);
        return new Receipt(requestId,target,balance);
    }

    private void checkApplicant(String key) {
        if (key == null) return;
        if (key.startsWith("builtin:")) {
            String login = key.substring("builtin:".length());
            if (!"admin".equals(login) || env.getProperty("JOKER_OPS_ADMIN_PASSWORD", "").length() < 12) {
                throw new ResponseStatusException(CONFLICT, "原内置申请账号未启用或无派发权限");
            }
            return;
        }
        if (!key.startsWith("ops:")) return;
        var grants = db.rows(select("joker_ops_account","joker_ops_role.permissions").innerJoin("joker_ops_role")
                .on(field("joker_ops_role.id").eq(field("joker_ops_account.role_id")))
                .where(field("joker_ops_account.operator_key").eq(key.substring(4)))
                .and(field("enabled").eq(true)).forUpdate());
        if (grants.isEmpty() || !Arrays.asList(grants.getFirst().getString("permissions").split(",")).contains("issue"))
            throw new ResponseStatusException(CONFLICT,"申请账号已停用或派发权限已撤销");
    }

    @GetMapping("/card-reviews")
    public List<Map<String,Object>> reviews(HttpServletRequest req, @RequestParam(defaultValue="false") boolean mine,
            @RequestParam(defaultValue="pending") String state, @RequestParam(defaultValue="0") int page,
            @RequestParam(defaultValue="") String key) {
        Actor who = operator(req,mine ? "issue" : "issueReview");
        require(Set.of("all","pending","approved","rejected").contains(state) && page >= 0 && page <= 100000 && key.length() <= 64,"查询条件无效");
        var query = select(ISSUES,COLUMNS).where(field("review_state").ne("issued"));
        if (mine) query.and(field("applicant_key").eq(who.key));
        if (!state.equals("all")) query.and(field("review_state").eq(state));
        if (!key.isBlank()) {
            String trimmed = key.trim();
            var filter = field("request_id").like(SupportText.escapeLike(trimmed));
            if (trimmed.matches("[0-9]{1,18}")) {
                long num = Long.parseLong(trimmed);
                filter = filter.or(field("uid").eq(num)).or(field("agent_id").eq(num));
            }
            query.and(filter);
        }
        var result = db.list(query.orderBy(field("created_at").desc(),field("request_id").desc()).limit((long)page * 50,51));
        for (var row : result) {
            var applicant = row.remove("applicant_key");
            row.put("canReview", !mine && "pending".equals(row.get("review_state")) && !who.key.equals(applicant));
        }
        return result;
    }

    /** 导出大额房卡派发复核记录 CSV（最多导出最近 5000 条匹配记录）。 */
    @GetMapping("/card-reviews.csv")
    @Transactional(readOnly = true)
    public void exportReviewsCsv(HttpServletRequest req, HttpServletResponse res,
                                 @RequestParam(defaultValue = "false") boolean mine,
                                 @RequestParam(defaultValue = "all") String state,
                                 @RequestParam(defaultValue = "") String key) throws java.io.IOException {
        Actor who = operator(req, mine ? "issue" : "issueReview");
        require(Set.of("all", "pending", "approved", "rejected").contains(state) && key.length() <= 64, "查询条件无效");
        var query = select(ISSUES, COLUMNS).where(field("review_state").ne("issued"));
        if (mine) query.and(field("applicant_key").eq(who.key));
        if (!state.equals("all")) query.and(field("review_state").eq(state));
        if (!key.isBlank()) {
            String trimmed = key.trim();
            var filter = field("request_id").like(SupportText.escapeLike(trimmed));
            if (trimmed.matches("[0-9]{1,18}")) {
                long num = Long.parseLong(trimmed);
                filter = filter.or(field("uid").eq(num)).or(field("agent_id").eq(num));
            }
            query.and(filter);
        }
        var rows = db.list(query.orderBy(field("created_at").desc(), field("request_id").desc()).limit(5000));
        var out = CsvExport.begin(res, "card-reviews-" + state + ".csv");
        CsvExport.writeRow(out, "申请单号", "类型", "目标UID/代理ID", "代理ID", "张数", "门槛张数", "状态", "申请人", "申请原因", "复核人", "复核意见", "到账后余额", "申请时间", "复核时间");
        for (var r : rows) {
            String rawKind = Objects.toString(r.get("kind"), "");
            String kindLabel = switch (rawKind) {
                case "direct" -> "玩家直派";
                case "agent" -> "代理派发";
                case "stock" -> "代理补库";
                default -> rawKind;
            };
            String rawState = Objects.toString(r.get("review_state"), "");
            String stateLabel = switch (rawState) {
                case "pending" -> "待复核";
                case "approved" -> "已批准";
                case "rejected" -> "已退回";
                default -> rawState;
            };
            CsvExport.writeRow(out,
                    r.get("request_id"), kindLabel, r.get("uid"), r.get("agent_id"),
                    r.get("cards"), r.get("threshold_cards"), stateLabel,
                    r.get("operator_name"), r.get("reason"), r.get("reviewer_name"),
                    r.get("review_reason"), r.get("balance_after"), r.get("created_at"), r.get("reviewed_at"));
        }
        auth.auditNewTx(who.name, "导出大额派卡复核", state, "mine=" + mine + " · 条数=" + rows.size());
    }

    @GetMapping("/card-policy")
    public Map<String,Integer> policy(HttpServletRequest req) {
        auth.permit(req,"settings");
        return Map.of("threshold",db.one(select(POLICY,"threshold_cards").where(field("id").eq(1))).getInt("threshold_cards"));
    }
    @Transactional
    @PostMapping(value="/card-policy", headers="X-Joker-Ops=1", consumes="application/json")
    public void policy(HttpServletRequest req, @RequestBody JsonNode body) {
        String who = auth.permit(req,"settings");
        JsonNode threshold = body.path("threshold");
        require(threshold.isIntegralNumber() && threshold.canConvertToInt() && threshold.intValue() >= 0,"请输入 0 至 2147483647 的整数");
        int old = db.one(select(POLICY,"threshold_cards").where(field("id").eq(1)).forUpdate()).getInt("threshold_cards");
        if (old == threshold.intValue()) return;
        db.update(POLICY,Row.of("threshold_cards",threshold.intValue()),field("id").eq(1));
        auth.audit(who,"修改派卡复核门槛","房卡",old+" → "+threshold.intValue()+" 张");
    }
}
