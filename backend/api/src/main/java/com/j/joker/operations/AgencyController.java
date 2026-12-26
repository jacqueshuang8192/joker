package com.j.joker.operations;

import com.j.joker.datasource.FlexStore;
import com.j.joker.service.player.AgentRegistration;
import com.j.joker.utils.InfServerException;
import com.mybatisflex.core.query.QueryWrapper;
import com.mybatisflex.core.row.Row;
import com.mybatisflex.core.row.RowKey;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.apache.commons.codec.digest.DigestUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import static com.j.joker.datasource.FlexStore.*;
import static com.mybatisflex.core.query.QueryMethods.coalesce;
import static com.mybatisflex.core.query.QueryMethods.fromUnixTime;
import static com.mybatisflex.core.query.QueryMethods.number;
import static com.mybatisflex.core.query.QueryMethods.sum;
import static org.springframework.http.HttpStatus.*;

/** 代理使用旧代理账号。每个自助查询均从服务端会话取得代理号，运营账号使用独立入口。 */
@RestController
@RequestMapping("/ops/agency")
public class AgencyController {
    private final FlexStore store;
    private final CardDispatch cards;
    private final AgentRegistration registration;
    private final OperationsController ops;
    private final AgentLeaderboardService leaderboard;
    private final AgentTreeService agentTree;
    private final boolean pureJava;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private AgencyStatementService statementService;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private AgentHealthService agentHealth;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private AgentMemberCardBurnService memberCardBurn;
    private final Map<String, ArrayDeque<Long>> attempts = new ConcurrentHashMap<>();
    private static final String TABLE = "ims_tpuser";
    private static final String PBKDF2_PREFIX = "pbkdf2:";

    AgencyController(FlexStore store,CardDispatch cards,AgentRegistration registration,OperationsController ops,
                     AgentLeaderboardService leaderboard, AgentTreeService agentTree,
                     @Value("${JOKER_PURE_JAVA:false}") boolean pureJava) {
        this.store=store; this.cards=cards; this.registration=registration; this.ops=ops;
        this.leaderboard=leaderboard; this.agentTree=agentTree; this.pureJava=pureJava;
    }
    @ModelAttribute void privateResponse(HttpServletResponse res){res.setHeader("Cache-Control","no-store");}
    public record Login(String username,String password) {}
    public record Agent(long id,long uid,String username,int cards) {}
    public record ChangePassword(String oldPassword, String newPassword) {}

    private QueryWrapper agents() {
        return select(TABLE,"id","userid","username","password","cardcount").where(field("status").eq(1))
            .and(field("typeid").eq(0)).and(field("id").gt(1));
    }
    private static boolean equal(String a,String b) {
        return a!=null && b!=null && MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }
    private static boolean matchesAgencyPassword(String rawPassword, String storedHash) {
        if (rawPassword == null || storedHash == null || storedHash.isBlank()) return false;
        if (storedHash.startsWith(PBKDF2_PREFIX)) {
            return OperatorAccounts.matches(rawPassword, storedHash.substring(PBKDF2_PREFIX.length()));
        }
        return equal(storedHash, DigestUtils.md5Hex(rawPassword));
    }
    private String encodeAgencyPassword(String rawPassword) {
        return pureJava ? (PBKDF2_PREFIX + OperatorAccounts.encode(rawPassword)) : DigestUtils.md5Hex(rawPassword);
    }
    private static Agent agent(Map<String,Object> row) {
        long id=((Number)row.get("id")).longValue();
        Long uid=row.get("userid") instanceof Number n && n.longValue()>0 ? n.longValue() : id;
        return new Agent(id,uid,(String)row.get("username"),row.get("cardcount") instanceof Number n?n.intValue():0);
    }

    private static final int MAX_ATTEMPT_BUCKETS = 4096;
    private static final int MAX_ACCOUNT_FAILURES_PER_MIN = 8;
    private static final int MAX_IP_FAILURES_PER_MIN = 32;
    private final java.util.concurrent.atomic.AtomicLong lastAttemptSweepMs = new java.util.concurrent.atomic.AtomicLong(0L);

    private void sweepAttemptsIfDue(long now) {
        if (attempts.size() <= 2048) return;
        long prev = lastAttemptSweepMs.get();
        if (now - prev < 10_000L || !lastAttemptSweepMs.compareAndSet(prev, now)) return;
        long cutoff = now - 60_000L;
        attempts.entrySet().removeIf(e -> {
            ArrayDeque<Long> q = e.getValue();
            synchronized (q) {
                while (!q.isEmpty() && q.getFirst() <= cutoff) q.removeFirst();
                return q.isEmpty();
            }
        });
    }

    private void checkAttemptLimit(String key, int limit, long now) {
        ArrayDeque<Long> q = attempts.get(key);
        if (q == null) {
            if (attempts.size() >= MAX_ATTEMPT_BUCKETS) throw new ResponseStatusException(TOO_MANY_REQUESTS);
            return;
        }
        synchronized (q) {
            while (!q.isEmpty() && q.getFirst() <= now - 60_000L) q.removeFirst();
            if (q.size() >= limit) throw new ResponseStatusException(TOO_MANY_REQUESTS);
        }
    }

    private void recordAgencyFailure(String ipOnlyBucket, String acctBucket, long now) {
        for (String key : List.of(ipOnlyBucket, acctBucket)) {
            if (!attempts.containsKey(key) && attempts.size() >= MAX_ATTEMPT_BUCKETS) continue;
            var q = attempts.computeIfAbsent(key, k -> new ArrayDeque<>());
            synchronized (q) {
                q.addLast(now);
            }
        }
    }

