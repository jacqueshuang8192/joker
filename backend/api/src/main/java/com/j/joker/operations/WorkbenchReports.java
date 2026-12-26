package com.j.joker.operations;

import com.j.joker.constants.Constants;
import com.j.joker.datasource.FlexStore;
import com.j.joker.mapper.RiskRadarMapper;
import com.mybatisflex.core.query.QueryCondition;
import com.mybatisflex.core.query.QueryWrapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.*;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import static com.j.joker.datasource.FlexStore.field;
import static com.j.joker.datasource.FlexStore.select;
import static com.mybatisflex.core.query.QueryMethods.coalesce;
import static com.mybatisflex.core.query.QueryMethods.count;
import static com.mybatisflex.core.query.QueryMethods.number;
import static com.mybatisflex.core.query.QueryMethods.sum;
import static org.springframework.http.HttpStatus.*;

/** 旧后台的跨账号查询在服务端限定岗位、字段和每页数量。账号密钥与支付凭据不会进入结果。 */
@RestController
@RequestMapping("/ops/workbench")
public class WorkbenchReports {
    private final OperationsController auth;
    private final FlexStore db;
    private final ClubLeaderboardService clubLeaderboard;
    private final RiskRadarMapper riskRadarMapper;
    private final OpsTrendService opsTrends;
    private final AgentTreeService agentTree;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.j.joker.mapper.OpsTrendMapper opsTrendMapper;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private CohortAnalyticsService cohortAnalytics;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private GameRiskService gameRisk;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private PlaystyleDiagnosticsService playstyleDiagnostics;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private QuickSearchService quickSearch;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private CrashDiagnosticsService crashDiagnostics;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private PromotionFunnelService promotionFunnel;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private PlayerRelationService playerRelations;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private MallAnalyticsService mallAnalytics;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private ClubGovernanceService clubGovernance;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private UnionCrossClubService unionGovernance;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private PlayerSecurityRadarService playerSecurityRadar;
    WorkbenchReports(OperationsController auth, FlexStore db,
                     ClubLeaderboardService clubLeaderboard, RiskRadarMapper riskRadarMapper,
                     OpsTrendService opsTrends, AgentTreeService agentTree) {
        this.auth = auth;
        this.db = db;
        this.clubLeaderboard = clubLeaderboard;
        this.riskRadarMapper = riskRadarMapper;
        this.opsTrends = opsTrends;
        this.agentTree = agentTree;
    }
    @ModelAttribute void noCache(HttpServletResponse res){ res.setHeader("Cache-Control","no-store"); }

    record Report(String permission,String from,String columns,String keys,String order) {}
    private static final Map<String,Report> REPORTS = Map.ofEntries(
        Map.entry("members",new Report("players","t_user","t_user.userid,t_user.nick_name,t_username_credential.username,t_user.state,t_user.agent_id,t_user.phone,t_user.wechat,t_user.create_date,t_user.last_login","t_user.userid:n,t_user.agent_id:n,t_user.nick_name:s,t_username_credential.username:s","t_user.userid DESC")),
        Map.entry("agents",new Report("agents","ims_tpuser","id,username,userid,parentid,status,cardcount,discount,commission_cardA,commission_cardB,commission_cardC,settled_commission_cents,addtime","id:n,username:s,userid:n,parentid:n","id DESC")),
        Map.entry("applications",new Report("agents","ims_tpuser","id,username,userid,status,parentid,addtime","id:n,userid:n,status:n","id DESC")),
        Map.entry("rebates",new Report("ledger","ims_tpcard","id,userid,money,agentid,agentincome,parentid,parentincome,grandparentid,grandparentincome,surplus,create_time","userid:n,agentid:n,parentid:n,grandparentid:n","id DESC")),
        Map.entry("agentReports",new Report("ledger","ims_tpagentgoldreport","id,agent_id,date,player_count,play_count,order_count,use_money,surplus","agent_id:n","date DESC,id DESC")),
        Map.entry("clubs",new Report("clubs","t_group_player","group_id,group_name,ower_id,show_group_id,create_time","group_id:n,show_group_id:n,ower_id:n,group_name:s","group_id DESC")),
        Map.entry("unions",new Report("clubs","t_group_union","id,union_name,cost_pattern,commission,create_time","id:n,union_name:s","id DESC")),
        Map.entry("clubMembers",new Report("clubs","t_player_group","t_player_group.id,t_player_group.group_id,t_group_player.show_group_id,t_group_player.group_name,t_player_group.player_id,t_user.nick_name,t_player_group.up_player_id,t_player_group.player_type,t_player_group.create_time","t_player_group.group_id:n,t_group_player.show_group_id:n,t_player_group.player_id:n,t_player_group.up_player_id:n,t_user.nick_name:s,t_group_player.group_name:s","t_player_group.id DESC")),
        Map.entry("promoters",new Report("promotion","t_yaoqing_bangding","id,user_id,promoter_id,promoter_name,date,yaoqing_roomcards","user_id:n,promoter_id:n","id DESC")),
        Map.entry("orders",new Report("orders","ims_tporders","ims_tporders.orderid,ims_tporders.order_no,ims_tporders.player_id,ims_tporders.goodsid,ims_tporders.count,ims_tporders.price,joker_ops_order_edit.display_price,ims_tporders.ordersstatus,joker_ops_order_edit.note,ims_tporders.create_at","ims_tporders.orderid:n,ims_tporders.player_id:n,ims_tporders.order_no:s","ims_tporders.orderid DESC")),
        Map.entry("issued",new Report("issue","joker_ops_card_issue","request_id,uid,agent_id,cards,balance_after,reason,operator_name,created_at","uid:n,agent_id:n,request_id:s","created_at DESC,request_id DESC")),
        Map.entry("complaints",new Report("tickets","ims_tpcomplaint","id,user_id,type,advice,addtime","user_id:n,id:n,advice:s","id DESC")),
        Map.entry("feedback",new Report("tickets","t_feedback","id,user_id,content,date","user_id:n,id:n,content:s","id DESC")),
        Map.entry("publishedArticles",new Report("promotion","joker_ops_article","id,title,updated_at","id:n,title:s","id DESC")),
        Map.entry("articles",new Report("content","joker_ops_article","id,title,content,published,updated_at","id:n,title:s","id DESC")),
        Map.entry("tests",new Report("system","t_test_config","userid,level,isTest,status,create_time","userid:n,level:n","create_time DESC,userid,level")),
        Map.entry("gameMessages",new Report("system","t_game_message","id,uid,level,type,msg,date","id:n,uid:n,level:n,type:n,msg:s","id DESC")),
        Map.entry("games",new Report("rooms","t_game","game_Id,name,level,type,is_show,status","game_Id:n,level:n,name:s","game_Id DESC"))
    );

    private static void applySearch(QueryWrapper query, Report report, String key) {
        String trimmed = key == null ? "" : key.strip();
        if (trimmed.isEmpty()) return;
        boolean numeric = trimmed.matches("[0-9]{1,18}");
        String escaped = SupportText.escapeLike(trimmed);
        QueryCondition matches = null;
        for (String search : report.keys().split(",")) {
            String[] parts = search.split(":");
            if (parts[1].equals("n") && !numeric) continue;
            var condition = parts[1].equals("n")
                    ? field(parts[0]).eq(Long.valueOf(trimmed))
                    : field(parts[0]).like(escaped);
            matches = matches == null ? condition : matches.or(condition);
        }
        if (matches == null) {
            query.and(field(report.keys().split(",")[0].split(":")[0]).eq(-1));
            return;
        }
        query.and(matches);
    }

