package com.j.joker.operations;

import com.j.joker.mapper.AgentHealthMapper;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import static org.springframework.http.HttpStatus.BAD_REQUEST;

/**
 * 代理网络留存衰减、新代理冷启动转化漏斗与三级分佣结构效率服务（双角色：运营后台 agents/ledger 与代理自助门户下级视图）。
 * <ul>
 *   <li>运营视角支持全局或指定上级筛选，并展示三级分佣渗透率与平台净留存率（{@code ims_tpcard.surplus}）。</li>
 *   <li>代理自助视角强制限定 {@code parentId = selfAgentId}，绝不查询或返回平台 {@code surplus}、上级或同级数据。</li>
 *   <li>{@code support} 角色在控制器层严格 403 拦截，财务零泄漏。</li>
 * </ul>
 */
@Service
public class AgentHealthService {
    private static final ZoneId BUSINESS_ZONE = AgentDailyReports.BUSINESS_ZONE;
    private static final DateTimeFormatter TS_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final Set<Integer> ALLOWED_DAYS = Set.of(14, 30);
    private static final Set<String> ALLOWED_LIFECYCLES = Set.of("all", "rising", "steady", "declining", "churned", "never_activated");
    private static final Set<String> ALLOWED_SECTIONS = Set.of("lifecycle", "onboarding", "commissionMix", "reinvest");
    private static final int AGENT_LIMIT = 500;
    private static final int GLOBAL_CARD_SCAN_LIMIT = 50_000;
    private static final long CACHE_TTL_MS = 60_000L;

    private final AgentHealthMapper mapper;
    private final ConcurrentHashMap<String, CacheEntry> cache = new ConcurrentHashMap<>();

    private record CacheEntry(long expiresAtMs, Map<String, Object> data) {}

    public AgentHealthService(AgentHealthMapper mapper) {
        this.mapper = mapper;
    }

    public static void validateCsvSection(String section) {
        if (section == null || !ALLOWED_SECTIONS.contains(section.strip())) {
            throw new ResponseStatusException(BAD_REQUEST, "导出维度仅支持 lifecycle、onboarding、commissionMix 或 reinvest");
        }
    }

    /** 运营后台全局/指定上级视角（含三级分佣渗透与平台净留存）。 */
    public Map<String, Object> analyzeOps(int days, String lifecycle, Long parentId, boolean refresh) {
        return analyzeInternal(days, lifecycle, parentId, null, true, refresh);
    }

    /** 代理自助门户视角（严格限定直属下级 parentid = selfAgentId，绝不暴露平台 surplus）。 */
    public Map<String, Object> analyzeAgency(long selfAgentId, int days, String lifecycle) {
        if (selfAgentId <= 1L) {
            throw new ResponseStatusException(BAD_REQUEST, "代理编号无效");
        }
        return analyzeInternal(days, lifecycle, selfAgentId, selfAgentId, false, true);
    }

