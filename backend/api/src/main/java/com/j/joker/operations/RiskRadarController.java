package com.j.joker.operations;

import static com.j.joker.datasource.FlexStore.field;
import static com.j.joker.datasource.FlexStore.select;
import static com.j.joker.operations.AgentDailyReports.BUSINESS_ZONE;
import static org.springframework.http.HttpStatus.BAD_REQUEST;

import com.j.joker.datasource.FlexStore;
import com.j.joker.mapper.RiskRadarMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/**
 * 运营风控异常雷达（纯零新表实时聚合）：
 * 覆盖筹码高频/大额兑回与买兑套利、房主返利集中对倒、同 IP 多账号聚集、
 * 高频未支付刷单洪峰、异常人工派卡（含拆单规避双人复核）及后台高危审计脉冲。
 */
@RestController
@RequestMapping("/ops/workbench")
public class RiskRadarController {
    private static final Set<Integer> ALLOWED_WINDOWS = Set.of(24, 72, 168);
    private static final java.util.regex.Pattern IP_FILTER_PATTERN = java.util.regex.Pattern.compile("^[0-9a-fA-F:.]{3,45}$");
    private static final DateTimeFormatter TS_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    static boolean isValidIpFilter(String raw) {
        if (raw == null) return false;
        String trimmed = raw.strip();
        return IP_FILTER_PATTERN.matcher(trimmed).matches();
    }

    private final OperationsController access;
    private final RiskRadarMapper mapper;
    private final FlexStore db;

    RiskRadarController(OperationsController access, RiskRadarMapper mapper, FlexStore db) {
        this.access = access;
        this.mapper = mapper;
        this.db = db;
    }

    @ModelAttribute
    void noCache(HttpServletResponse res) {
        res.setHeader("Cache-Control", "no-store");
    }