    @GetMapping("/reports/{kind}")
    public List<Map<String,Object>> records(HttpServletRequest req,@PathVariable String kind,
            @RequestParam(defaultValue="") String key,@RequestParam(defaultValue="0") int page,
            @RequestParam(defaultValue="all") String status,
            @RequestParam(required=false) Long agentId,
            @RequestParam(defaultValue="") String ip,
            @RequestParam(required=false) Integer role,
            @RequestParam(required=false) Integer msgType,
            @RequestParam(required=false) Integer level,
            @RequestParam(required=false) java.time.LocalDate day) {
        var report=REPORTS.get(kind);
        if(report==null) throw new ResponseStatusException(NOT_FOUND);
        auth.permit(req,report.permission());
        if(page<0 || page>100000 || key.length()>100 || (agentId != null && agentId < 0)) throw new ResponseStatusException(BAD_REQUEST);
        String trimmedIp = ip == null ? "" : ip.strip();
        if ("members".equals(kind) && !trimmedIp.isEmpty()) {
            if (!RiskRadarController.isValidIpFilter(trimmedIp)) {
                throw new ResponseStatusException(BAD_REQUEST, "客户端 IP 格式无效");
            }
            if (!Set.of("all", "normal", "banned", "agent").contains(status)) {
                throw new ResponseStatusException(BAD_REQUEST, "会员状态筛选无效");
            }
            String trimmedKey = key.strip();
            Long numericKey = trimmedKey.matches("[0-9]{1,18}") ? Long.valueOf(trimmedKey) : null;
            String likeKey = trimmedKey.isEmpty() ? "" : SupportText.escapeLike(trimmedKey);
            if (page > 200) return List.of();
            var rows = riskRadarMapper.findMembersByIp(
                    trimmedIp, status, agentId, trimmedKey, likeKey, numericKey, page * 50, 51);
            if (!rows.isEmpty()) enrichMemberRows(rows);
            return rows;
        }
        var query=select(report.from(),report.columns().split(","));
        if(kind.equals("members")) {
            query.leftJoin("t_username_credential").on(field("t_username_credential.user_id").eq(field("t_user.userid")));
            if (!applyMemberFilter(query, status, agentId)) {
                return List.of();
            }
        }
        if(kind.equals("orders")) {
            joinVisibleOrders(query);
            applyOrderFilter(query, status, day);
        }
        if(kind.equals("agents") || kind.equals("applications")) {
            query.and(field("typeid").eq(0)).and(field("id").gt(1));
        }
        if(kind.equals("agents")) {
            applyAgentFilter(query, status);
        }
        if(kind.equals("clubMembers")) {
            query.leftJoin("t_group_player").on(field("t_group_player.group_id").eq(field("t_player_group.group_id")))
                 .leftJoin("t_user").on(field("t_user.userid").eq(field("t_player_group.player_id")));
            if (role != null) {
                if (!Set.of(0, 1, 2, 3).contains(role)) throw new ResponseStatusException(BAD_REQUEST, "俱乐部角色筛选无效");
                if (role == 3) query.and(coalesce(field("t_player_group.player_type"), number(3)).eq(3));
                else query.and(field("t_player_group.player_type").eq(role));
            }
        }
        if(kind.equals("applications")) query.and(field("status").eq(0));
        if(kind.equals("issued")) query.and(field("balance_after").isNotNull());
        if(kind.equals("publishedArticles")) query.and(field("published").eq(true));
        if(kind.equals("gameMessages")) {
            if (msgType != null) {
                if (msgType < 0 || msgType > 100) throw new ResponseStatusException(BAD_REQUEST, "异常类型筛选无效");
                query.and(field("type").eq(msgType));
            }
            if (level != null) {
                if (level < 0 || level > 100_000) throw new ResponseStatusException(BAD_REQUEST, "场次筛选无效");
                query.and(field("level").eq(level));
            }
        }

        String trimmed = key.strip();
        if (!trimmed.isEmpty()) {
            boolean numeric = trimmed.matches("[0-9]{1,18}");
            boolean hasStringSearch = Arrays.stream(report.keys().split(",")).anyMatch(k -> k.endsWith(":s"));
            if (!numeric && !hasStringSearch) return List.of();
            applySearch(query, report, trimmed);
        }
        for(String sort:report.order().split(",")) {
            String[] parts=sort.split(" ");
            query.orderBy(field(parts[0]),parts.length==1);
        }
        var rows = db.list(query.limit((long)page*50,51));
        if ("members".equals(kind) && !rows.isEmpty()) {
            enrichMemberRows(rows);
        } else if ("agents".equals(kind) && !rows.isEmpty()) {
            enrichAgentCommissionTotals(rows);
        } else if ("clubs".equals(kind) && !rows.isEmpty()) {
            enrichClubOwners(rows);
        } else if ("clubMembers".equals(kind)) {
            for (var r : rows) {
                if (r.get("player_type") == null) r.put("player_type", 3);
            }
        }
        return rows;
    }

    private boolean applyMemberFilter(QueryWrapper query, String status, Long agentId) {
        if (!Set.of("all", "normal", "banned", "agent").contains(status)) {
            throw new ResponseStatusException(BAD_REQUEST, "会员状态筛选无效");
        }
        if ("banned".equals(status)) query.and(field("t_user.state").eq("0"));
        else if ("normal".equals(status)) query.and(field("t_user.state").eq("1"));
        else if ("agent".equals(status)) {
            Set<Long> agentUids = new LinkedHashSet<>();
            for (var r : db.rows(select("ims_tpuser", "userid")
                    .where(field("typeid").eq(0)).and(field("id").gt(1)).and(field("userid").gt(0)))) {
                Long uid = r.getLong("userid");
                if (uid != null && uid > 0) agentUids.add(uid);
            }
            if (agentUids.isEmpty()) return false;
            query.and(field("t_user.userid").in(agentUids));
        }
        if (agentId != null) query.and(field("t_user.agent_id").eq(agentId));
        return true;
    }

    private static void applyAgentFilter(QueryWrapper query, String status) {
        if (!Set.of("all", "active", "pending", "disabled").contains(status)) {
            throw new ResponseStatusException(BAD_REQUEST, "代理状态筛选无效");
        }
        if ("active".equals(status)) query.and(field("status").eq(1));
        else if ("pending".equals(status)) query.and(field("status").eq(0));
        else if ("disabled".equals(status)) query.and(field("status").eq(-1));
    }

    private void enrichMemberRows(List<Map<String, Object>> rows) {
        List<Long> uids = new ArrayList<>(rows.size());
        boolean needIpFetch = false;
        for (var r : rows) {
            if (r.get("userid") instanceof Number n) uids.add(n.longValue());
            if (!r.containsKey("last_logon_ip")) needIpFetch = true;
        }
        Set<Long> boundUids = new HashSet<>();
        Map<Long, Map<String, Object>> playerIps = new HashMap<>();
        if (!uids.isEmpty()) {
            for (var bindRow : db.rows(select("joker_wechat_account", "uid").where(field("uid").in(uids)))) {
                Long bUid = bindRow.getLong("uid");
                if (bUid != null) boundUids.add(bUid);
            }
            if (needIpFetch) {
                for (var pRow : db.list(select("t_player", "player_id", "LastLogonIP", "RegisterIP")
                        .where(field("player_id").in(uids)))) {
                    if (pRow.get("player_id") instanceof Number n) {
                        playerIps.put(n.longValue(), pRow);
                    }
                }
            }
        }
        for (var r : rows) {
            Object rawUid = r.get("userid");
            Object legacyWechat = r.remove("wechat");
            Object rawPhone = r.remove("phone");
            long uid = rawUid instanceof Number n ? n.longValue() : 0L;
            boolean bound = (uid > 0 && boundUids.contains(uid))
                    || (legacyWechat instanceof String s && !s.isBlank());
            r.put("phone_bound", PlayerServiceProfile.maskPhone(rawPhone == null ? null : rawPhone.toString()));
            r.put("wechat_bound", bound ? "已绑定" : "未绑定");
            if (needIpFetch) {
                var p = playerIps.get(uid);
                String lastIp = p == null ? "" : Objects.toString(p.get("LastLogonIP"), "").strip();
                String regIp = p == null ? "" : Objects.toString(p.get("RegisterIP"), "").strip();
                r.put("last_logon_ip", lastIp);
                r.put("register_ip", regIp);
            }
        }
    }

    /** 批量聚合当前页代理的历史 ims_tpcard 分润账本，与三级累计列取较大值，避免旧账代理总分佣显示低于已结算金额。 */
    private void enrichAgentCommissionTotals(List<Map<String, Object>> rows) {
        List<Long> ids = new ArrayList<>(rows.size());
        for (var r : rows) {
            if (r.get("id") instanceof Number n) ids.add(n.longValue());
        }
        Map<Long, Long> ledgerByAgent = new HashMap<>();
        if (!ids.isEmpty()) {
            String[][] tiers = {{"agentid", "agentincome"}, {"parentid", "parentincome"}, {"grandparentid", "grandparentincome"}};
            for (String[] tier : tiers) {
                var q = QueryWrapper.create()
                        .select(field(tier[0]).as("aid"), coalesce(sum(field(tier[1])), number(0)).as("cents"))
                        .from("ims_tpcard")
                        .where(field(tier[0]).in(ids))
                        .groupBy(field(tier[0]));
                for (var row : db.rows(q)) {
                    Long aid = row.getLong("aid");
                    if (aid != null) {
                        ledgerByAgent.merge(aid, Math.max(0L, row.getLong("cents", 0L)), Math::addExact);
                    }
                }
            }
        }
        for (var r : rows) {
            long aid = r.get("id") instanceof Number n ? n.longValue() : 0L;
            long colA = r.get("commission_cardA") instanceof Number n ? Math.max(0L, n.longValue()) : 0L;
            long colB = r.get("commission_cardB") instanceof Number n ? Math.max(0L, n.longValue()) : 0L;
            long colC = r.get("commission_cardC") instanceof Number n ? Math.max(0L, n.longValue()) : 0L;
            long colSum = Math.addExact(Math.addExact(colA, colB), colC);
            long total = Math.max(colSum, ledgerByAgent.getOrDefault(aid, 0L));
            long settled = r.get("settled_commission_cents") instanceof Number n ? Math.max(0L, n.longValue()) : 0L;
            r.put("total_commission_cents", total);
            r.put("available_commission_cents", Math.max(0L, total - settled));
        }
    }

    private void enrichClubOwners(List<Map<String, Object>> rows) {
        Set<Long> ownerIds = new HashSet<>();
        for (var r : rows) {
            if (r.get("ower_id") instanceof Number n && n.longValue() > 0) ownerIds.add(n.longValue());
        }
        Map<Long, String> names = new HashMap<>();
        if (!ownerIds.isEmpty()) {
            for (var u : db.rows(select("t_user", "userid", "nick_name").where(field("userid").in(ownerIds)))) {
                Long uid = u.getLong("userid");
                if (uid != null) names.put(uid, Objects.toString(u.getString("nick_name"), ""));
            }
        }
        for (var r : rows) {
            if (r.get("ower_id") instanceof Number n && n.longValue() > 0) {
                r.put("owner_name", names.getOrDefault(n.longValue(), ""));
            }
        }
    }