    private Map<String, Object> analyzeInternal(int days, String lifecycle, Long parentId,
                                                Long scopedSelfAgentId, boolean opsMode, boolean refresh) {
        if (!ALLOWED_DAYS.contains(days)) {
            throw new ResponseStatusException(BAD_REQUEST, "统计窗口仅支持 14 或 30 天");
        }
        String normLc = lifecycle == null || lifecycle.isBlank() ? "all" : lifecycle.strip().toLowerCase(Locale.ROOT);
        if (!ALLOWED_LIFECYCLES.contains(normLc)) {
            throw new ResponseStatusException(BAD_REQUEST, "生命周期筛选无效");
        }
        if (parentId != null && parentId <= 0L) {
            throw new ResponseStatusException(BAD_REQUEST, "上级代理编号必须为正整数");
        }

        String cacheKey = (opsMode ? "ops" : "ag:" + scopedSelfAgentId) + ":" + days + ":" + normLc + ":" + (parentId == null ? "all" : parentId);
        long nowMs = System.currentTimeMillis();
        if (opsMode && !refresh) {
            CacheEntry hit = cache.get(cacheKey);
            if (hit != null && hit.expiresAtMs() > nowMs) return hit.data();
        }

        LocalDate today = LocalDate.now(BUSINESS_ZONE);
        LocalDate curFromDay = today.minusDays(days - 1L);
        LocalDate prevFromDay = curFromDay.minusDays(days);
        LocalDate tomorrow = today.plusDays(1L);
        LocalDateTime nowBj = LocalDateTime.now(BUSINESS_ZONE);
        LocalDateTime curSinceLocal = curFromDay.atStartOfDay();
        LocalDateTime prevSinceLocal = prevFromDay.atStartOfDay();
        LocalDateTime untilLocal = tomorrow.atStartOfDay();
        long curFromSec = AgentDailyReports.start(curFromDay);
        long prevFromSec = AgentDailyReports.start(prevFromDay);
        long todayStartSec = AgentDailyReports.start(today);
        long untilSec = AgentDailyReports.start(tomorrow);

        List<Map<String, Object>> agents = safeList(mapper.listActiveAgents(parentId, AGENT_LIMIT));
        List<Long> agentIds = new ArrayList<>(agents.size());
        for (var a : agents) {
            long aid = asLong(a.get("id"));
            if (aid > 0L) agentIds.add(aid);
        }

        Map<Long, Map<String, Object>> reportByAgent = new HashMap<>();
        Map<Long, Map<String, Object>> todayByAgent = new HashMap<>();
        Map<Long, Map<String, Object>> playersByAgent = new HashMap<>();
        Map<Long, Map<String, Object>> dispatchByAgent = new HashMap<>();
        Map<Long, Map<String, Object>> settleByAgent = new HashMap<>();

        if (!agentIds.isEmpty()) {
            for (var r : safeList(mapper.aggregateDualWindowReports(agentIds, prevFromDay, curFromDay, tomorrow))) {
                reportByAgent.put(asLong(r.get("agent_id")), r);
            }
            for (var t : safeList(mapper.aggregateTodayOrdersByAgents(agentIds, todayStartSec, untilSec))) {
                todayByAgent.put(asLong(t.get("agent_id")), t);
            }
            for (var p : safeList(mapper.aggregateAgentBoundPlayers(agentIds, curSinceLocal, prevSinceLocal))) {
                playersByAgent.put(asLong(p.get("agent_id")), p);
            }
            for (var d : safeList(mapper.aggregateAgentDispatches(agentIds, curFromSec, prevFromSec, untilSec))) {
                dispatchByAgent.put(asLong(d.get("agent_id")), d);
            }
            for (var s : safeList(mapper.aggregateAgentSettlementMix(agentIds, curSinceLocal, untilLocal))) {
                settleByAgent.put(asLong(s.get("agent_id")), s);
            }
        }

        int risingCnt = 0, steadyCnt = 0, decliningCnt = 0, churnedCnt = 0, neverActivatedCnt = 0;
        int onboarded90d = 0, onboardBoundPlayer = 0, onboardPaidOrder = 0, onboardIdleStock = 0;
        long totalWithdrawCents = 0L, totalReinvestCents = 0L, totalReinvestCards = 0L;
        BigDecimal totalCurPaid = BigDecimal.ZERO;
        BigDecimal totalPrevPaid = BigDecimal.ZERO;

        List<Map<String, Object>> lifecycleRows = new ArrayList<>();
        List<Map<String, Object>> onboardingRows = new ArrayList<>();
        List<Map<String, Object>> reinvestRows = new ArrayList<>();

        for (var a : agents) {
            long aid = asLong(a.get("id"));
            var rep = reportByAgent.get(aid);
            var tod = todayByAgent.get(aid);
            var pl = playersByAgent.get(aid);
            var disp = dispatchByAgent.get(aid);
            var setl = settleByAgent.get(aid);

            long curOrders = (rep == null ? 0L : asLong(rep.get("cur_orders")))
                    + (tod == null ? 0L : asLong(tod.get("today_orders")));
            BigDecimal curPaid = (rep == null ? BigDecimal.ZERO : asDecimal(rep.get("cur_paid")))
                    .add(tod == null ? BigDecimal.ZERO : asDecimal(tod.get("today_paid")));
            long curCommCents = rep == null ? 0L : asLong(rep.get("cur_comm_cents"));
            long prevOrders = rep == null ? 0L : asLong(rep.get("prev_orders"));
            BigDecimal prevPaid = rep == null ? BigDecimal.ZERO : asDecimal(rep.get("prev_paid"));

            long totalPlayers = pl == null ? 0L : asLong(pl.get("total_players"));
            long curNewPlayers = pl == null ? 0L : asLong(pl.get("cur_new_players"));
            long curDispatched = disp == null ? 0L : asLong(disp.get("cur_dispatched"));
            long prevDispatched = disp == null ? 0L : asLong(disp.get("prev_dispatched"));
            long stockCards = Math.max(0L, asLong(a.get("cardcount")));

            LocalDateTime addTime = toLocalDateTime(a.get("addtime"));
            long tenureDays = addTime == null ? 999L : Math.max(0L, Duration.between(addTime, nowBj).toDays());

            totalCurPaid = totalCurPaid.add(curPaid);
            totalPrevPaid = totalPrevPaid.add(prevPaid);

            // 生命周期判定（基于双期业绩 + 发卡 + 绑定玩家）
            double curScore = curPaid.doubleValue() + curDispatched * 0.5;
            double prevScore = prevPaid.doubleValue() + prevDispatched * 0.5;
            String lc;
            Double momPct = null;
            if (prevScore <= 0.0 && curScore <= 0.0) {
                lc = (totalPlayers == 0L && tenureDays >= 14L) ? "never_activated" : "churned";
            } else if (prevScore > 0.0 && curScore <= 0.0) {
                lc = "churned";
                momPct = -100.0;
            } else if (prevScore <= 0.0 && curScore > 0.0) {
                lc = "rising";
                momPct = 100.0;
            } else {
                double delta = (curScore - prevScore) * 100.0 / prevScore;
                momPct = BigDecimal.valueOf(delta).setScale(1, RoundingMode.HALF_UP).doubleValue();
                if (delta >= 20.0) lc = "rising";
                else if (delta <= -40.0) lc = "declining";
                else lc = "steady";
            }
            switch (lc) {
                case "rising" -> risingCnt++;
                case "steady" -> steadyCnt++;
                case "declining" -> decliningCnt++;
                case "churned" -> churnedCnt++;
                default -> neverActivatedCnt++;
            }

            if ("all".equals(normLc) || normLc.equals(lc)) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("agentId", aid);
                row.put("username", Objects.toString(a.get("username"), ""));
                row.put("uid", asLong(a.get("userid")));
                row.put("parentId", asLong(a.get("parentid")));
                row.put("cardStock", stockCards);
                row.put("totalPlayers", totalPlayers);
                row.put("curNewPlayers", curNewPlayers);
                row.put("curOrders", curOrders);
                row.put("curPaidYuan", curPaid.setScale(2, RoundingMode.HALF_UP).toPlainString());
                row.put("prevPaidYuan", prevPaid.setScale(2, RoundingMode.HALF_UP).toPlainString());
                row.put("curCommissionYuan", centsToYuan(curCommCents));
                row.put("curDispatched", curDispatched);
                row.put("momChangePct", momPct);
                row.put("tenureDays", tenureDays >= 999L ? null : tenureDays);
                row.put("lifecycle", lc);
                row.put("lifecycleLabel", lifecycleLabel(lc));
                row.put("_sort", switch (lc) {
                    case "churned" -> 0;
                    case "declining" -> 1;
                    case "never_activated" -> 2;
                    case "rising" -> 3;
                    default -> 4;
                });
                lifecycleRows.add(row);
            }

            // 近 90 天新入驻代理冷启动漏斗
            if (addTime != null && tenureDays <= 90L) {
                onboarded90d++;
                boolean bound = totalPlayers > 0L;
                boolean paid = curOrders > 0L || prevOrders > 0L;
                boolean idleStock = !paid && stockCards > 0L;
                if (bound) onboardBoundPlayer++;
                if (paid) onboardPaidOrder++;
                if (idleStock) onboardIdleStock++;

                String stage = paid ? "activated" : (bound ? "bound_only" : (idleStock ? "idle_stock" : "cold"));
                Map<String, Object> ob = new LinkedHashMap<>();
                ob.put("agentId", aid);
                ob.put("username", Objects.toString(a.get("username"), ""));
                ob.put("parentId", asLong(a.get("parentid")));
                ob.put("registeredAt", TS_FMT.format(addTime));
                ob.put("tenureDays", tenureDays);
                ob.put("totalPlayers", totalPlayers);
                ob.put("ordersTotal", curOrders + prevOrders);
                ob.put("cardStock", stockCards);
                ob.put("stage", stage);
                ob.put("stageLabel", switch (stage) {
                    case "activated" -> "已首单激活";
                    case "bound_only" -> "已绑玩家未成单";
                    case "idle_stock" -> "有库存未动销";
                    default -> "冷启动停滞";
                });
                onboardingRows.add(ob);
            }

            // 分佣结算现金提现 vs 兑卡复投比
            long wCents = setl == null ? 0L : asLong(setl.get("withdraw_cents"));
            long rCents = setl == null ? 0L : asLong(setl.get("reinvest_cents"));
            long rCards = setl == null ? 0L : asLong(setl.get("reinvest_cards"));
            if (wCents > 0L || rCents > 0L) {
                totalWithdrawCents += wCents;
                totalReinvestCents += rCents;
                totalReinvestCards += rCards;
                Map<String, Object> rv = new LinkedHashMap<>();
                rv.put("agentId", aid);
                rv.put("username", Objects.toString(a.get("username"), ""));
                rv.put("withdrawYuan", centsToYuan(wCents));
                rv.put("reinvestYuan", centsToYuan(rCents));
                rv.put("reinvestCards", rCards);
                rv.put("reinvestRatioPct", pct(rCents, wCents + rCents));
                rv.put("approvedCount", asLong(setl.get("approved_count")));
                reinvestRows.add(rv);
            }
        }