    @GetMapping("/risk-radar")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String, Object> radar(HttpServletRequest req,
                                     @RequestParam(defaultValue = "24") int windowHours) {
        access.permitAny(req, "players", "orders", "ledger", "issue", "issueReview", "audit", "system");
        if (!ALLOWED_WINDOWS.contains(windowHours)) {
            throw new ResponseStatusException(BAD_REQUEST, "仅支持 24、72 或 168 小时风控窗口");
        }
        var perms = access.session(req).permissions();
        boolean canChips = perms.contains("ledger") || perms.contains("system");
        boolean canPlayers = perms.contains("players") || perms.contains("system");
        boolean canOrders = perms.contains("orders") || perms.contains("ledger") || perms.contains("system");
        boolean canCards = perms.contains("issue") || perms.contains("issueReview") || perms.contains("audit") || perms.contains("system");
        boolean canAudit = perms.contains("audit") || perms.contains("system");

        Instant now = Instant.now();
        Instant since = now.minusSeconds(windowHours * 3600L);
        LocalDateTime sinceLocal = LocalDateTime.ofInstant(since, BUSINESS_ZONE);
        long fromSec = since.getEpochSecond();
        long untilSec = now.getEpochSecond();
        boolean shortWin = windowHours <= 24;

        Map<String, List<Map<String, Object>>> sections = new LinkedHashMap<>();
        int totalAlerts = 0;
        int highAlerts = 0;

        if (canChips) {
            List<Map<String, Object>> redeems = mapper.findChipRedemptionSpikes(
                    sinceLocal, shortWin ? 3 : 6, shortWin ? 50_000L : 150_000L);
            List<Long> uids = extractUids(redeems, "uid");
            Map<Long, Map<String, Object>> buyByUid = new HashMap<>();
            if (!uids.isEmpty()) {
                for (var row : mapper.summarizeChipPurchasesByUids(uids, sinceLocal)) {
                    buyByUid.put(asLong(row.get("uid")), row);
                }
            }
            Map<Long, Map<String, Object>> users = fetchUserBriefs(uids);
            for (var r : redeems) {
                long uid = asLong(r.get("uid"));
                var buy = buyByUid.get(uid);
                r.put("total_buy_orders", buy == null ? 0L : asLong(buy.get("total_buy_orders")));
                r.put("total_bought_chips", buy == null ? 0L : asLong(buy.get("total_bought_chips")));
                r.put("window_rebate_gold", buy == null ? 0L : asLong(buy.get("window_rebate_gold")));
                r.put("rebate_owner_count", buy == null ? 0L : asLong(buy.get("rebate_owner_count")));
                attachUser(r, users.get(uid), "nick_name", "state");
                String sev = (asLong(r.get("redeem_count")) >= (shortWin ? 6 : 12)
                        || asLong(r.get("total_redeemed_chips")) >= (shortWin ? 200_000L : 500_000L)
                        || asLong(r.get("window_rebate_gold")) >= 10_000L) ? "high" : "warn";
                r.put("severity", sev);
                if ("high".equals(sev)) highAlerts++;
                totalAlerts++;
            }
            sections.put("chipArbitrage", redeems);

            List<Map<String, Object>> pairs = mapper.findRebatePairs(
                    sinceLocal, shortWin ? 3 : 6, shortWin ? 5_000L : 20_000L);
            Set<Long> pairUids = new LinkedHashSet<>();
            for (var r : pairs) {
                pairUids.add(asLong(r.get("owner_uid")));
                pairUids.add(asLong(r.get("buyer_uid")));
            }
            Map<Long, Map<String, Object>> pairUsers = fetchUserBriefs(pairUids);
            for (var r : pairs) {
                attachUser(r, pairUsers.get(asLong(r.get("owner_uid"))), "owner_nick", "owner_state");
                attachUser(r, pairUsers.get(asLong(r.get("buyer_uid"))), "buyer_nick", "buyer_state");
                String sev = (asLong(r.get("total_rebate_gold")) >= (shortWin ? 20_000L : 60_000L)
                        || asLong(r.get("rebate_orders")) >= (shortWin ? 8 : 15)) ? "high" : "warn";
                r.put("severity", sev);
                if ("high".equals(sev)) highAlerts++;
                totalAlerts++;
            }
            sections.put("rebatePairs", pairs);
        }

        if (canPlayers) {
            List<Map<String, Object>> clusters = mapper.findSharedIpClusters(sinceLocal, shortWin ? 2 : 3);
            for (var r : clusters) {
                long accounts = asLong(r.get("account_count"));
                long banned = asLong(r.get("banned_count"));
                String sev = (accounts >= 5 || banned >= 1) ? "high" : "warn";
                r.put("severity", sev);
                if ("high".equals(sev)) highAlerts++;
                totalAlerts++;
            }
            sections.put("sharedIpClusters", clusters);
        }

        if (canOrders) {
            List<Map<String, Object>> floods = mapper.findUnpaidOrderFloods(fromSec, untilSec, shortWin ? 5 : 10);
            List<Long> uids = extractUids(floods, "uid");
            Map<Long, Map<String, Object>> paidByUid = new HashMap<>();
            if (!uids.isEmpty()) {
                for (var row : mapper.countPaidOrdersByUids(uids, fromSec, untilSec)) {
                    paidByUid.put(asLong(row.get("uid")), row);
                }
            }
            Map<Long, Map<String, Object>> users = fetchUserBriefs(uids);
            for (var r : floods) {
                long uid = asLong(r.get("uid"));
                var paid = paidByUid.get(uid);
                long paidCount = paid == null ? 0L : asLong(paid.get("paid_count"));
                r.put("paid_count", paidCount);
                r.put("paid_amount", paid == null ? BigDecimal.ZERO : paid.getOrDefault("paid_amount", BigDecimal.ZERO));
                attachUser(r, users.get(uid), "nick_name", "state");
                long unpaidCount = asLong(r.get("unpaid_count"));
                String sev = (unpaidCount >= (shortWin ? 10 : 20) && paidCount == 0) ? "high" : "warn";
                r.put("severity", sev);
                if ("high".equals(sev)) highAlerts++;
                totalAlerts++;
            }
            sections.put("unpaidOrderFloods", floods);
        }

        if (canCards) {
            List<Map<String, Object>> opBursts = mapper.findCardOperatorBursts(
                    fromSec, shortWin ? 5 : 15, shortWin ? 1000L : 3000L);
            for (var r : opBursts) {
                long policyThreshold = asLong(r.get("policy_threshold"));
                long belowCount = asLong(r.get("below_threshold_count"));
                long belowCards = asLong(r.get("below_threshold_cards"));
                boolean splitSuspected = policyThreshold > 0 && belowCount >= 2 && belowCards > policyThreshold;
                r.put("split_suspected", splitSuspected);
                String sev = (splitSuspected || asLong(r.get("total_cards")) >= (shortWin ? 3000L : 8000L)) ? "high" : "warn";
                r.put("severity", sev);
                if ("high".equals(sev)) highAlerts++;
                totalAlerts++;
            }
            sections.put("cardOperatorBursts", opBursts);

            List<Map<String, Object>> recBursts = mapper.findCardRecipientBursts(
                    fromSec, shortWin ? 3 : 6, shortWin ? 500L : 1500L);
            Map<Long, Map<String, Object>> users = fetchUserBriefs(extractUids(recBursts, "uid"));
            for (var r : recBursts) {
                attachUser(r, users.get(asLong(r.get("uid"))), "nick_name", "state");
                String sev = asLong(r.get("total_cards")) >= (shortWin ? 2000L : 5000L) ? "high" : "warn";
                r.put("severity", sev);
                if ("high".equals(sev)) highAlerts++;
                totalAlerts++;
            }
            sections.put("cardRecipientBursts", recBursts);
        }

        if (canAudit) {
            List<Map<String, Object>> auditBursts = mapper.findSensitiveAuditBursts(
                    fromSec, AuditHistory.HIGH_RISK_ACTIONS, shortWin ? 8 : 20);
            for (var r : auditBursts) {
                String sev = asLong(r.get("action_count")) >= (shortWin ? 20 : 50) ? "high" : "warn";
                r.put("severity", sev);
                if ("high".equals(sev)) highAlerts++;
                totalAlerts++;
            }
            sections.put("sensitiveAuditBursts", auditBursts);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("windowHours", windowHours);
        out.put("since", TS_FMT.format(sinceLocal));
        out.put("until", TS_FMT.format(LocalDateTime.ofInstant(now, BUSINESS_ZONE)));
        out.put("totalAlerts", totalAlerts);
        out.put("highAlerts", highAlerts);
        out.put("sections", sections);
        return out;
    }

    /** 风控雷达同 IP 关联账号全量明细（与 sharedIpClusters O(7000) 统计口径 1:1 对齐）。 */
    @GetMapping("/risk-radar/ip-players")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String, Object> ipPlayers(HttpServletRequest req,
                                         @RequestParam String ip,
                                         @RequestParam(defaultValue = "24") int windowHours) {
        access.permit(req, "players");
        if (!ALLOWED_WINDOWS.contains(windowHours)) {
            throw new ResponseStatusException(BAD_REQUEST, "仅支持 24、72 或 168 小时风控窗口");
        }
        String trimmedIp = ip == null ? "" : ip.strip();
        if (!isValidIpFilter(trimmedIp)) {
            throw new ResponseStatusException(BAD_REQUEST, "IP 地址格式无效");
        }
        Instant now = Instant.now();
        LocalDateTime sinceLocal = LocalDateTime.ofInstant(now.minusSeconds(windowHours * 3600L), BUSINESS_ZONE);
        List<Map<String, Object>> rows = mapper.findPlayersByIpInWindow(sinceLocal, trimmedIp);
        List<Long> uids = extractUids(rows, "uid");
        Set<Long> boundUids = new HashSet<>();
        if (!uids.isEmpty()) {
            for (var bindRow : db.rows(select("joker_wechat_account", "uid").where(field("uid").in(uids)))) {
                Long bUid = bindRow.getLong("uid");
                if (bUid != null) boundUids.add(bUid);
            }
        }
        for (var r : rows) {
            long uid = asLong(r.get("uid"));
            Object legacyWechat = r.remove("wechat");
            Object rawPhone = r.remove("phone");
            boolean bound = (uid > 0 && boundUids.contains(uid))
                    || (legacyWechat instanceof String s && !s.isBlank());
            r.put("phone_bound", PlayerServiceProfile.maskPhone(rawPhone == null ? null : rawPhone.toString()));
            r.put("wechat_bound", bound ? "已绑定" : "未绑定");
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ip", trimmedIp);
        out.put("windowHours", windowHours);
        out.put("since", TS_FMT.format(sinceLocal));
        out.put("count", rows.size());
        out.put("rows", rows);
        return out;
    }

    private Map<Long, Map<String, Object>> fetchUserBriefs(Collection<Long> uids) {
        List<Long> valid = uids.stream().filter(u -> u != null && u > 0).distinct().toList();
        if (valid.isEmpty()) return Map.of();
        Map<Long, Map<String, Object>> map = new HashMap<>();
        for (var r : db.list(select("t_user", "userid", "nick_name", "state").where(field("userid").in(valid)))) {
            long uid = asLong(r.get("userid"));
            if (uid > 0) map.put(uid, r);
        }
        return map;
    }

    private static List<Long> extractUids(List<Map<String, Object>> rows, String key) {
        List<Long> ids = new ArrayList<>(rows.size());
        for (var r : rows) {
            long id = asLong(r.get(key));
            if (id > 0) ids.add(id);
        }
        return ids;
    }

    private static void attachUser(Map<String, Object> target, Map<String, Object> user, String nickKey, String stateKey) {
        target.put(nickKey, user == null ? "" : Objects.toString(user.get("nick_name"), ""));
        target.put(stateKey, user == null ? "" : Objects.toString(user.get("state"), ""));
    }

    private static long asLong(Object val) {
        return val instanceof Number n ? n.longValue() : 0L;
    }
}