    static QueryWrapper joinVisibleOrders(QueryWrapper query) {
        query.leftJoin("joker_ops_order_edit").on(field("joker_ops_order_edit.order_id").eq(field("ims_tporders.orderid")));
        return query.and(field("joker_ops_order_edit.hidden").isNull().or(field("joker_ops_order_edit.hidden").eq(false)));
    }

    private static void applyOrderFilter(QueryWrapper query, String status, java.time.LocalDate day) {
        if (!Set.of("all", "paid", "pending").contains(status)) {
            throw new ResponseStatusException(BAD_REQUEST, "订单状态筛选无效");
        }
        if ("paid".equals(status)) query.and(field("ims_tporders.ordersstatus").eq(1));
        else if ("pending".equals(status)) query.and(field("ims_tporders.ordersstatus").eq(0));
        if (day != null) {
            long from = AgentDailyReports.start(day);
            long until = AgentDailyReports.start(day.plusDays(1));
            var byCallback = field("ims_tporders.callback_time").gt(0)
                    .and(field("ims_tporders.callback_time").ge(from))
                    .and(field("ims_tporders.callback_time").lt(until));
            var byCreated = coalesce(field("ims_tporders.callback_time"), number(0)).le(0)
                    .and(field("ims_tporders.create_at").ge(from))
                    .and(field("ims_tporders.create_at").lt(until));
            query.and(byCallback.or(byCreated));
        }
    }