        lifecycleRows.sort(Comparator.comparingInt((Map<String, Object> r) -> (Integer) r.get("_sort"))
                .thenComparing(Comparator.comparing((Map<String, Object> r) -> asDecimal(r.get("prevPaidYuan"))).reversed()));
        for (var r : lifecycleRows) r.remove("_sort");
        reinvestRows.sort(Comparator.comparing((Map<String, Object> r) -> asDecimal(r.get("reinvestYuan")).add(asDecimal(r.get("withdrawYuan")))).reversed());

        // 三级分佣结构（严格区分运营全局视角 vs 代理自助个人视角）
        Map<String, Object> rates = safeMap(mapper.findGlobalCommissionRates());
        Map<String, Object> commissionMix = new LinkedHashMap<>();
        commissionMix.put("configuredL1Rate", asLong(rates.get("l1_rate")));
        commissionMix.put("configuredL2Rate", asLong(rates.get("l2_rate")));
        commissionMix.put("configuredL3Rate", asLong(rates.get("l3_rate")));

        if (opsMode) {
            Map<String, Object> gm = safeMap(mapper.aggregateGlobalCommissionMix(curSinceLocal, untilLocal, GLOBAL_CARD_SCAN_LIMIT));
            long gross = asLong(gm.get("gross_cents"));
            long l1 = asLong(gm.get("l1_cents"));
            long l2 = asLong(gm.get("l2_cents"));
            long l3 = asLong(gm.get("l3_cents"));
            long surplus = asLong(gm.get("surplus_cents"));
            long totalPayout = l1 + l2 + l3;
            commissionMix.put("receiptCount", asLong(gm.get("receipt_count")));
            commissionMix.put("grossYuan", centsToYuan(gross));
            commissionMix.put("l1Yuan", centsToYuan(l1));
            commissionMix.put("l2Yuan", centsToYuan(l2));
            commissionMix.put("l3Yuan", centsToYuan(l3));
            commissionMix.put("totalPayoutYuan", centsToYuan(totalPayout));
            commissionMix.put("platformSurplusYuan", centsToYuan(surplus));
            commissionMix.put("l1SharePct", pct(l1, gross));
            commissionMix.put("l2SharePct", pct(l2, gross));
            commissionMix.put("l3SharePct", pct(l3, gross));
            commissionMix.put("effectivePayoutPct", pct(totalPayout, gross));
            commissionMix.put("platformRetentionPct", pct(surplus, gross));
        } else {
            Map<String, Object> sm = safeMap(mapper.aggregateScopedAgentTierIncome(scopedSelfAgentId, curSinceLocal, untilLocal));
            long l1 = asLong(sm.get("l1_cents"));
            long l2 = asLong(sm.get("l2_cents"));
            long l3 = asLong(sm.get("l3_cents"));
            long total = l1 + l2 + l3;
            commissionMix.put("receiptCount", asLong(sm.get("receipt_count")));
            commissionMix.put("l1Yuan", centsToYuan(l1));
            commissionMix.put("l2Yuan", centsToYuan(l2));
            commissionMix.put("l3Yuan", centsToYuan(l3));
            commissionMix.put("totalIncomeYuan", centsToYuan(total));
            commissionMix.put("l1SharePct", pct(l1, total));
            commissionMix.put("l2SharePct", pct(l2, total));
            commissionMix.put("l3SharePct", pct(l3, total));
        }