    @PostMapping(value="/login",headers="X-Joker-Ops=1",consumes="application/json")
    public Agent login(@RequestBody Login input,HttpServletRequest req) {
        if(input == null || input.username()==null||!input.username().matches("[A-Za-z0-9_]{3,32}")||input.password()==null||input.password().length()>128)
            throw new ResponseStatusException(UNAUTHORIZED);
        long now=System.currentTimeMillis();
        sweepAttemptsIfDue(now);
        String ipOnlyBucket = OperationsController.ipThrottleKey(req);
        String ipBucket = OperationsController.throttleKey(input.username().toLowerCase(Locale.ROOT), req);
        checkAttemptLimit(ipOnlyBucket, MAX_IP_FAILURES_PER_MIN, now);
        checkAttemptLimit(ipBucket, MAX_ACCOUNT_FAILURES_PER_MIN, now);
        var rows=store.list(agents().and(field("username").eq(input.username())).limit(2));
        if(rows.size()!=1) {
            OperatorAccounts.matches(input.password(), OperatorAccounts.DUMMY_HASH);
            recordAgencyFailure(ipOnlyBucket, ipBucket, now);
            throw new ResponseStatusException(UNAUTHORIZED);
        }
        var row=rows.getFirst();
        String hash=(String)row.get("password");
        if(!matchesAgencyPassword(input.password(), hash)){
            // 历史 MD5 密码失败时补跑等开销 PBKDF2，消除与不存在账号的响应时延差
            if (hash == null || !hash.startsWith(PBKDF2_PREFIX)) {
                OperatorAccounts.matches(input.password(), OperatorAccounts.DUMMY_HASH);
            }
            recordAgencyFailure(ipOnlyBucket, ipBucket, now);
            throw new ResponseStatusException(UNAUTHORIZED);
        }
        var result=agent(row);
        if(store.list(select("t_user","userid").where(field("userid").eq(result.uid()))).isEmpty())throw new ResponseStatusException(UNAUTHORIZED);
        if (pureJava && hash != null && !hash.startsWith(PBKDF2_PREFIX)) {
            String upgraded = encodeAgencyPassword(input.password());
            store.update(TABLE, Row.of("password", upgraded), field("id").eq(result.id()));
            hash = upgraded;
        }
        attempts.remove(ipBucket);
        var oldSession = req.getSession(false);
        Object preservedOp = oldSession == null ? null : oldSession.getAttribute("joker.operator");
        Object preservedOpId = oldSession == null ? null : oldSession.getAttribute("joker.operatorId");
        Object preservedRev = oldSession == null ? null : oldSession.getAttribute("joker.revision");
        Object preservedKey = oldSession == null ? null : oldSession.getAttribute("joker.operatorKey");
        if(oldSession!=null) oldSession.invalidate();
        var session=req.getSession();session.setMaxInactiveInterval(1800);
        if (preservedOp != null) {
            session.setAttribute("joker.operator", preservedOp);
            if (preservedOpId != null) session.setAttribute("joker.operatorId", preservedOpId);
            if (preservedRev != null) session.setAttribute("joker.revision", preservedRev);
            if (preservedKey != null) session.setAttribute("joker.operatorKey", preservedKey);
        }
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
    public void logout(HttpServletRequest req){
        var session = req.getSession(false);
        if (session == null) return;
        if (session.getAttribute("joker.operator") != null) {
            session.removeAttribute("joker.agencyId");
            session.removeAttribute("joker.agencyTag");
        } else {
            session.invalidate();
        }
    }

    @GetMapping("/lists/{kind}")
    public List<Map<String,Object>> records(HttpServletRequest req,@PathVariable String kind,
                                            @RequestParam(defaultValue="") String key,
                                            @RequestParam(required=false) java.time.LocalDate start,
                                            @RequestParam(required=false) java.time.LocalDate end,
                                            @RequestParam(defaultValue="0") int page){
        long id=current(req).id();
        if(page<0||page>100000||key.length()>64||(start != null && end != null && start.isAfter(end))) {
            throw new ResponseStatusException(BAD_REQUEST, "查询筛选参数无效");
        }
        String trimmed = key.strip();
        Long num = trimmed.matches("[0-9]{1,18}") ? Long.parseLong(trimmed) : null;
        String escaped = trimmed.isEmpty() ? "" : SupportText.escapeLike(trimmed);
        var q=switch(kind){
            case "members" -> {
                var mq = select("t_user","userid","nick_name","create_date","last_login").where(field("agent_id").eq(id));
                if (!trimmed.isEmpty()) {
                    var cond = field("nick_name").like(escaped);
                    if (num != null) cond = cond.or(field("userid").eq(num));
                    mq.and(cond);
                }
                yield mq.orderBy(field("userid").desc());
            }
            case "agents" -> {
                var aq = select(TABLE,"id","username","userid","status","cardcount","discount","addtime")
                        .where(field("parentid").eq(id)).and(field("typeid").eq(0)).and(field("id").gt(1));
                if (!trimmed.isEmpty()) {
                    var cond = field("username").like(escaped);
                    if (num != null) cond = cond.or(field("id").eq(num)).or(field("userid").eq(num));
                    aq.and(cond);
                }
                yield aq.orderBy(field("id").desc());
            }
            case "issued" -> {
                var iq = select("joker_ops_card_issue","request_id","uid","cards","balance_after","reason","review_state","review_reason","created_at").where(field("agent_id").eq(id));
                if (!trimmed.isEmpty()) {
                    var cond = field("request_id").like(escaped);
                    if (num != null) cond = cond.or(field("uid").eq(num));
                    iq.and(cond);
                }
                if (start != null) iq.and(field("created_at").ge(fromUnixTime(number(AgentDailyReports.start(start)))));
                if (end != null) iq.and(field("created_at").lt(fromUnixTime(number(AgentDailyReports.start(end.plusDays(1))))));
                yield iq.orderBy(field("created_at").desc(),field("request_id").desc());
            }
            case "rebates" -> {
                var rq = select("ims_tpcard","id","userid","money","create_time","agentid","agentincome","parentid","parentincome","grandparentid","grandparentincome")
                        .where(field("agentid").eq(id).or(field("parentid").eq(id)).or(field("grandparentid").eq(id)));
                if (start != null) rq.and(field("create_time").ge(start.atStartOfDay()));
                if (end != null) rq.and(field("create_time").lt(end.plusDays(1).atStartOfDay()));
                if (!trimmed.isEmpty()) {
                    if (num != null) {
                        rq.and(field("id").eq(num).or(field("userid").eq(num)));
                    } else {
                        rq.and(field("create_time").like(escaped));
                    }
                }
                yield rq.orderBy(field("id").desc());
            }
            case "dailyReports" -> {
                var dq = select(AgentDailyReports.TOTAL,"business_day","payer_count","order_count","paid_amount","commission_cents")
                        .where(field("agent_id").eq(id));
                if (start != null) dq.and(field("business_day").ge(start));
                if (end != null) dq.and(field("business_day").le(end));
                if (!trimmed.isEmpty()) dq.and(field("business_day").like(escaped));
                yield dq.orderBy(field("business_day").desc());
            }
            case "products" -> select("ims_tpgoods","goodsid","goodsname","goodsprice","cardnum").where(field("goodsstatus").eq("1")).and(field("category_type").eq("0")).orderBy(field("goodsprice").asc(), field("goodsid").asc());
            default -> throw new ResponseStatusException(NOT_FOUND);
        };
        var rows=store.list(q.limit((long)page*50,51));
        if(!kind.equals("rebates"))return rows;
        // 展示本人应得金额与所属分润层级，不把上级、下级代理的隐私账目送到浏览器。
        for(var row:rows) {
            long income=0;
            List<String> tiers = new ArrayList<>(3);
            String[][] tierDefs = {{"agent", "直属一级"}, {"parent", "二级分润"}, {"grandparent", "三级分润"}};
            for(String[] def : tierDefs){
                String level = def[0];
                Object recipient=row.remove(level+"id"), amount=row.remove(level+"income");
                if(recipient instanceof Number n && n.longValue()==id && amount instanceof Number a){
                    income+=a.longValue();
                    tiers.add(def[1]);
                }
            }
            row.put("tier_label", tiers.isEmpty() ? "—" : String.join("+", tiers));
            row.put("income",income);
        }
        return rows;
    }

    /** 代理自助修改登录密码（同步刷新当前会话指纹并使其他终端的旧会话失效）。 */
    @Transactional
    @PostMapping(value = "/password", headers = "X-Joker-Ops=1", consumes = "application/json")
    public void changePassword(HttpServletRequest req, @RequestBody ChangePassword input) {
        var agent = current(req);
        if (input == null || input.oldPassword() == null || input.newPassword() == null) {
            throw new ResponseStatusException(BAD_REQUEST, "请填写原密码与新密码");
        }
        String next = input.newPassword();
        int bytes = next.getBytes(StandardCharsets.UTF_8).length;
        if (bytes < 8 || bytes > 64 || next.isBlank()) {
            throw new ResponseStatusException(BAD_REQUEST, "新密码长度须为 8 至 64 位");
        }
        if (input.oldPassword().equals(next)) {
            throw new ResponseStatusException(BAD_REQUEST, "新密码不能与原密码相同");
        }
        var locked = store.rows(agents().and(field("id").eq(agent.id())).forUpdate());
        if (locked.size() != 1) throw new ResponseStatusException(UNAUTHORIZED);
        String currentHash = locked.getFirst().getString("password");
        if (!matchesAgencyPassword(input.oldPassword(), currentHash)) {
            throw new ResponseStatusException(BAD_REQUEST, "原密码不正确");
        }
        String newHash = encodeAgencyPassword(next);
        store.update(TABLE, Row.of("password", newHash), field("id").eq(agent.id()));
        var session = req.getSession(false);
        if (session != null) {
            session.setAttribute("joker.agencyTag", DigestUtils.sha256Hex(newHash));
        }
        ops.audit("代理#" + agent.id(), "修改代理密码", Long.toString(agent.id()), agent.username());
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
        if(input == null || input.login()==null||input.phone()==null||input.password()==null)throw new ResponseStatusException(BAD_REQUEST, "请填写完整的代理资料");
        member(input.uid(),agent.id());
        try {
            registration.register(input.uid(),input.login(),input.password(),input.phone());
        } catch (InfServerException ex) {
            throw new ResponseStatusException(BAD_REQUEST, ex.getErrorMsg());
        }
        ops.audit("代理#"+agent.id(),"登记下级代理",Long.toString(input.uid()),input.login());
    }

    /** 构造按单个代理层级字段聚合历史分佣（分）的参数化查询，避免裸字符串触发 MyBatis-Flex 安全列名拦截。 */
    public static QueryWrapper buildCardIncomeSumQuery(long agentId, String idColumn, String incomeColumn) {
        return QueryWrapper.create()
                .select(coalesce(sum(field(incomeColumn)), number(0)).as("total_cents"))
                .from("ims_tpcard")
                .where(field(idColumn).eq(agentId));
    }

    /** 构造统计代理待审批结算冻结金额（分）的参数化查询。 */
    public static QueryWrapper buildPendingSettlementSumQuery(long agentId) {
        return QueryWrapper.create()
                .select(coalesce(sum(field("amount_cents")), number(0)).as("pending_cents"))
                .from("joker_agent_settlement")
                .where(field("agent_id").eq(agentId))
                .and(field("state").eq("pending"));
    }

    private long sumCardIncomeByLevel(long agentId, String idColumn, String incomeColumn) {
        var rows = store.rows(buildCardIncomeSumQuery(agentId, idColumn, incomeColumn));
        return rows.isEmpty() ? 0L : Math.max(0L, rows.getFirst().getLong("total_cents", 0L));
    }

    /** 计算指定代理的实时累计分佣（分）：兼容 ims_tpuser 三级累计列与历史 ims_tpcard 分润流水取较大值。 */
    long totalCommissionCents(long agentId, Row agentRow) {
        long colA = Math.max(0L, agentRow.getLong("commission_cardA", 0L));
        long colB = Math.max(0L, agentRow.getLong("commission_cardB", 0L));
        long colC = Math.max(0L, agentRow.getLong("commission_cardC", 0L));
        long colSum = Math.addExact(Math.addExact(colA, colB), colC);
        long direct = sumCardIncomeByLevel(agentId, "agentid", "agentincome");
        long parent = sumCardIncomeByLevel(agentId, "parentid", "parentincome");
        long grand = sumCardIncomeByLevel(agentId, "grandparentid", "grandparentincome");
        long ledgerSum = Math.addExact(Math.addExact(direct, parent), grand);
        return Math.max(colSum, ledgerSum);
    }

    /** 代理工作台顶部资产与推广概览：房卡库存、直属玩家、下级代理、累计三级分佣及可结算余额。 */
    @GetMapping("/overview")
    public Map<String, Object> overview(HttpServletRequest req) {
        var agent = current(req);
        var rows = store.rows(select(TABLE,
                "id", "userid", "username", "cardcount", "discount",
                "commission_cardA", "commission_cardB", "commission_cardC", "settled_commission_cents")
                .where(field("id").eq(agent.id())));
        if (rows.isEmpty()) throw new ResponseStatusException(UNAUTHORIZED);
        Row row = rows.getFirst();
        long totalCents = totalCommissionCents(agent.id(), row);
        long settledOrFrozen = Math.max(0L, row.getLong("settled_commission_cents", 0L));
        var pendingRows = store.rows(buildPendingSettlementSumQuery(agent.id()));
        long pendingCents = pendingRows.isEmpty() ? 0L : Math.max(0L, pendingRows.getFirst().getLong("pending_cents", 0L));
        long availableCents = Math.max(0L, totalCents - settledOrFrozen);
        long directMembers = store.count(QueryWrapper.create().from("t_user").where(field("agent_id").eq(agent.id())));
        long subAgents = store.count(QueryWrapper.create().from(TABLE)
                .where(field("parentid").eq(agent.id())).and(field("typeid").eq(0)).and(field("id").gt(1)));
        long invitedPlayers = store.count(QueryWrapper.create().from("t_yaoqing_bangding").where(field("promoter_id").eq(agent.uid())));
        String hallShareUrl = "";
        var shareRows = store.rows(select("joker_hall_share", "url").where(field("id").eq(1)));
        if (!shareRows.isEmpty()) {
            hallShareUrl = Objects.toString(shareRows.getFirst().getString("url"), "").strip();
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", agent.id());
        out.put("uid", agent.uid());
        out.put("username", agent.username());
        out.put("cards", agent.cards());
        out.put("discount", Math.max(0, row.getInt("discount", 0)));
        out.put("agentBindCode", agent.id());
        out.put("promoterCode", agent.uid());
        out.put("hallShareUrl", hallShareUrl);
        out.put("directMembers", directMembers);
        out.put("subAgents", subAgents);
        out.put("invitedPlayers", invitedPlayers);
        out.put("commissionCardA", Math.max(0L, row.getLong("commission_cardA", 0L)));
        out.put("commissionCardB", Math.max(0L, row.getLong("commission_cardB", 0L)));
        out.put("commissionCardC", Math.max(0L, row.getLong("commission_cardC", 0L)));
        out.put("totalCommissionCents", totalCents);
        out.put("settledCommissionCents", Math.max(0L, settledOrFrozen - pendingCents));
        out.put("pendingSettlementCents", pendingCents);
        out.put("availableCommissionCents", availableCents);
        return out;
    }

    /** 代理查询本人分佣提现与分佣兑卡记录。 */
    @GetMapping("/settlements")
    public List<Map<String, Object>> settlements(HttpServletRequest req,
                                                 @RequestParam(defaultValue = "all") String state,
                                                 @RequestParam(defaultValue = "0") int page) {
        var agent = current(req);
        if (!Set.of("all", "pending", "approved", "rejected").contains(state) || page < 0 || page > 10000) {
            throw new ResponseStatusException(BAD_REQUEST, "查询参数无效");
        }
        var q = select("joker_agent_settlement",
                "id", "request_id", "amount_cents", "settle_kind", "cards_granted",
                "payee_info", "state", "reviewer_name", "review_note", "created_at", "reviewed_at")
                .where(field("agent_id").eq(agent.id()));
        if (!"all".equals(state)) q.and(field("state").eq(state));
        return store.list(q.orderBy(field("id").desc()).limit(page * 50L, 51));
    }

    public record SettlementRequest(String settleKind, BigDecimal amountYuan, Integer goodsId, Integer quantity,
                                    String payeeInfo, String requestId) {}

    /** 代理提交分佣提现（withdraw）或分佣兑换在售房卡套餐（stock_exchange），行锁冻结可用分佣并幂等防重。 */
    @Transactional
    @PostMapping(value = "/settlements", headers = "X-Joker-Ops=1", consumes = "application/json")
    public Map<String, Object> createSettlement(HttpServletRequest req, @RequestBody SettlementRequest input) {
        var agent = current(req);
        if (input == null || input.requestId() == null || !SupportText.validClientToken(input.requestId())) {
            throw new ResponseStatusException(BAD_REQUEST, "缺少有效的请求幂等号");
        }
        String kind = input.settleKind() == null ? "withdraw" : input.settleKind().strip();
        if (!Set.of("withdraw", "stock_exchange").contains(kind)) {
            throw new ResponseStatusException(BAD_REQUEST, "结算方式仅支持提现或兑换房卡库存");
        }
        long amountCents;
        int cardsGranted = 0;
        String payeeInfo;
        if ("withdraw".equals(kind)) {
            if (input.amountYuan() == null || input.amountYuan().scale() > 2
                    || input.amountYuan().compareTo(BigDecimal.ONE) < 0
                    || input.amountYuan().compareTo(new BigDecimal("1000000")) > 0) {
                throw new ResponseStatusException(BAD_REQUEST, "单笔提现金额须在 1.00 至 1000000.00 元之间");
            }
            try {
                amountCents = input.amountYuan().movePointRight(2).longValueExact();
            } catch (ArithmeticException ex) {
                throw new ResponseStatusException(BAD_REQUEST, "提现金额精度或数值超出允许范围");
            }
            String cleanedPayee = SupportText.cleanMessage(input.payeeInfo(), 2, 200);
            if (cleanedPayee == null) {
                throw new ResponseStatusException(BAD_REQUEST, "请填写收款方式与账号信息（2 至 200 字）");
            }
            payeeInfo = cleanedPayee;
        } else {
            int goodsId = input.goodsId() == null ? 0 : input.goodsId();
            int qty = input.quantity() == null ? 1 : input.quantity();
            if (goodsId <= 0 || qty <= 0 || qty > 100) {
                throw new ResponseStatusException(BAD_REQUEST, "请选择有效的代理房卡套餐与份数（1 至 100 份）");
            }
            var products = store.rows(select("ims_tpgoods", "goodsname", "goodsprice", "cardnum")
                    .where(field("goodsid").eq(goodsId)).and(field("goodsstatus").eq("1")).and(field("category_type").eq("0")));
            if (products.isEmpty()) {
                throw new ResponseStatusException(BAD_REQUEST, "所选代理房卡套餐不存在或已下架");
            }
            Row pkg = products.getFirst();
            BigDecimal pkgPrice = pkg.getBigDecimal("goodsprice");
            int pkgCards = pkg.getInt("cardnum", 0);
            if (pkgPrice == null || pkgPrice.signum() <= 0 || pkgCards <= 0) {
                throw new ResponseStatusException(BAD_REQUEST, "所选房卡套餐配置异常");
            }
            try {
                amountCents = pkgPrice.multiply(BigDecimal.valueOf(qty)).movePointRight(2).longValueExact();
                cardsGranted = Math.multiplyExact(pkgCards, qty);
            } catch (ArithmeticException ex) {
                throw new ResponseStatusException(BAD_REQUEST, "所选房卡套餐金额精度或兑换数量超出上限");
            }
            payeeInfo = Objects.toString(pkg.getString("goodsname"), "房卡套餐#" + goodsId)
                    + " × " + qty + "（折合 " + cardsGranted + " 张房卡）";
        }

        // 先锁代理主行再校验 requestId 幂等，防止并发重放穿过预查撞上唯一键误返 409
        var lockedRows = store.rows(select(TABLE,
                "id", "commission_cardA", "commission_cardB", "commission_cardC", "settled_commission_cents")
                .where(field("id").eq(agent.id())).and(field("status").eq(1)).forUpdate());
        if (lockedRows.isEmpty()) throw new ResponseStatusException(UNAUTHORIZED);

        var dup = store.list(select("joker_agent_settlement",
                "id", "agent_id", "request_id", "amount_cents", "settle_kind", "cards_granted", "state", "created_at")
                .where(field("request_id").eq(input.requestId())));
        if (!dup.isEmpty()) {
            var existing = dup.getFirst();
            if (((Number) existing.get("agent_id")).longValue() != agent.id()
                    || !Objects.equals(kind, existing.get("settle_kind"))
                    || ((Number) existing.get("amount_cents")).longValue() != amountCents
                    || ((Number) existing.get("cards_granted")).intValue() != cardsGranted) {
                throw new ResponseStatusException(CONFLICT, "请求号已被其他结算单据占用");
            }
            return existing;
        }

        Row locked = lockedRows.getFirst();
        long totalCents = totalCommissionCents(agent.id(), locked);
        long settled = Math.max(0L, locked.getLong("settled_commission_cents", 0L));
        long available = Math.max(0L, totalCents - settled);
        if (amountCents <= 0 || amountCents > available) {
            throw new ResponseStatusException(CONFLICT,
                    "可结算分佣余额不足（当前可用 " + BigDecimal.valueOf(available, 2).toPlainString() + " 元）");
        }
        long nextSettled;
        try {
            nextSettled = Math.addExact(settled, amountCents);
        } catch (ArithmeticException overflow) {
            throw new ResponseStatusException(CONFLICT, "累计结算金额超出上限");
        }
        store.update(TABLE, Row.of("settled_commission_cents", nextSettled), field("id").eq(agent.id()));

        LocalDateTime now = LocalDateTime.now(AgentDailyReports.BUSINESS_ZONE);
        Row record = Row.ofKey(RowKey.AUTO)
                .set("agent_id", agent.id())
                .set("request_id", input.requestId())
                .set("amount_cents", amountCents)
                .set("settle_kind", kind)
                .set("cards_granted", cardsGranted)
                .set("payee_info", payeeInfo)
                .set("state", "pending")
                .set("created_at", now);
        try {
            store.insert("joker_agent_settlement", record);
        } catch (DuplicateKeyException conflict) {
            throw new ResponseStatusException(CONFLICT, "结算请求号冲突，请刷新重试");
        }
        long recordId = record.getLong("id");
        ops.audit("代理#" + agent.id(), "withdraw".equals(kind) ? "申请分佣提现" : "申请分佣兑卡",
                Long.toString(recordId), BigDecimal.valueOf(amountCents, 2).toPlainString() + " 元 · " + payeeInfo);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", recordId);
        out.put("request_id", input.requestId());
        out.put("amount_cents", amountCents);
        out.put("settle_kind", kind);
        out.put("cards_granted", cardsGranted);
        out.put("state", "pending");
        out.put("availableCommissionCents", totalCents - nextSettled);
        return out;
    }

    private static String localizeIssueReview(String state) {
        if (state == null) return "";
        return switch (state) {
            case "pending", "pending_review" -> "待复核";
            case "approved" -> "已批准并到账";
            case "issued" -> "已派发";
            case "rejected" -> "已退回";
            default -> state;
        };
    }

    private static String localizeSettlementState(String state) {
        if (state == null) return "";
        return switch (state) {
            case "pending" -> "待财务审批";
            case "approved" -> "已通过";
            case "rejected" -> "已驳回";
            default -> state;
        };
    }

    /** 代理自助导出本人名下直属会员、下级代理、营业日报、返利明细、发卡流水或结算记录 CSV（同步继承当前检索/日期/状态筛选）。 */
    @GetMapping("/export/{kind}.csv")
    @Transactional(readOnly = true)
    public void exportCsv(HttpServletRequest req, HttpServletResponse res,
                          @PathVariable String kind,
                          @RequestParam(defaultValue = "") String key,
                          @RequestParam(required = false) java.time.LocalDate start,
                          @RequestParam(required = false) java.time.LocalDate end,
                          @RequestParam(defaultValue = "all") String state) throws IOException {
        var agent = current(req);
        if (!Set.of("members", "agents", "dailyReports", "issued", "rebates", "settlements").contains(kind)) {
            throw new ResponseStatusException(NOT_FOUND);
        }
        if (key.length() > 64 || !Set.of("all", "pending", "approved", "rejected").contains(state)
                || (start != null && end != null && start.isAfter(end))) {
            throw new ResponseStatusException(BAD_REQUEST, "导出筛选参数无效");
        }
        String trimmed = key.strip();
        Long num = trimmed.matches("[0-9]{1,18}") ? Long.parseLong(trimmed) : null;
        String escaped = trimmed.isEmpty() ? "" : SupportText.escapeLike(trimmed);
        var out = CsvExport.begin(res, "agency-" + kind + "-" + agent.id() + ".csv");
        switch (kind) {
            case "members" -> {
                CsvExport.writeRow(out, "玩家UID", "玩家昵称", "注册时间", "最近登录");
                var mq = select("t_user", "userid", "nick_name", "create_date", "last_login")
                        .where(field("agent_id").eq(agent.id()));
                if (!trimmed.isEmpty()) {
                    var cond = field("nick_name").like(escaped);
                    if (num != null) cond = cond.or(field("userid").eq(num));
                    mq.and(cond);
                }
                for (var r : store.rows(mq.orderBy(field("userid").desc()).limit(5000))) {
                    CsvExport.writeRow(out, r.get("userid"), r.getString("nick_name"), r.get("create_date"), r.get("last_login"));
                }
            }
            case "agents" -> {
                CsvExport.writeRow(out, "代理编号", "登录账号", "绑定玩家UID", "房卡库存", "购卡折扣(%)", "账号状态", "登记时间");
                var aq = select(TABLE, "id", "username", "userid", "status", "cardcount", "discount", "addtime")
                        .where(field("parentid").eq(agent.id())).and(field("typeid").eq(0)).and(field("id").gt(1));
                if (!trimmed.isEmpty()) {
                    var cond = field("username").like(escaped);
                    if (num != null) cond = cond.or(field("id").eq(num)).or(field("userid").eq(num));
                    aq.and(cond);
                }
                for (var r : store.rows(aq.orderBy(field("id").desc()).limit(5000))) {
                    int st = r.getInt("status", 0);
                    String stLabel = st == 1 ? "正常启用" : (st == 0 ? "待审批" : "已停用");
                    CsvExport.writeRow(out, r.get("id"), r.getString("username"), r.get("userid"),
                            r.getInt("cardcount", 0), r.getInt("discount", 0), stLabel, r.get("addtime"));
                }
            }
            case "dailyReports" -> {
                CsvExport.writeRow(out, "营业日", "直属付费人数", "直属订单数", "直属付费金额(元)", "应计分佣(元)");
                var dq = select(AgentDailyReports.TOTAL, "business_day", "payer_count", "order_count", "paid_amount", "commission_cents")
                        .where(field("agent_id").eq(agent.id()));
                if (start != null) dq.and(field("business_day").ge(start));
                if (end != null) dq.and(field("business_day").le(end));
                if (!trimmed.isEmpty()) dq.and(field("business_day").like(escaped));
                for (var r : store.rows(dq.orderBy(field("business_day").desc()).limit(2000))) {
                    CsvExport.writeRow(out, r.get("business_day"), r.get("payer_count"), r.get("order_count"),
                            r.get("paid_amount"), BigDecimal.valueOf(r.getLong("commission_cents", 0L), 2).toPlainString());
                }
            }
            case "rebates" -> {
                CsvExport.writeRow(out, "返利单号", "充值玩家UID", "订单金额(元)", "分润层级", "本人应得返利(元)", "本人应得返利(分)", "结算时间");
                long id = agent.id();
                var rq = select("ims_tpcard", "id", "userid", "money", "create_time", "agentid", "agentincome", "parentid", "parentincome", "grandparentid", "grandparentincome")
                        .where(field("agentid").eq(id).or(field("parentid").eq(id)).or(field("grandparentid").eq(id)));
                if (start != null) rq.and(field("create_time").ge(start.atStartOfDay()));
                if (end != null) rq.and(field("create_time").lt(end.plusDays(1).atStartOfDay()));
                if (!trimmed.isEmpty()) {
                    if (num != null) rq.and(field("id").eq(num).or(field("userid").eq(num)));
                    else rq.and(field("create_time").like(escaped));
                }
                for (var r : store.rows(rq.orderBy(field("id").desc()).limit(5000))) {
                    long income = 0L;
                    List<String> tiers = new ArrayList<>(3);
                    if (r.getLong("agentid", 0L) == id) { income += r.getLong("agentincome", 0L); tiers.add("直属一级"); }
                    if (r.getLong("parentid", 0L) == id) { income += r.getLong("parentincome", 0L); tiers.add("二级分润"); }
                    if (r.getLong("grandparentid", 0L) == id) { income += r.getLong("grandparentincome", 0L); tiers.add("三级分润"); }
                    CsvExport.writeRow(out, r.get("id"), r.get("userid"),
                            BigDecimal.valueOf(r.getLong("money", 0L), 2).toPlainString(),
                            tiers.isEmpty() ? "—" : String.join("+", tiers),
                            BigDecimal.valueOf(income, 2).toPlainString(), income, r.get("create_time"));
                }
            }
            case "issued" -> {
                CsvExport.writeRow(out, "发卡单号", "玩家UID", "发卡张数", "到账后余额", "发卡说明", "复核状态", "复核备注", "创建时间");
                var iq = select("joker_ops_card_issue", "request_id", "uid", "cards", "balance_after", "reason", "review_state", "review_reason", "created_at")
                        .where(field("agent_id").eq(agent.id()));
                if (!trimmed.isEmpty()) {
                    var cond = field("request_id").like(escaped);
                    if (num != null) cond = cond.or(field("uid").eq(num));
                    iq.and(cond);
                }
                if (start != null) iq.and(field("created_at").ge(fromUnixTime(number(AgentDailyReports.start(start)))));
                if (end != null) iq.and(field("created_at").lt(fromUnixTime(number(AgentDailyReports.start(end.plusDays(1))))));
                for (var r : store.rows(iq.orderBy(field("created_at").desc()).limit(5000))) {
                    CsvExport.writeRow(out, r.getString("request_id"), r.get("uid"), r.get("cards"),
                            Objects.toString(r.get("balance_after"), ""),
                            r.getString("reason"), localizeIssueReview(r.getString("review_state")),
                            r.getString("review_reason"), r.get("created_at"));
                }
            }
            case "settlements" -> {
                CsvExport.writeRow(out, "结算单号", "类型", "结算金额(元)", "兑换房卡数", "收款/套餐说明", "审批状态", "审批人", "审批意见", "申请时间", "审批时间");
                var sq = select("joker_agent_settlement", "id", "settle_kind", "amount_cents", "cards_granted",
                        "payee_info", "state", "reviewer_name", "review_note", "created_at", "reviewed_at")
                        .where(field("agent_id").eq(agent.id()));
                if (!"all".equals(state)) sq.and(field("state").eq(state));
                if (start != null) sq.and(field("created_at").ge(start.atStartOfDay()));
                if (end != null) sq.and(field("created_at").lt(end.plusDays(1).atStartOfDay()));
                if (!trimmed.isEmpty()) {
                    var cond = field("payee_info").like(escaped).or(field("review_note").like(escaped));
                    if (num != null) cond = cond.or(field("id").eq(num));
                    sq.and(cond);
                }
                for (var r : store.rows(sq.orderBy(field("id").desc()).limit(2000))) {
                    String kLabel = "stock_exchange".equals(r.getString("settle_kind")) ? "兑换房卡库存" : "分佣提现";
                    CsvExport.writeRow(out, r.get("id"), kLabel,
                            BigDecimal.valueOf(r.getLong("amount_cents", 0L), 2).toPlainString(),
                            r.get("cards_granted"), r.getString("payee_info"),
                            localizeSettlementState(r.getString("state")),
                            r.getString("reviewer_name"), r.getString("review_note"), r.get("created_at"), r.get("reviewed_at"));
                }
            }
        }
    }

    /** 代理门户：本人转化漏斗与直属下级代理业绩排行榜（严格限定在当前登录代理下线范围内）。 */
    @GetMapping("/leaderboard")
    @Transactional(readOnly = true)
    public Map<String, Object> teamLeaderboard(HttpServletRequest req,
                                               @RequestParam(defaultValue = "7") int days,
                                               @RequestParam(defaultValue = "gmv") String sort) {
        var self = current(req);
        return leaderboard.agencyLeaderboard(self.id(), days, sort);
    }

    /** 代理门户：导出本人及直属下级代理业绩排行 CSV。 */
    @GetMapping("/leaderboard.csv")
    @Transactional(readOnly = true)
    public void exportTeamLeaderboard(HttpServletRequest req, HttpServletResponse res,
                                      @RequestParam(defaultValue = "7") int days,
                                      @RequestParam(defaultValue = "gmv") String sort) throws IOException {
        var self = current(req);
        Map<String, Object> data = leaderboard.agencyLeaderboard(self.id(), days, sort);
        List<Map<String, Object>> rows = new ArrayList<>();
        @SuppressWarnings("unchecked")
        Map<String, Object> selfRow = (Map<String, Object>) data.get("selfFunnel");
        if (selfRow != null) {
            Map<String, Object> copy = new LinkedHashMap<>(selfRow);
            copy.put("rank", "本人");
            rows.add(copy);
        }
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> subs = (List<Map<String, Object>>) data.getOrDefault("subAgents", List.of());
        rows.addAll(subs);
        var out = CsvExport.begin(res, "agency-leaderboard-" + self.id() + "-" + days + "d.csv");
        leaderboard.writeLeaderboardCsv(out, rows);
        ops.auditNewTx("代理#" + self.id(), "导出下级业绩排行", Long.toString(self.id()),
                days + "d · sort=" + sort + " · 条数=" + rows.size());
    }

    /** 代理门户：本人伞下三级代理拓扑树（严格锁定当前登录代理自身 ID，绝不返回上级信息）。 */
    @GetMapping("/team-tree")
    @Transactional(readOnly = true)
    public Map<String, Object> agencyTeamTree(HttpServletRequest req,
                                              @RequestParam(defaultValue = "30") int days) {
        var self = current(req);
        return agentTree.buildTree(self.id(), days, false);
    }

    /** 代理门户：导出本人伞下三级代理拓扑树 CSV。 */
    @GetMapping("/team-tree.csv")
    @Transactional(readOnly = true)
    public void exportAgencyTeamTree(HttpServletRequest req, HttpServletResponse res,
                                     @RequestParam(defaultValue = "30") int days) throws IOException {
        var self = current(req);
        Map<String, Object> tree = agentTree.buildTree(self.id(), days, false);
        var out = CsvExport.begin(res, "agency-team-tree-" + self.id() + "-" + days + "d.csv");
        agentTree.writeTreeCsv(out, tree);
        ops.auditNewTx("代理#" + self.id(), "导出代理团队架构", Long.toString(self.id()),
                days + "d · L1=" + tree.get("level1Count") + " · L2=" + tree.get("level2Count"));
    }

    /** 代理门户：本人三级分佣余额瀑布与逐笔订单归因对账单（严格锁定当前会话代理 ID，绝不返回上下级账目）。 */
    @GetMapping("/statement")
    @Transactional(readOnly = true)
    public Map<String, Object> commissionStatement(HttpServletRequest req,
                                                   @RequestParam(required = false) java.time.LocalDate start,
                                                   @RequestParam(required = false) java.time.LocalDate end,
                                                   @RequestParam(defaultValue = "all") String tier,
                                                   @RequestParam(defaultValue = "") String key,
                                                   @RequestParam(defaultValue = "0") int page) {
        var self = current(req);
        if (statementService == null) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "分佣对账服务未就绪");
        return statementService.statement(self.id(), start, end, tier, key, page, false);
    }

    /** 代理门户：导出本人分佣对账单明细 CSV（最多 5000 条）。 */
    @GetMapping("/statement.csv")
    @Transactional(readOnly = true)
    public void exportCommissionStatement(HttpServletRequest req, HttpServletResponse res,
                                          @RequestParam(required = false) java.time.LocalDate start,
                                          @RequestParam(required = false) java.time.LocalDate end,
                                          @RequestParam(defaultValue = "all") String tier,
                                          @RequestParam(defaultValue = "") String key) throws IOException {
        var self = current(req);
        if (statementService == null) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "分佣对账服务未就绪");
        Map<String, Object> data = statementService.statement(self.id(), start, end, tier, key, 0, true);
        var out = CsvExport.begin(res, "agency-statement-" + self.id() + "-" + data.get("start") + "_" + data.get("end") + ".csv");
        statementService.writeStatementCsv(out, data);
        @SuppressWarnings("unchecked")
        int count = ((List<?>) data.getOrDefault("rows", List.of())).size();
        ops.auditNewTx("代理#" + self.id(), "导出代理分佣对账明细", Long.toString(self.id()),
                data.get("start") + "~" + data.get("end") + " · tier=" + tier + " · 条数=" + count);
    }