    /** 实时统计当前筛选条件下的充值订单笔数与金额汇总（供订单列表顶部 SummaryStrip 使用）。 */
    @GetMapping("/orders/summary")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String, Object> ordersSummary(HttpServletRequest req,
                                             @RequestParam(defaultValue = "") String key,
                                             @RequestParam(defaultValue = "all") String status,
                                             @RequestParam(required = false) java.time.LocalDate day) {
        auth.permit(req, "orders");
        if (key.length() > 100 || !Set.of("all", "paid", "pending").contains(status)) {
            throw new ResponseStatusException(BAD_REQUEST);
        }
        var report = REPORTS.get("orders");
        String trimmed = key.strip();

        long paidCount = 0L;
        java.math.BigDecimal paidOriginal = java.math.BigDecimal.ZERO;
        java.math.BigDecimal paidDisplay = java.math.BigDecimal.ZERO;
        if (!"pending".equals(status)) {
            var paidQuery = joinVisibleOrders(QueryWrapper.create()
                    .select(
                            count().as("paid_count"),
                            coalesce(sum(field("ims_tporders.price")), number(0)).as("orig_sum"),
                            coalesce(sum(coalesce(field("joker_ops_order_edit.display_price"),
                                    field("ims_tporders.price"))), number(0)).as("disp_sum"))
                    .from("ims_tporders"));
            applyOrderFilter(paidQuery, "paid", day);
            if (!trimmed.isEmpty()) applySearch(paidQuery, report, trimmed);
            var paidRows = db.rows(paidQuery);
            if (!paidRows.isEmpty()) {
                var row = paidRows.getFirst();
                paidCount = Math.max(0L, row.getLong("paid_count", 0L));
                java.math.BigDecimal orig = row.getBigDecimal("orig_sum");
                java.math.BigDecimal disp = row.getBigDecimal("disp_sum");
                if (orig != null) paidOriginal = orig;
                if (disp != null) paidDisplay = disp;
            }
        }

        long pendingCount = 0L;
        if (!"paid".equals(status)) {
            var pendingQuery = joinVisibleOrders(QueryWrapper.create().from("ims_tporders"));
            applyOrderFilter(pendingQuery, "pending", day);
            if (!trimmed.isEmpty()) applySearch(pendingQuery, report, trimmed);
            pendingCount = db.count(pendingQuery);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("totalCount", paidCount + pendingCount);
        out.put("paidCount", paidCount);
        out.put("pendingCount", pendingCount);
        out.put("paidOriginalAmount", paidOriginal.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString());
        out.put("paidDisplayAmount", paidDisplay.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString());
        return out;
    }

    /** 查询在售充值商品选项（允许具备 orders/orderWrite 权限的岗位在新增待付订单时直接选择，无需开放全量 CMS 写权限）。 */
    @GetMapping("/orders/products")
    public List<Map<String, Object>> orderProducts(HttpServletRequest req) {
        auth.permitAny(req, "orders", "orderWrite", "content");
        return db.list(select("ims_tpgoods", "goodsid", "goodsname", "goodsprice", "cardnum", "category_type")
                .where(field("goodsstatus").eq("1"))
                .orderBy(field("goodsprice").asc(), field("goodsid").asc())
                .limit(200));
    }

    @GetMapping("/overview")
    public Map<String,Object> overview(HttpServletRequest req) {
        var identity=auth.session(req);
        var perms=identity.permissions();
        var data=new LinkedHashMap<String,Object>();
        java.time.LocalDate today = java.time.LocalDate.now(AgentDailyReports.BUSINESS_ZONE);
        long todayStart = AgentDailyReports.start(today);
        long tomorrowStart = AgentDailyReports.start(today.plusDays(1));
        if(perms.contains("players")) {
            data.put("members",db.count(QueryWrapper.create().from("t_user")));
            data.put("todayNewUsers", db.count(QueryWrapper.create().from("t_user")
                    .where(field("create_date").ge(LocalDateTime.ofInstant(Instant.ofEpochSecond(todayStart), AgentDailyReports.BUSINESS_ZONE)))
                    .and(field("create_date").lt(LocalDateTime.ofInstant(Instant.ofEpochSecond(tomorrowStart), AgentDailyReports.BUSINESS_ZONE)))));
        }
        if(perms.contains("tickets")) {
            data.put("cases",db.count(QueryWrapper.create().from("joker_ops_case").where(field("state").eq("open"))));
            data.put("staffUnreadCases",db.count(QueryWrapper.create().from("joker_ops_case")
                    .where(field("state").eq("open")).and(field("staff_unread").gt(0))));
            data.put("unreadChats",db.count(QueryWrapper.create().from("joker_support_session")
                    .where(field("status").eq("open")).and(field("unread_for_staff").gt(0))));
        }
        if(perms.contains("orders") || perms.contains("ledger")) {
            if(perms.contains("orders")) {
                data.put("orders",db.count(joinVisibleOrders(QueryWrapper.create().from("ims_tporders")).and(field("ordersstatus").eq(0))));
            }
            long sevenDayStart = AgentDailyReports.start(today.minusDays(6));
            Map<java.time.LocalDate, java.math.BigDecimal> dayAmount = new LinkedHashMap<>();
            Map<java.time.LocalDate, Integer> dayOrders = new LinkedHashMap<>();
            Map<java.time.LocalDate, Integer> dayPayers = new LinkedHashMap<>();
            for (int i = 6; i >= 0; i--) {
                java.time.LocalDate d = today.minusDays(i);
                dayAmount.put(d, java.math.BigDecimal.ZERO);
                dayOrders.put(d, 0);
                dayPayers.put(d, 0);
            }
            if (opsTrendMapper != null) {
                // 使用索引聚合 SQL（最多返回 7 行），避免将 7 天全量订单拉入 JVM 内存
                java.time.LocalDate startDay = today.minusDays(6);
                for (var r : opsTrendMapper.dailyRevenue(sevenDayStart, tomorrowStart)) {
                    if (!(r.get("day_offset") instanceof Number offNum)) continue;
                    long off = offNum.longValue();
                    if (off < 0 || off > 6) continue;
                    java.time.LocalDate d = startDay.plusDays(off);
                    if (!dayAmount.containsKey(d)) continue;
                    java.math.BigDecimal price = java.math.BigDecimal.ZERO;
                    Object rawPrice = r.get("paid_amount");
                    if (rawPrice instanceof java.math.BigDecimal bd) price = bd;
                    else if (rawPrice != null) {
                        try { price = new java.math.BigDecimal(rawPrice.toString()); } catch (NumberFormatException ignored) {}
                    }
                    dayAmount.put(d, price);
                    dayOrders.put(d, r.get("paid_orders") instanceof Number n ? n.intValue() : 0);
                    dayPayers.put(d, r.get("unique_payers") instanceof Number n ? n.intValue() : 0);
                }
            }
            data.put("todayPaidAmount", dayAmount.get(today).toPlainString());
            data.put("todayPaidOrders", dayOrders.get(today));
            data.put("todayPayers", dayPayers.get(today));
            List<Map<String, Object>> trend = new ArrayList<>(7);
            for (var d : dayAmount.keySet()) {
                Map<String, Object> pt = new LinkedHashMap<>();
                pt.put("day", d.toString());
                pt.put("paidAmount", dayAmount.get(d).toPlainString());
                pt.put("orderCount", dayOrders.get(d));
                pt.put("payerCount", dayPayers.get(d));
                trend.add(pt);
            }
            data.put("last7Days", trend);
        }
        if(perms.contains("issueReview")) {
            data.put("pendingCardReviews", db.count(QueryWrapper.create().from("joker_ops_card_issue").where(field("review_state").eq("pending"))));
        }
        if(perms.contains("fulfill") || perms.contains("content")) {
            data.put("pendingRedemptions", db.count(QueryWrapper.create().from("t_exchange_history").where(field("status").eq(Constants.NOT_SEND))));
        }
        if(perms.contains("agents")) {
            data.put("pendingAgents", db.count(QueryWrapper.create().from("ims_tpuser")
                    .where(field("status").eq(0)).and(field("typeid").eq(0)).and(field("id").gt(1))));
        }
        if(perms.contains("ledger")) {
            data.put("pendingAgentSettlements", db.count(QueryWrapper.create().from("joker_agent_settlement").where(field("state").eq("pending"))));
        }
        if(perms.contains("clubs")) data.put("clubs",db.count(QueryWrapper.create().from("t_group_player")));
        return data;
    }

    /**
     * 轻量待办与未读告警轮询接口（供顶部/侧栏徽标每 25 秒刷新，避免扫描 t_user 与未支付订单全表）。
     */
    @GetMapping("/alerts")
    public Map<String, Long> alerts(HttpServletRequest req) {
        var identity = auth.session(req);
        var perms = identity.permissions();
        Map<String, Long> out = new LinkedHashMap<>();
        if (perms.contains("tickets")) {
            out.put("unreadChats", db.count(QueryWrapper.create().from("joker_support_session")
                    .where(field("status").eq("open")).and(field("unread_for_staff").gt(0))));
            out.put("openCases", db.count(QueryWrapper.create().from("joker_ops_case")
                    .where(field("state").eq("open"))));
            out.put("staffUnreadCases", db.count(QueryWrapper.create().from("joker_ops_case")
                    .where(field("state").eq("open")).and(field("staff_unread").gt(0))));
        }
        if (perms.contains("issueReview")) {
            out.put("pendingCardReviews", db.count(QueryWrapper.create().from("joker_ops_card_issue")
                    .where(field("review_state").eq("pending"))));
        }
        if (perms.contains("fulfill") || perms.contains("content")) {
            out.put("pendingRedemptions", db.count(QueryWrapper.create().from("t_exchange_history")
                    .where(field("status").eq(Constants.NOT_SEND))));
        }
        if (perms.contains("agents")) {
            out.put("pendingAgents", db.count(QueryWrapper.create().from("ims_tpuser")
                    .where(field("status").eq(0)).and(field("typeid").eq(0)).and(field("id").gt(1))));
        }
        if (perms.contains("ledger")) {
            out.put("pendingAgentSettlements", db.count(QueryWrapper.create().from("joker_agent_settlement")
                    .where(field("state").eq("pending"))));
        }
        return out;
    }

    /**
     * 俱乐部全景详情抽屉：聚合俱乐部基础配置、会长与合伙人层级、分成规则、最近保险箱清分回执及牛牛扣费账单。
     */
    @GetMapping("/clubs/{groupId}/overview")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String, Object> clubOverview(HttpServletRequest req, @PathVariable int groupId) {
        auth.permit(req, "clubs");
        if (groupId <= 0) throw new ResponseStatusException(BAD_REQUEST);
        var clubs = db.list(select("t_group_player",
                "group_id", "group_name", "show_group_id", "ower_id",
                "cost_pattern", "commission", "cost_user_type", "cost_limit",
                "strength_limit", "profit_club_count", "profit_count", "create_time")
                .where(field("group_id").eq(groupId)));
        if (clubs.isEmpty()) throw new ResponseStatusException(NOT_FOUND, "俱乐部不存在");
        var club = new LinkedHashMap<String, Object>(clubs.getFirst());
        long ownerId = club.get("ower_id") instanceof Number n ? n.longValue() : 0L;
        if (ownerId > 0) {
            var owners = db.rows(select("t_user", "nick_name").where(field("userid").eq(ownerId)));
            club.put("owner_name", owners.isEmpty() ? "" : Objects.toString(owners.getFirst().getString("nick_name"), ""));
        }
        var notices = db.rows(select("t_group_notice", "notice")
                .where(field("group_id").eq(groupId)).orderBy(field("id").desc()).limit(1));
        club.put("notice", notices.isEmpty() ? "" : Objects.toString(notices.getFirst().getString("notice"), ""));
        long totalMembers = db.count(QueryWrapper.create().from("t_player_group").where(field("group_id").eq(groupId)));
        // 俱乐部成员角色约定：0=会长，1=管理员，2=合伙人，3=普通成员，4=原会长，5=原管理员
        long managerCount = db.count(QueryWrapper.create().from("t_player_group")
                .where(field("group_id").eq(groupId)).and(field("player_type").eq(1)));
        long partnerCount = db.count(QueryWrapper.create().from("t_player_group")
                .where(field("group_id").eq(groupId)).and(field("player_type").eq(2)));

        var coreMembers = db.list(QueryWrapper.create()
                .select(
                        field("t_player_group.player_id").as("player_id"),
                        field("t_user.nick_name").as("nick_name"),
                        field("t_player_group.up_player_id").as("up_player_id"),
                        field("t_player_group.player_type").as("player_type"),
                        field("t_player_group.point_count").as("point_count"),
                        field("t_player_group.repository_point").as("repository_point"),
                        field("t_player_group.bonus").as("bonus"),
                        field("t_player_group.create_time").as("create_time"))
                .from("t_player_group")
                .leftJoin("t_user").on(field("t_user.userid").eq(field("t_player_group.player_id")))
                .where(field("t_player_group.group_id").eq(groupId))
                .orderBy(coalesce(field("t_player_group.player_type"), number(3)).asc(),
                        field("t_player_group.point_count").desc(),
                        field("t_player_group.id").asc())
                .limit(30));
        for (var member : coreMembers) {
            if (member.get("player_type") == null) member.put("player_type", 3);
        }

        var distributions = db.list(QueryWrapper.create()
                .select(
                        field("joker_club_distribution.config_id").as("config_id"),
                        field("joker_club_distribution.uid").as("uid"),
                        field("t_user.nick_name").as("nick_name"),
                        field("joker_club_distribution.fixed_share").as("fixed_share"),
                        field("joker_club_distribution.extra_share").as("extra_share"))
                .from("joker_club_distribution")
                .leftJoin("t_user").on(field("t_user.userid").eq(field("joker_club_distribution.uid")))
                .where(field("joker_club_distribution.club_id").eq(groupId))
                .orderBy(field("joker_club_distribution.config_id").asc(), field("joker_club_distribution.uid").asc())
                .limit(50));

        var vaultReceipts = db.list(select("joker_club_vault_receipt",
                "operator_uid", "target_uid", "amount", "request_id", "created_at")
                .where(field("club_id").eq(groupId))
                .orderBy(field("created_at").desc()).limit(20));

        var bills = db.list(select("joker_douniu_club_bill",
                "activity_id", "round_index", "fee_total", "created_at")
                .where(field("club_id").eq(groupId))
                .orderBy(field("created_at").desc()).limit(20));

        var templates = db.list(select("t_group_gameconfig",
                "id", "level", "name", "game_type", "status", "crate_time")
                .where(field("group_id").eq(groupId))
                .orderBy(field("status").desc(), field("id").desc()).limit(30));

        var vaultHistory = db.list(select("t_clu_repository_handle_history",
                "id", "player_id", "type", "point", "create_time")
                .where(field("group_id").eq(groupId))
                .orderBy(field("id").desc()).limit(20));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("club", club);
        out.put("stats", Map.of(
                "totalMembers", totalMembers,
                "managers", managerCount,
                "partners", partnerCount));
        out.put("coreMembers", coreMembers);
        out.put("templates", templates);
        out.put("distributions", distributions);
        out.put("vaultReceipts", vaultReceipts);
        out.put("vaultHistory", vaultHistory);
        out.put("bills", bills);
        return out;
    }

    private static String clubRoleLabel(int role) {
        return switch (role) {
            case 0 -> "会长";
            case 1 -> "管理员";
            case 2 -> "合伙人";
            case 4 -> "原会长";
            case 5 -> "原管理员";
            default -> "普通成员";
        };
    }

    /** 导出指定俱乐部全量成员与合伙人名册 CSV（最多 10000 名）。 */
    @GetMapping("/clubs/{groupId}/members.csv")
    public void exportClubMembersCsv(HttpServletRequest req, HttpServletResponse res, @PathVariable int groupId) throws java.io.IOException {
        String who = auth.permit(req, "clubs");
        if (groupId <= 0) throw new ResponseStatusException(BAD_REQUEST);
        if (db.rows(select("t_group_player", "group_id").where(field("group_id").eq(groupId))).isEmpty()) {
            throw new ResponseStatusException(NOT_FOUND, "俱乐部不存在");
        }
        var rows = db.rows(QueryWrapper.create()
                .select(
                        field("t_player_group.player_id").as("player_id"),
                        field("t_user.nick_name").as("nick_name"),
                        field("t_player_group.player_type").as("player_type"),
                        field("t_player_group.up_player_id").as("up_player_id"),
                        field("t_player_group.point_count").as("point_count"),
                        field("t_player_group.repository_point").as("repository_point"),
                        field("t_player_group.bonus").as("bonus"),
                        field("t_player_group.create_time").as("create_time"))
                .from("t_player_group")
                .leftJoin("t_user").on(field("t_user.userid").eq(field("t_player_group.player_id")))
                .where(field("t_player_group.group_id").eq(groupId))
                .orderBy(coalesce(field("t_player_group.player_type"), number(3)).asc(),
                        field("t_player_group.point_count").desc(),
                        field("t_player_group.id").asc())
                .limit(10000));
        auth.auditNewTx(who, "导出俱乐部成员名册", String.valueOf(groupId), "共 " + rows.size() + " 条");
        var out = CsvExport.begin(res, "club-" + groupId + "-members.csv");
        CsvExport.writeRow(out, "俱乐部ID", "成员UID", "成员昵称", "俱乐部职务", "上级UID", "当前积分", "保险箱积分", "分成比例(%)", "加入时间");
        for (var r : rows) {
            int role = r.get("player_type") == null ? 3 : r.getInt("player_type", 3);
            CsvExport.writeRow(out,
                    groupId,
                    r.get("player_id"),
                    Objects.toString(r.getString("nick_name"), ""),
                    clubRoleLabel(role),
                    r.get("up_player_id"),
                    r.get("point_count"),
                    r.get("repository_point"),
                    r.get("bonus"),
                    r.get("create_time"));
        }
    }

    /** 导出指定俱乐部的牛牛扣费账单（kind=bills）或保险箱存取清分流水（kind=vault）CSV。 */
    @GetMapping("/clubs/{groupId}/ledger.csv")
    public void exportClubLedgerCsv(HttpServletRequest req, HttpServletResponse res,
                                    @PathVariable int groupId,
                                    @RequestParam(defaultValue = "bills") String kind) throws java.io.IOException {
        String who = auth.permit(req, "clubs");
        if (groupId <= 0 || !Set.of("bills", "vault").contains(kind)) throw new ResponseStatusException(BAD_REQUEST);
        if (db.rows(select("t_group_player", "group_id").where(field("group_id").eq(groupId))).isEmpty()) {
            throw new ResponseStatusException(NOT_FOUND, "俱乐部不存在");
        }
        if ("bills".equals(kind)) {
            var rows = db.rows(select("joker_douniu_club_bill", "activity_id", "round_index", "fee_total", "created_at")
                    .where(field("club_id").eq(groupId))
                    .orderBy(field("created_at").desc()).limit(5000));
            auth.auditNewTx(who, "导出俱乐部扣费账单", String.valueOf(groupId), "共 " + rows.size() + " 条");
            var out = CsvExport.begin(res, "club-" + groupId + "-" + kind + ".csv");
            CsvExport.writeRow(out, "俱乐部ID", "活动编号", "局序", "扣费总额", "结算时间");
            for (var r : rows) {
                CsvExport.writeRow(out, groupId, r.get("activity_id"), r.get("round_index"), r.get("fee_total"), r.get("created_at"));
            }
        } else {
            var receipts = db.rows(select("joker_club_vault_receipt", "operator_uid", "target_uid", "amount", "request_id", "created_at")
                    .where(field("club_id").eq(groupId))
                    .orderBy(field("created_at").desc()).limit(2500));
            var history = db.rows(select("t_clu_repository_handle_history", "id", "player_id", "type", "point", "create_time")
                    .where(field("group_id").eq(groupId))
                    .orderBy(field("id").desc()).limit(2500));
            auth.auditNewTx(who, "导出俱乐部保险箱流水", String.valueOf(groupId), "清分 " + receipts.size() + " 条，存取 " + history.size() + " 条");
            var out = CsvExport.begin(res, "club-" + groupId + "-" + kind + ".csv");
            CsvExport.writeRow(out, "记录来源", "流水/请求号", "经办人UID", "目标成员UID", "操作类型", "积分数量", "时间");
            for (var r : receipts) {
                CsvExport.writeRow(out, "会长清分回执", r.getString("request_id"), r.get("operator_uid"), r.get("target_uid"), "会长清分", r.get("amount"), r.get("created_at"));
            }
            for (var h : history) {
                String action = switch (h.getInt("type", 0)) {
                    case 1 -> "存入保险箱";
                    case 3 -> "会长清分";
                    default -> "提取收益/取出";
                };
                CsvExport.writeRow(out, "成员存取记录", h.get("id"), h.get("player_id"), h.get("player_id"), action, h.get("point"), h.get("create_time"));
            }
        }
    }

    /** 导出客户端上报的游戏异常日志 CSV（单次最多导出最近 5000 条记录）。 */
    @GetMapping("/game-messages.csv")
    @Transactional(readOnly = true)
    public void exportGameMessages(HttpServletRequest req, HttpServletResponse res,
                                   @RequestParam(defaultValue = "") String key,
                                   @RequestParam(required = false) Integer msgType,
                                   @RequestParam(required = false) Integer level) throws IOException {
        String who = auth.permit(req, "system");
        if (key.length() > 100
                || (msgType != null && (msgType < 0 || msgType > 100))
                || (level != null && (level < 0 || level > 100_000))) {
            throw new ResponseStatusException(BAD_REQUEST);
        }
        var report = REPORTS.get("gameMessages");
        var out = CsvExport.begin(res, "client-game-messages.csv");
        CsvExport.writeRow(out, "记录编号", "玩家UID", "游戏Level", "异常类型", "上报内容", "上报时间");
        Long beforeId = null;
        int exported = 0;
        String trimmed = key.strip();
        while (exported < 5_000) {
            var q = select(report.from(), report.columns().split(","));
            if (msgType != null) q.and(field("type").eq(msgType));
            if (level != null) q.and(field("level").eq(level));
            if (!trimmed.isEmpty()) applySearch(q, report, trimmed);
            if (beforeId != null) q.and(field("id").lt(beforeId));
            var rows = db.rows(q.orderBy(field("id").desc()).limit(500));
            if (rows.isEmpty()) break;
            for (var r : rows) {
                beforeId = r.getLong("id");
                int t = r.getInt("type", 0);
                String typeLabel = t == 1 ? "协议/逻辑异常(1)" : (t == 2 ? "脚本崩溃(2)" : String.valueOf(t));
                CsvExport.writeRow(out,
                        beforeId,
                        r.get("uid"),
                        r.get("level"),
                        typeLabel,
                        Objects.toString(r.getString("msg"), ""),
                        r.get("date"));
                exported++;
                if (exported >= 5_000) break;
            }
            if (rows.size() < 500) break;
        }
        auth.auditNewTx(who, "导出客户端异常日志", trimmed.isEmpty() ? "all" : trimmed,
                "条数=" + exported + (msgType != null ? (" · type=" + msgType) : "") + (level != null ? (" · level=" + level) : ""));
    }

    /** 导出当前可见订单列表 CSV（单次最多导出最近 10000 条匹配记录）。 */
    @GetMapping("/orders.csv")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public void exportOrders(HttpServletRequest req, HttpServletResponse res,
                             @RequestParam(defaultValue = "") String key,
                             @RequestParam(defaultValue = "all") String status,
                             @RequestParam(required = false) java.time.LocalDate day) throws IOException {
        String who = auth.permit(req, "orders");
        if (key.length() > 100 || !Set.of("all", "paid", "pending").contains(status)) throw new ResponseStatusException(BAD_REQUEST);
        var report = REPORTS.get("orders");
        var out = CsvExport.begin(res, "orders-export.csv");
        CsvExport.writeRow(out, "订单编号", "商户单号", "玩家UID", "商品编号", "数量", "原始金额", "展示金额", "支付状态", "核查备注", "创建时间");
        Integer beforeId = null;
        int exported = 0;
        while (exported < 10_000) {
            var q = joinVisibleOrders(select(report.from(), report.columns().split(",")));
            applyOrderFilter(q, status, day);
            if (!key.isBlank()) applySearch(q, report, key);
            if (beforeId != null) q.and(field("ims_tporders.orderid").lt(beforeId));
            var rows = db.rows(q.orderBy(field("ims_tporders.orderid").desc()).limit(500));
            if (rows.isEmpty()) break;
            for (var r : rows) {
                beforeId = r.getInt("orderid");
                int orderStatus = r.getInt("ordersstatus", 0);
                String statusLabel = orderStatus == 1 ? "已付款" : (orderStatus == 0 ? "待付款" : String.valueOf(orderStatus));
                long createdSec = r.getLong("create_at", 0L);
                String createdAt = createdSec > 0
                        ? SupportText.DATE.format(LocalDateTime.ofInstant(Instant.ofEpochSecond(createdSec), AgentDailyReports.BUSINESS_ZONE))
                        : "";
                CsvExport.writeRow(out,
                        beforeId,
                        r.getString("order_no"),
                        r.get("player_id"),
                        r.get("goodsid"),
                        r.get("count"),
                        r.get("price"),
                        r.get("display_price"),
                        statusLabel,
                        r.getString("note"),
                        createdAt);
                exported++;
                if (exported >= 10_000) break;
            }
            if (rows.size() < 500) break;
        }
        auth.auditNewTx(who, "导出订单台账", status, "day=" + (day == null ? "全部" : day) + " · 条数=" + exported);
    }

    /** 俱乐部活跃度与营收健康榜（近 7/30 日完局、开桌、扣费营收、成员结构与异常诊断）。 */
    @GetMapping("/clubs/leaderboard")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String, Object> clubLeaderboard(HttpServletRequest req,
                                               @RequestParam(defaultValue = "7") int days,
                                               @RequestParam(defaultValue = "revenue") String sort,
                                               @RequestParam(defaultValue = "all") String health,
                                               @RequestParam(defaultValue = "") String key,
                                               @RequestParam(defaultValue = "50") int limit) {
        auth.permit(req, "clubs");
        if (limit < 1 || limit > 200) throw new ResponseStatusException(BAD_REQUEST, "返回条数须在 1 至 200 之间");
        return clubLeaderboard.queryLeaderboard(days, sort, health, key, limit);
    }

    /** 导出俱乐部活跃度与营收健康榜 CSV（最多 500 条并写入独立审计）。 */
    @GetMapping("/clubs/leaderboard.csv")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public void exportClubLeaderboard(HttpServletRequest req, HttpServletResponse res,
                                      @RequestParam(defaultValue = "7") int days,
                                      @RequestParam(defaultValue = "revenue") String sort,
                                      @RequestParam(defaultValue = "all") String health,
                                      @RequestParam(defaultValue = "") String key) throws IOException {
        String who = auth.permit(req, "clubs");
        Map<String, Object> data = clubLeaderboard.queryLeaderboard(days, sort, health, key, 500);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) data.getOrDefault("rows", List.of());
        var out = CsvExport.begin(res, "club-health-leaderboard-" + days + "d.csv");
        clubLeaderboard.writeCsv(out, rows);
        auth.auditNewTx(who, "导出俱乐部健康榜", days + "d",
                "sort=" + sort + " · health=" + health + " · 条数=" + rows.size());
    }