        double overallMomPct = totalPrevPaid.signum() > 0
                ? totalCurPaid.subtract(totalPrevPaid).multiply(BigDecimal.valueOf(100))
                        .divide(totalPrevPaid, 1, RoundingMode.HALF_UP).doubleValue()
                : (totalCurPaid.signum() > 0 ? 100.0 : 0.0);

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("days", days);
        summary.put("fromDay", curFromDay.toString());
        summary.put("untilDay", today.toString());
        summary.put("activeAgents", agents.size());
        summary.put("risingCount", risingCnt);
        summary.put("steadyCount", steadyCnt);
        summary.put("decliningCount", decliningCnt);
        summary.put("churnedCount", churnedCnt);
        summary.put("neverActivatedCount", neverActivatedCnt);
        summary.put("curPaidYuan", totalCurPaid.setScale(2, RoundingMode.HALF_UP).toPlainString());
        summary.put("prevPaidYuan", totalPrevPaid.setScale(2, RoundingMode.HALF_UP).toPlainString());
        summary.put("overallMomPct", overallMomPct);
        summary.put("onboarded90d", onboarded90d);
        summary.put("onboardBoundPlayerPct", pct(onboardBoundPlayer, onboarded90d));
        summary.put("onboardActivatedPct", pct(onboardPaidOrder, onboarded90d));
        summary.put("onboardIdleStockCount", onboardIdleStock);
        summary.put("withdrawYuan", centsToYuan(totalWithdrawCents));
        summary.put("reinvestYuan", centsToYuan(totalReinvestCents));
        summary.put("reinvestCards", totalReinvestCards);
        summary.put("reinvestRatioPct", pct(totalReinvestCents, totalWithdrawCents + totalReinvestCents));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("generatedAt", TS_FMT.format(nowBj));
        result.put("summary", summary);
        result.put("commissionMix", commissionMix);
        result.put("lifecycle", lifecycleRows);
        result.put("onboarding", onboardingRows);
        result.put("reinvest", reinvestRows);