    /** 代理门户：营业日报单日逐笔归因明细下钻（命中 joker_agent_report_detail 主键前缀）。 */
    @GetMapping("/daily-details")
    @Transactional(readOnly = true)
    public Map<String, Object> dailyReportDetails(HttpServletRequest req,
                                                  @RequestParam java.time.LocalDate day,
                                                  @RequestParam(defaultValue = "0") int page) {
        var self = current(req);
        if (statementService == null) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "分佣对账服务未就绪");
        return statementService.dailyDetails(self.id(), day, page);
    }

    /** 代理门户：本人直属沉睡高价值会员召回雷达（严格锁定 agent_id = 本人、仅正常状态、零敏感 PII）。 */
    @GetMapping("/member-recall")
    @Transactional(readOnly = true)
    public Map<String, Object> memberRecall(HttpServletRequest req,
                                            @RequestParam(defaultValue = "7") int inactiveDays,
                                            @RequestParam(defaultValue = "5000") long minPaidCents,
                                            @RequestParam(defaultValue = "180") int lookbackDays,
                                            @RequestParam(defaultValue = "100") int limit) {
        var self = current(req);
        if (statementService == null) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "会员召回服务未就绪");
        if (limit < 1 || limit > 100) throw new ResponseStatusException(BAD_REQUEST, "返回条数须在 1 至 100 之间");
        return statementService.memberRecall(self.id(), inactiveDays, minPaidCents, lookbackDays, limit);
    }

    /** 代理门户：导出本人直属沉睡高价值会员召回名单 CSV（最多 500 人）。 */
    @GetMapping("/member-recall.csv")
    @Transactional(readOnly = true)
    public void exportMemberRecall(HttpServletRequest req, HttpServletResponse res,
                                   @RequestParam(defaultValue = "7") int inactiveDays,
                                   @RequestParam(defaultValue = "5000") long minPaidCents,
                                   @RequestParam(defaultValue = "180") int lookbackDays) throws IOException {
        var self = current(req);
        if (statementService == null) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "会员召回服务未就绪");
        Map<String, Object> data = statementService.memberRecall(self.id(), inactiveDays, minPaidCents, lookbackDays, 500);
        var out = CsvExport.begin(res, "agency-member-recall-" + self.id() + "-" + inactiveDays + "d.csv");
        statementService.writeRecallCsv(out, data);
        @SuppressWarnings("unchecked")
        int count = ((List<?>) data.getOrDefault("rows", List.of())).size();
        ops.auditNewTx("代理#" + self.id(), "导出代理沉睡会员召回", Long.toString(self.id()),
                inactiveDays + "d · minCents=" + minPaidCents + " · 人数=" + count);
    }

    /** 代理门户：本人直属下级代理健康态势与个人 L1/L2/L3 分佣构成（严禁泄露平台 surplus 及上级/同级数据）。 */
    @GetMapping("/team-health")
    @Transactional(readOnly = true)
    public Map<String, Object> teamHealth(HttpServletRequest req,
                                          @RequestParam(defaultValue = "14") int days,
                                          @RequestParam(defaultValue = "all") String lifecycle) {
        var self = current(req);
        if (agentHealth == null) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "下级健康分析服务未就绪");
        return agentHealth.analyzeAgency(self.id(), days, lifecycle);
    }

    /** 代理门户：导出本人直属下级代理健康周报 CSV。 */
    @GetMapping("/team-health.csv")
    @Transactional(readOnly = true)
    public void exportTeamHealth(HttpServletRequest req, HttpServletResponse res,
                                 @RequestParam(defaultValue = "14") int days,
                                 @RequestParam(defaultValue = "all") String lifecycle,
                                 @RequestParam(defaultValue = "lifecycle") String section) throws IOException {
        var self = current(req);
        if (agentHealth == null) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "下级健康分析服务未就绪");
        AgentHealthService.validateCsvSection(section);
        Map<String, Object> data = agentHealth.analyzeAgency(self.id(), days, lifecycle);
        var out = CsvExport.begin(res, "agency-team-health-" + self.id() + "-" + section.strip() + "-" + days + "d.csv");
        agentHealth.writeCsv(out, section, data, false);
        ops.auditNewTx("代理#" + self.id(), "导出下级代理健康周报", Long.toString(self.id()),
                section.strip() + "/" + days + "d · lifecycle=" + lifecycle);
    }

    /** 代理门户：直属会员房卡耗损、活跃补卡商机与派卡动销诊断（无条件锁定本人 agentId，严禁泄露他人/全局数据）。 */
    @GetMapping("/member-card-burn")
    @Transactional(readOnly = true)
    public Map<String, Object> memberCardBurn(HttpServletRequest req,
                                              @RequestParam(defaultValue = "14") int days) {
        var self = current(req);
        if (memberCardBurn == null) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "会员耗卡与补卡商机服务未就绪");
        return memberCardBurn.analyzeAgency(self.id(), days);
    }

    /** 代理门户：导出直属会员补卡商机或派卡动销 CSV。 */
    @GetMapping("/member-card-burn.csv")
    @Transactional(readOnly = true)
    public void exportMemberCardBurn(HttpServletRequest req, HttpServletResponse res,
                                     @RequestParam(defaultValue = "14") int days,
                                     @RequestParam(defaultValue = "replenishLeads") String section) throws IOException {
        var self = current(req);
        if (memberCardBurn == null) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "会员耗卡与补卡商机服务未就绪");
        AgentMemberCardBurnService.validateCsvSection(section, false);
        Map<String, Object> data = memberCardBurn.analyzeAgency(self.id(), days);
        var out = CsvExport.begin(res, "agency-member-burn-" + self.id() + "-" + section.strip() + "-" + days + "d.csv");
        memberCardBurn.writeCsv(out, section, data, false);
        ops.auditNewTx("代理#" + self.id(), "导出直属会员补卡商机与派卡动销", Long.toString(self.id()),
                section.strip() + "/" + days + "d");
    }
}