    /** 运营全景多日趋势图数据（7/14/30 日，按当前运营账号岗位权限动态裁剪返回指标）。 */
    @GetMapping("/trends")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String, Object> trends(HttpServletRequest req,
                                      @RequestParam(defaultValue = "7") int days) {
        var session = auth.session(req);
        return opsTrends.queryTrends(days, session.permissions());
    }

    /** 导出运营全景多日趋势 CSV（按权限仅导出允许查看的列，并写入独立审计）。 */
    @GetMapping("/trends.csv")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public void exportTrends(HttpServletRequest req, HttpServletResponse res,
                             @RequestParam(defaultValue = "7") int days) throws IOException {
        var session = auth.session(req);
        Map<String, Object> data = opsTrends.queryTrends(days, session.permissions());
        var out = CsvExport.begin(res, "ops-trends-" + days + "d.csv");
        opsTrends.writeCsv(out, data);
        auth.auditNewTx(session.username(), "导出运营趋势数据", days + "d",
                "区间 " + data.get("from") + " 至 " + data.get("to"));
    }

    /** 运营端代理三级伞下拓扑树与业绩下钻（L1<=100 / L2<=200 有界，含上级面包屑）。 */
    @GetMapping("/agents/{agentId}/tree")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String, Object> agentHierarchyTree(HttpServletRequest req,
                                                  @PathVariable long agentId,
                                                  @RequestParam(defaultValue = "30") int days) {
        auth.permitAny(req, "agents", "ledger");
        return agentTree.buildTree(agentId, days, true);
    }