        if (opsMode) {
            if (cache.size() >= 32) cache.clear();
            cache.put(cacheKey, new CacheEntry(nowMs + CACHE_TTL_MS, result));
        }
        return result;
    }

    @SuppressWarnings("unchecked")
    public void writeCsv(OutputStream out, String section, Map<String, Object> data, boolean opsMode) throws IOException {
        validateCsvSection(section);
        switch (section.strip()) {
            case "lifecycle" -> {
                CsvExport.writeRow(out, "代理ID", "代理账号", "关联UID", "上级ID", "当前房卡库存",
                        "总绑定玩家", "本期新绑", "本期单数", "本期流水(元)", "上期流水(元)",
                        "环比变化(%)", "本期出库(张)", "本期分佣(元)", "生命周期态势");
                for (var r : (List<Map<String, Object>>) data.getOrDefault("lifecycle", List.of())) {
                    CsvExport.writeRow(out, r.get("agentId"), r.get("username"), r.get("uid"), r.get("parentId"),
                            r.get("cardStock"), r.get("totalPlayers"), r.get("curNewPlayers"), r.get("curOrders"),
                            r.get("curPaidYuan"), r.get("prevPaidYuan"),
                            r.get("momChangePct") == null ? "" : r.get("momChangePct"),
                            r.get("curDispatched"), r.get("curCommissionYuan"), r.get("lifecycleLabel"));
                }
            }
            case "onboarding" -> {
                CsvExport.writeRow(out, "代理ID", "代理账号", "上级ID", "入驻时间", "入驻天数",
                        "绑定玩家数", "累计单数", "当前库存", "冷启动阶段");
                for (var r : (List<Map<String, Object>>) data.getOrDefault("onboarding", List.of())) {
                    CsvExport.writeRow(out, r.get("agentId"), r.get("username"), r.get("parentId"),
                            r.get("registeredAt"), r.get("tenureDays"), r.get("totalPlayers"),
                            r.get("ordersTotal"), r.get("cardStock"), r.get("stageLabel"));
                }
            }
            case "commissionMix" -> {
                Map<String, Object> cm = (Map<String, Object>) data.getOrDefault("commissionMix", Map.of());
                if (opsMode) {
                    CsvExport.writeRow(out, "分佣笔数", "总成交额(元)", "一级分佣(元)", "二级分佣(元)",
                            "三级分佣(元)", "总分佣支出(元)", "平台净留存(元)", "实际分佣率(%)", "平台净留存率(%)");
                    CsvExport.writeRow(out, cm.get("receiptCount"), cm.get("grossYuan"), cm.get("l1Yuan"),
                            cm.get("l2Yuan"), cm.get("l3Yuan"), cm.get("totalPayoutYuan"),
                            cm.get("platformSurplusYuan"), cm.get("effectivePayoutPct"), cm.get("platformRetentionPct"));
                } else {
                    CsvExport.writeRow(out, "分佣笔数", "直属一级收益(元)", "二级团队收益(元)", "三级团队收益(元)", "合计收益(元)");
                    CsvExport.writeRow(out, cm.get("receiptCount"), cm.get("l1Yuan"), cm.get("l2Yuan"),
                            cm.get("l3Yuan"), cm.get("totalIncomeYuan"));
                }
            }
            default -> {
                CsvExport.writeRow(out, "代理ID", "代理账号", "现金提现(元)", "分佣兑卡复投(元)",
                        "复投获卡(张)", "复投占比(%)", "窗口审批笔数");
                for (var r : (List<Map<String, Object>>) data.getOrDefault("reinvest", List.of())) {
                    CsvExport.writeRow(out, r.get("agentId"), r.get("username"), r.get("withdrawYuan"),
                            r.get("reinvestYuan"), r.get("reinvestCards"), r.get("reinvestRatioPct"), r.get("approvedCount"));
                }
            }
        }
    }

    private static String lifecycleLabel(String lc) {
        return switch (lc) {
            case "rising" -> "增长拉升(≥+20%)";
            case "steady" -> "平稳运行";
            case "declining" -> "明显衰减(≤-40%)";
            case "churned" -> "已断档流失";
            default -> "冷启动未激活";
        };
    }

    private static String centsToYuan(long cents) {
        return BigDecimal.valueOf(cents, 2).toPlainString();
    }

    private static double pct(long num, long denom) {
        if (denom <= 0L || num <= 0L) return 0.0;
        return BigDecimal.valueOf(num * 100.0 / denom).setScale(1, RoundingMode.HALF_UP).doubleValue();
    }

    private static long asLong(Object v) {
        if (v instanceof Number n) return n.longValue();
        if (v == null) return 0L;
        try { return Long.parseLong(v.toString().strip()); } catch (NumberFormatException e) { return 0L; }
    }

    private static BigDecimal asDecimal(Object v) {
        if (v instanceof BigDecimal bd) return bd;
        if (v instanceof Number n) return BigDecimal.valueOf(n.doubleValue());
        if (v == null) return BigDecimal.ZERO;
        try { return new BigDecimal(v.toString().strip()); } catch (NumberFormatException e) { return BigDecimal.ZERO; }
    }

    private static LocalDateTime toLocalDateTime(Object v) {
        if (v == null) return null;
        if (v instanceof LocalDateTime ldt) return ldt;
        if (v instanceof Timestamp ts) return ts.toLocalDateTime();
        if (v instanceof Instant ins) return LocalDateTime.ofInstant(ins, BUSINESS_ZONE);
        return null;
    }

    private static List<Map<String, Object>> safeList(List<Map<String, Object>> list) {
        return list == null ? List.of() : list;
    }

    private static Map<String, Object> safeMap(Map<String, Object> map) {
        return map == null ? Map.of() : map;
    }
}