    /** 导出运营端代理三级伞下拓扑树 CSV。 */
    @GetMapping("/agents/{agentId}/tree.csv")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public void exportAgentHierarchyTree(HttpServletRequest req, HttpServletResponse res,
                                         @PathVariable long agentId,
                                         @RequestParam(defaultValue = "30") int days) throws IOException {
        String who = auth.permitAny(req, "agents", "ledger");
        Map<String, Object> tree = agentTree.buildTree(agentId, days, false);
        var out = CsvExport.begin(res, "agent-tree-" + agentId + "-" + days + "d.csv");
        agentTree.writeTreeCsv(out, tree);
        auth.auditNewTx(who, "导出代理团队架构", String.valueOf(agentId),
                days + "d · L1=" + tree.get("level1Count") + " · L2=" + tree.get("level2Count"));
    }

    /** 导出符合当前状态、归属代理、客户端IP与检索词条件的会员列表 CSV（最多导出最近 10000 条，手机号自动脱敏）。 */
    @GetMapping("/members.csv")
    public void exportMembers(HttpServletRequest req, HttpServletResponse res,
                              @RequestParam(defaultValue = "") String key,
                              @RequestParam(defaultValue = "all") String status,
                              @RequestParam(required = false) Long agentId,
                              @RequestParam(defaultValue = "") String ip) throws IOException {
        String who = auth.permit(req, "players");
        String trimmedIp = ip == null ? "" : ip.strip();
        if (key.length() > 100 || (agentId != null && agentId < 0)
                || !Set.of("all", "normal", "banned", "agent").contains(status)
                || (!trimmedIp.isEmpty() && !RiskRadarController.isValidIpFilter(trimmedIp))) {
            throw new ResponseStatusException(BAD_REQUEST, "会员导出筛选参数无效");
        }
        var report = REPORTS.get("members");
        res.setHeader("X-Export-Limit", "10000");
        var out = CsvExport.begin(res, "members-export.csv");
        CsvExport.writeRow(out, "玩家UID", "玩家昵称", "登录用户名", "账号状态", "归属代理ID", "手机绑定", "微信绑定", "最近登录IP", "注册IP", "注册时间", "最近登录");
        int exported = 0;
        String trimmed = key.strip();
        if (!trimmedIp.isEmpty()) {
            Long numericKey = trimmed.matches("[0-9]{1,18}") ? Long.valueOf(trimmed) : null;
            String likeKey = trimmed.isEmpty() ? "" : SupportText.escapeLike(trimmed);
            while (exported < 10_000) {
                var rows = riskRadarMapper.findMembersByIp(
                        trimmedIp, status, agentId, trimmed, likeKey, numericKey, exported, 500);
                if (rows.isEmpty()) break;
                enrichMemberRows(rows);
                for (var r : rows) {
                    String stLabel = "0".equals(String.valueOf(r.get("state"))) ? "已封禁" : "正常";
                    CsvExport.writeRow(out,
                            r.get("userid"),
                            Objects.toString(r.get("nick_name"), ""),
                            Objects.toString(r.get("username"), ""),
                            stLabel,
                            Objects.toString(r.get("agent_id"), ""),
                            Objects.toString(r.get("phone_bound"), ""),
                            Objects.toString(r.get("wechat_bound"), ""),
                            Objects.toString(r.get("last_logon_ip"), ""),
                            Objects.toString(r.get("register_ip"), ""),
                            r.get("create_date"),
                            r.get("last_login"));
                    exported++;
                    if (exported >= 10_000) break;
                }
                if (rows.size() < 500) break;
            }
        } else {
            Long beforeId = null;
            while (exported < 10_000) {
                var q = select(report.from(), report.columns().split(","))
                        .leftJoin("t_username_credential").on(field("t_username_credential.user_id").eq(field("t_user.userid")));
                if (!applyMemberFilter(q, status, agentId)) break;
                if (!trimmed.isEmpty()) applySearch(q, report, trimmed);
                if (beforeId != null) q.and(field("t_user.userid").lt(beforeId));
                var rows = db.list(q.orderBy(field("t_user.userid").desc()).limit(500));
                if (rows.isEmpty()) break;
                enrichMemberRows(rows);
                for (var r : rows) {
                    beforeId = ((Number) r.get("userid")).longValue();
                    String stLabel = "0".equals(String.valueOf(r.get("state"))) ? "已封禁" : "正常";
                    CsvExport.writeRow(out,
                            beforeId,
                            Objects.toString(r.get("nick_name"), ""),
                            Objects.toString(r.get("username"), ""),
                            stLabel,
                            Objects.toString(r.get("agent_id"), ""),
                            Objects.toString(r.get("phone_bound"), ""),
                            Objects.toString(r.get("wechat_bound"), ""),
                            Objects.toString(r.get("last_logon_ip"), ""),
                            Objects.toString(r.get("register_ip"), ""),
                            r.get("create_date"),
                            r.get("last_login"));
                    exported++;
                    if (exported >= 10_000) break;
                }
                if (rows.size() < 500) break;
            }
        }
        auth.auditNewTx(who, "导出会员列表", status,
                "共 " + exported + " 条"
                        + (agentId != null ? (" · 代理#" + agentId) : "")
                        + (!trimmedIp.isEmpty() ? (" · IP=" + trimmedIp) : ""));
    }

    /** 导出符合当前状态与检索词条件的代理列表 CSV（最多导出最近 5000 条，自动融合历史分润账本）。 */
    @GetMapping("/agents.csv")
    public void exportAgents(HttpServletRequest req, HttpServletResponse res,
                             @RequestParam(defaultValue = "") String key,
                             @RequestParam(defaultValue = "all") String status) throws IOException {
        String who = auth.permit(req, "agents");
        if (key.length() > 100 || !Set.of("all", "active", "pending", "disabled").contains(status)) {
            throw new ResponseStatusException(BAD_REQUEST, "代理导出筛选参数无效");
        }
        var report = REPORTS.get("agents");
        res.setHeader("X-Export-Limit", "5000");
        var out = CsvExport.begin(res, "agents-export.csv");
        CsvExport.writeRow(out, "代理编号", "登录账号", "绑定玩家UID", "上级代理ID", "账号状态", "房卡库存", "购卡折扣(%)", "累计总分佣(元)", "已结算/冻结(元)", "可结算余额(元)", "登记时间");
        Long beforeId = null;
        int exported = 0;
        String trimmed = key.strip();
        while (exported < 5_000) {
            var q = select(report.from(), report.columns().split(","))
                    .where(field("typeid").eq(0)).and(field("id").gt(1));
            applyAgentFilter(q, status);
            if (!trimmed.isEmpty()) applySearch(q, report, trimmed);
            if (beforeId != null) q.and(field("id").lt(beforeId));
            var rows = db.list(q.orderBy(field("id").desc()).limit(500));
            if (rows.isEmpty()) break;
            enrichAgentCommissionTotals(rows);
            for (var r : rows) {
                beforeId = ((Number) r.get("id")).longValue();
                int st = r.get("status") instanceof Number n ? n.intValue() : 0;
                String stLabel = st == 1 ? "正常启用" : (st == 0 ? "待审批" : "已停用");
                long totalCents = r.get("total_commission_cents") instanceof Number n ? n.longValue() : 0L;
                long settledCents = r.get("settled_commission_cents") instanceof Number n ? n.longValue() : 0L;
                long availCents = r.get("available_commission_cents") instanceof Number n ? n.longValue() : 0L;
                CsvExport.writeRow(out,
                        beforeId,
                        Objects.toString(r.get("username"), ""),
                        r.get("userid"),
                        r.get("parentid"),
                        stLabel,
                        r.get("cardcount"),
                        r.get("discount"),
                        java.math.BigDecimal.valueOf(totalCents, 2).toPlainString(),
                        java.math.BigDecimal.valueOf(settledCents, 2).toPlainString(),
                        java.math.BigDecimal.valueOf(availCents, 2).toPlainString(),
                        r.get("addtime"));
                exported++;
                if (exported >= 5_000) break;
            }
            if (rows.size() < 500) break;
        }
        auth.auditNewTx(who, "导出代理列表", status, "共 " + exported + " 条");
    }

    /** 玩家注册队列滚存留存、付费转化与累计 LTV（严格按 orders/ledger 权限隔离财务字段，support 仅看留存）。 */
    @GetMapping("/cohorts")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String, Object> cohorts(HttpServletRequest req,
                                       @RequestParam(defaultValue = "14") int days,
                                       @RequestParam(defaultValue = "all") String channel,
                                       @RequestParam(required = false) Long agentId) {
        auth.permitAny(req, "players", "orders", "ledger");
        if (cohortAnalytics == null) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "留存队列分析服务未就绪");
        var perms = auth.session(req).permissions();
        boolean canRevenue = perms.contains("orders") || perms.contains("ledger");
        return cohortAnalytics.analyze(days, channel, agentId, canRevenue);
    }

    /** 导出玩家注册留存与付费转化队列 CSV（support 仅导出非财务留存列）。 */
    @GetMapping("/cohorts.csv")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public void exportCohorts(HttpServletRequest req, HttpServletResponse res,
                              @RequestParam(defaultValue = "14") int days,
                              @RequestParam(defaultValue = "all") String channel,
                              @RequestParam(required = false) Long agentId) throws IOException {
        String who = auth.permitAny(req, "players", "orders", "ledger");
        if (cohortAnalytics == null) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "留存队列分析服务未就绪");
        var perms = auth.session(req).permissions();
        boolean canRevenue = perms.contains("orders") || perms.contains("ledger");
        Map<String, Object> data = cohortAnalytics.analyze(days, channel, agentId, canRevenue);
        var out = CsvExport.begin(res, "player-cohorts-" + days + "d-" + channel + ".csv");
        cohortAnalytics.writeCsv(out, data, canRevenue);
        auth.auditNewTx(who, "导出玩家留存与转化队列", days + "d/" + channel,
                "agentId=" + (agentId == null ? "all" : agentId) + " · revenue=" + canRevenue);
    }

    /** 牌局异常盈亏、庄闲对倒与 P2P 金币洗分风控中心（严格限定 ledger/system 权限，support-only 严格拒绝）。 */
    @GetMapping("/game-risk")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String, Object> gameRisk(HttpServletRequest req,
                                        @RequestParam(defaultValue = "24") int windowHours) {
        auth.permitAny(req, "ledger", "system");
        if (gameRisk == null) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "牌局盈亏风控服务未就绪");
        return gameRisk.analyze(windowHours);
    }

    /** 导出牌局异常盈亏与金币洗分风控 CSV。 */
    @GetMapping("/game-risk.csv")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public void exportGameRisk(HttpServletRequest req, HttpServletResponse res,
                               @RequestParam(defaultValue = "24") int windowHours,
                               @RequestParam(defaultValue = "hundredPnl") String section) throws IOException {
        String who = auth.permitAny(req, "ledger", "system");
        if (gameRisk == null) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "牌局盈亏风控服务未就绪");
        GameRiskService.validateCsvSection(section);
        Map<String, Object> data = gameRisk.analyze(windowHours);
        var out = CsvExport.begin(res, "game-risk-" + section + "-" + windowHours + "h.csv");
        gameRisk.writeCsv(out, section, data);
        auth.auditNewTx(who, "导出牌局盈亏与洗分风控", section + "/" + windowHours + "h", "windowHours=" + windowHours);
    }

    /** 玩法场次热度趋势、局均耗卡与异常解散诊断（仅需 rooms 权限，100% 零财务数据且不触碰百人底牌）。 */
    @GetMapping("/rooms/diagnostics")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String, Object> playstyleDiagnostics(HttpServletRequest req,
                                                    @RequestParam(defaultValue = "7") int days,
                                                    @RequestParam(defaultValue = "all") String category,
                                                    @RequestParam(defaultValue = "false") boolean refresh) {
        auth.permit(req, "rooms");
        if (playstyleDiagnostics == null) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "玩法诊断服务未就绪");
        return playstyleDiagnostics.diagnose(days, category, refresh);
    }

    /** 导出玩法场次热度与异常解散诊断 CSV。 */
    @GetMapping("/rooms/diagnostics.csv")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public void exportPlaystyleDiagnostics(HttpServletRequest req, HttpServletResponse res,
                                           @RequestParam(defaultValue = "7") int days,
                                           @RequestParam(defaultValue = "all") String category,
                                           @RequestParam(defaultValue = "playstyles") String section) throws IOException {
        String who = auth.permit(req, "rooms");
        if (playstyleDiagnostics == null) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "玩法诊断服务未就绪");
        PlaystyleDiagnosticsService.validateCsvSection(section);
        Map<String, Object> data = playstyleDiagnostics.diagnose(days, category, false);
        var out = CsvExport.begin(res, "playstyle-diagnostics-" + section + "-" + days + "d.csv");
        playstyleDiagnostics.writeCsv(out, section, data);
        auth.auditNewTx(who, "导出玩法热度与解散诊断", section + "/" + days + "d",
                "category=" + category);
    }

    /** 运营全局命令面板跨实体秒查（按岗位权限严格分桶隔离，全量主键/索引有界查询）。 */
    @GetMapping("/quick-search")
    @Transactional(readOnly = true)
    public Map<String, Object> quickSearch(HttpServletRequest req, @RequestParam(defaultValue = "") String q) {
        var session = auth.session(req);
        if (quickSearch == null) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "全局检索服务未就绪");
        return quickSearch.search(q, session.permissions());
    }

    /** 客户端崩溃与异常签名聚类诊断（仅限 system 权限，严禁向 support 暴露；按 tickets/players 权限动态补齐联动信息）。 */
    @GetMapping("/telemetry/diagnostics")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String, Object> telemetryDiagnostics(HttpServletRequest req,
                                                    @RequestParam(defaultValue = "24") int windowHours,
                                                    @RequestParam(required = false) Integer msgType,
                                                    @RequestParam(required = false) Integer level,
                                                    @RequestParam(defaultValue = "false") boolean refresh) {
        auth.permit(req, "system");
        if (crashDiagnostics == null) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "异常聚类诊断服务未就绪");
        var perms = auth.session(req).permissions();
        return crashDiagnostics.diagnose(windowHours, msgType, level, refresh,
                perms.contains("tickets"), perms.contains("players"), 20);
    }

    /** 导出客户端崩溃与异常签名聚类诊断 CSV（最多导出 Top 100 签名）。 */
    @GetMapping("/telemetry/diagnostics.csv")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public void exportTelemetryDiagnostics(HttpServletRequest req, HttpServletResponse res,
                                           @RequestParam(defaultValue = "24") int windowHours,
                                           @RequestParam(required = false) Integer msgType,
                                           @RequestParam(required = false) Integer level) throws IOException {
        String who = auth.permit(req, "system");
        if (crashDiagnostics == null) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "异常聚类诊断服务未就绪");
        var perms = auth.session(req).permissions();
        Map<String, Object> data = crashDiagnostics.diagnose(windowHours, msgType, level, false,
                perms.contains("tickets"), perms.contains("players"), 100);
        var out = CsvExport.begin(res, "client-crash-clusters-" + windowHours + "h.csv");
        crashDiagnostics.writeCsv(out, data);
        auth.auditNewTx(who, "导出客户端异常聚类诊断", windowHours + "h",
                "msgType=" + msgType + " · level=" + level);
    }

    /** 推广裂变与文章渠道归因漏斗（support 仅看激活/参玩/防刷，严格禁止触碰或返回任何订单财务字段）。 */
    @GetMapping("/promotion/funnel")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String, Object> promotionFunnel(HttpServletRequest req,
                                               @RequestParam(defaultValue = "30") int days,
                                               @RequestParam(defaultValue = "invites") String sort,
                                               @RequestParam(defaultValue = "") String key,
                                               @RequestParam(defaultValue = "false") boolean refresh) {
        auth.permitAny(req, "promotion", "orders", "ledger");
        if (promotionFunnel == null) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "推广归因分析服务未就绪");
        var perms = auth.session(req).permissions();
        boolean canRevenue = perms.contains("orders") || perms.contains("ledger");
        return promotionFunnel.analyze(days, sort, key, refresh, canRevenue);
    }

    /** 导出推广归因与文章渠道漏斗 CSV（support 仅导出非财务列）。 */
    @GetMapping("/promotion/funnel.csv")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public void exportPromotionFunnel(HttpServletRequest req, HttpServletResponse res,
                                      @RequestParam(defaultValue = "30") int days,
                                      @RequestParam(defaultValue = "promoters") String section,
                                      @RequestParam(defaultValue = "invites") String sort,
                                      @RequestParam(defaultValue = "") String key) throws IOException {
        String who = auth.permitAny(req, "promotion", "orders", "ledger");
        if (promotionFunnel == null) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "推广归因分析服务未就绪");
        PromotionFunnelService.validateCsvSection(section);
        var perms = auth.session(req).permissions();
        boolean canRevenue = perms.contains("orders") || perms.contains("ledger");
        Map<String, Object> data = promotionFunnel.analyze(days, sort, key, false, canRevenue);
        var out = CsvExport.begin(res, "promotion-funnel-" + section + "-" + days + "d.csv");
        promotionFunnel.writeCsv(out, section, data, canRevenue);
        auth.auditNewTx(who, "导出推广归因与渠道漏斗", section + "/" + days + "d",
                "revenue=" + canRevenue + (key.isBlank() ? "" : (" · key=" + key.strip())));
    }

    /** 单个推广员名下受邀玩家分页明细（命中 idx_yaoqing_promoter，support 严格不含充值字段）。 */
    @GetMapping("/promotion/promoters/{promoterId}/invitees")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String, Object> promoterInvitees(HttpServletRequest req,
                                                @PathVariable long promoterId,
                                                @RequestParam(defaultValue = "0") int page) {
        auth.permitAny(req, "promotion", "orders", "ledger");
        if (promotionFunnel == null) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "推广归因分析服务未就绪");
        var perms = auth.session(req).permissions();
        boolean canRevenue = perms.contains("orders") || perms.contains("ledger");
        return promotionFunnel.promoterInvitees(promoterId, page, canRevenue);
    }

    /** 玩家单点跨账号关联图谱与同伙穿透分析（严格五层按权限裁剪，support 绝不查询或返回资金往来边）。 */
    @GetMapping("/players/{uid}/relations")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String, Object> playerRelations(HttpServletRequest req, @PathVariable long uid) {
        auth.permitAny(req, "players", "ledger");
        if (playerRelations == null) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "玩家关联图谱服务未就绪");
        var perms = auth.session(req).permissions();
        return playerRelations.explore(uid, perms);
    }

    /** 导出玩家关联图谱证据 CSV（财务列严格仅限 ledger 权限导出）。 */
    @GetMapping("/players/{uid}/relations.csv")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public void exportPlayerRelations(HttpServletRequest req, HttpServletResponse res, @PathVariable long uid) throws IOException {
        String who = auth.permitAny(req, "players", "ledger");
        if (playerRelations == null) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "玩家关联图谱服务未就绪");
        var perms = auth.session(req).permissions();
        boolean canLedger = perms.contains("ledger");
        Map<String, Object> data = playerRelations.explore(uid, perms);
        var out = CsvExport.begin(res, "player-relations-" + uid + ".csv");
        playerRelations.writeCsv(out, data, canLedger);
        auth.auditNewTx(who, "导出玩家关联图谱", String.valueOf(uid), "ledger=" + canLedger);
    }

    /** 商城 SKU 转化、积分兑换利用率与奖池活动洞察（support 严格 403；无 orders/ledger 权限时不查不吐任何财务字段）。 */
    @GetMapping("/mall/intelligence")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String, Object> mallIntelligence(HttpServletRequest req,
                                                @RequestParam(defaultValue = "30") int days,
                                                @RequestParam(defaultValue = "all") String category,
                                                @RequestParam(defaultValue = "false") boolean refresh) {
        auth.permitAny(req, "content", "orders", "ledger", "fulfill");
        if (mallAnalytics == null) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "商城与活动洞察服务未就绪");
        var perms = auth.session(req).permissions();
        boolean canViewRevenue = perms.contains("orders") || perms.contains("ledger");
        return mallAnalytics.analyze(days, category, refresh, canViewRevenue);
    }

    /** 导出商城 SKU 转化与奖池洞察 CSV（导出 recharge 维度额外强制要求 orders 或 ledger 权限）。 */
    @GetMapping("/mall/intelligence.csv")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public void exportMallIntelligence(HttpServletRequest req, HttpServletResponse res,
                                       @RequestParam(defaultValue = "30") int days,
                                       @RequestParam(defaultValue = "all") String category,
                                       @RequestParam(defaultValue = "points") String section) throws IOException {
        String who = auth.permitAny(req, "content", "orders", "ledger", "fulfill");
        if (mallAnalytics == null) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "商城与活动洞察服务未就绪");
        MallAnalyticsService.validateCsvSection(section);
        if ("recharge".equals(section.strip())) {
            auth.permitAny(req, "orders", "ledger");
        }
        var perms = auth.session(req).permissions();
        boolean canViewRevenue = perms.contains("orders") || perms.contains("ledger");
        Map<String, Object> data = mallAnalytics.analyze(days, category, false, canViewRevenue);
        var out = CsvExport.begin(res, "mall-intelligence-" + section.strip() + "-" + days + "d.csv");
        mallAnalytics.writeCsv(out, section, data);
        auth.auditNewTx(who, "导出商城与活动洞察", section.strip() + "/" + days + "d",
                "category=" + category + " · revenue=" + canViewRevenue);
    }

    /** 俱乐部合伙人拓扑树、固定分成越界稽核与四方清分对账（严格限定 clubs 模块，零财务订单表）。 */
    @GetMapping("/clubs/{groupId}/partner-audit")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String, Object> clubPartnerAudit(HttpServletRequest req,
                                                @PathVariable int groupId,
                                                @RequestParam(defaultValue = "30") int days) {
        auth.permit(req, "clubs");
        if (clubGovernance == null) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "俱乐部治理对账服务未就绪");
        return clubGovernance.audit(groupId, days);
    }

    /** 导出俱乐部合伙人树或四方清分对账 CSV（零财务订单表）。 */
    @GetMapping("/clubs/{groupId}/partner-audit.csv")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public void exportClubPartnerAudit(HttpServletRequest req, HttpServletResponse res,
                                       @PathVariable int groupId,
                                       @RequestParam(defaultValue = "30") int days,
                                       @RequestParam(defaultValue = "tree") String section) throws IOException {
        String who = auth.permit(req, "clubs");
        if (clubGovernance == null) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "俱乐部治理对账服务未就绪");
        ClubGovernanceService.validateCsvSection(section);
        Map<String, Object> data = clubGovernance.audit(groupId, days);
        var out = CsvExport.begin(res, "club-" + groupId + "-" + section.strip() + "-" + days + "d.csv");
        clubGovernance.writeCsv(out, section, data);
        auth.auditNewTx(who, "导出俱乐部合伙人树与对账", String.valueOf(groupId),
                section.strip() + "/" + days + "d");
    }

    /** 联盟生态汇总、跨俱乐部玩家重叠与僵尸俱乐部治理（严格限定 clubs 模块，零财务订单表）。 */
    @GetMapping("/clubs/union-governance")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String, Object> unionGovernance(HttpServletRequest req,
                                               @RequestParam(defaultValue = "30") int days,
                                               @RequestParam(defaultValue = "2") int minShared,
                                               @RequestParam(defaultValue = "false") boolean refresh) {
        auth.permit(req, "clubs");
        if (unionGovernance == null) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "联盟生态与跨群治理服务未就绪");
        return unionGovernance.analyze(days, minShared, refresh);
    }

    /** 导出联盟生态、跨群玩家重合或僵尸俱乐部治理清单 CSV（零财务订单表）。 */
    @GetMapping("/clubs/union-governance.csv")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public void exportUnionGovernance(HttpServletRequest req, HttpServletResponse res,
                                      @RequestParam(defaultValue = "30") int days,
                                      @RequestParam(defaultValue = "2") int minShared,
                                      @RequestParam(defaultValue = "unions") String section) throws IOException {
        String who = auth.permit(req, "clubs");
        if (unionGovernance == null) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "联盟生态与跨群治理服务未就绪");
        UnionCrossClubService.validateCsvSection(section);
        Map<String, Object> data = unionGovernance.analyze(days, minShared, false);
        var out = CsvExport.begin(res, "union-governance-" + section.strip() + "-" + days + "d.csv");
        unionGovernance.writeCsv(out, section, data);
        auth.auditNewTx(who, "导出联盟生态与跨俱乐部治理", section.strip() + "/" + days + "d",
                "minShared=" + minShared);
    }

    /** 玩家账号安全卫生、认证通道故障与多端登录异常雷达（零财务表、零敏感哈希/明文手机，100% support 安全）。 */
    @GetMapping("/players/security-radar")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String, Object> playerSecurityRadar(HttpServletRequest req,
                                                   @RequestParam(defaultValue = "14") int days,
                                                   @RequestParam(defaultValue = "false") boolean refresh) {
        auth.permitAny(req, "players", "system", "audit");
        if (playerSecurityRadar == null) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "玩家账号安全雷达服务未就绪");
        return playerSecurityRadar.analyze(days, refresh);
    }

    /** 导出玩家账号安全态势报表 CSV（零财务表、零敏感凭据）。 */
    @GetMapping("/players/security-radar.csv")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public void exportPlayerSecurityRadar(HttpServletRequest req, HttpServletResponse res,
                                          @RequestParam(defaultValue = "14") int days,
                                          @RequestParam(defaultValue = "loginAnomalies") String section) throws IOException {
        String who = auth.permitAny(req, "players", "system", "audit");
        if (playerSecurityRadar == null) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "玩家账号安全雷达服务未就绪");
        PlayerSecurityRadarService.validateCsvSection(section);
        Map<String, Object> data = playerSecurityRadar.analyze(days, false);
        var out = CsvExport.begin(res, "player-security-" + section.strip() + "-" + days + "d.csv");
        playerSecurityRadar.writeCsv(out, section, data);
        auth.auditNewTx(who, "导出玩家账号安全态势报表", section.strip() + "/" + days + "d", "days=" + days);
    }
}
