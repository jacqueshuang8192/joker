package com.j.joker.operations;

import static com.j.joker.datasource.FlexStore.field;
import static com.j.joker.datasource.FlexStore.select;
import static com.j.joker.operations.AgentDailyReports.BUSINESS_ZONE;
import static org.springframework.http.HttpStatus.BAD_REQUEST;

import com.j.joker.datasource.FlexStore;
import com.j.joker.mapper.FinanceMapper;
import com.mybatisflex.core.row.Row;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * 代理排行榜与转化漏斗聚合服务（零新表）：
 * 供运营财务工作台（全量/按上级下钻）与代理门户（严格限定本人及直属下级）复用一致的统计口径与分佣台账。
 */
@Component
class AgentLeaderboardService {
    private static final Set<String> SORTS = Set.of("gmv", "orders", "payers", "repeat", "conversion", "commission", "newBound");
    private final FlexStore db;
    private final FinanceMapper mapper;

    AgentLeaderboardService(FlexStore db, FinanceMapper mapper) {
        this.db = db;
        this.mapper = mapper;
    }

    static void validateWindow(int days, String sort) {
        if (days != 7 && days != 30) {
            throw new ResponseStatusException(BAD_REQUEST, "仅支持近 7 日或近 30 日统计窗口");
        }
        if (sort == null || !SORTS.contains(sort)) {
            throw new ResponseStatusException(BAD_REQUEST, "排序字段无效");
        }
    }

    Map<String, Object> opsLeaderboard(int days, String sort, Long parentId, String key, int limit) {
        validateWindow(days, sort);
        if (parentId != null && parentId <= 1) {
            throw new ResponseStatusException(BAD_REQUEST, "上级代理编号无效");
        }
        String trimmed = key == null ? "" : key.strip();
        if (trimmed.length() > 64) {
            throw new ResponseStatusException(BAD_REQUEST, "筛选关键字过长");
        }
        if (limit < 1 || limit > 2000) {
            throw new ResponseStatusException(BAD_REQUEST, "返回条数超出范围");
        }

        LocalDate today = LocalDate.now(BUSINESS_ZONE);
        LocalDate fromDay = today.minusDays(days - 1L);
        LocalDate untilDay = today.plusDays(1L);
        long fromSec = AgentDailyReports.start(fromDay);
        long untilSec = AgentDailyReports.start(untilDay);
        LocalDateTime sinceLocal = fromDay.atStartOfDay();
        LocalDateTime untilLocal = untilDay.atStartOfDay();

        List<Row> agentRows = loadOpsCandidates(parentId, trimmed, fromSec, untilSec, sinceLocal, untilLocal);
        List<Map<String, Object>> ranked = buildRankedRows(agentRows, fromSec, untilSec, sinceLocal, untilLocal, sort);
        Map<String, Object> funnel = summarizeFunnel(ranked);

        List<Map<String, Object>> sliced = ranked.size() > limit ? ranked.subList(0, limit) : ranked;
        for (int i = 0; i < sliced.size(); i++) {
            sliced.get(i).put("rank", i + 1);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("windowDays", days);
        out.put("from", fromDay.toString());
        out.put("to", today.toString());
        out.put("sort", sort);
        out.put("parentId", parentId);
        out.put("totalAgents", ranked.size());
        out.put("funnel", funnel);
        out.put("rows", sliced);
        return out;
    }

    Map<String, Object> agencyLeaderboard(long selfAgentId, int days, String sort) {
        validateWindow(days, sort);
        LocalDate today = LocalDate.now(BUSINESS_ZONE);
        LocalDate fromDay = today.minusDays(days - 1L);
        LocalDate untilDay = today.plusDays(1L);
        long fromSec = AgentDailyReports.start(fromDay);
        long untilSec = AgentDailyReports.start(untilDay);
        LocalDateTime sinceLocal = fromDay.atStartOfDay();
        LocalDateTime untilLocal = untilDay.atStartOfDay();

        List<Row> selfRows = db.rows(select("ims_tpuser",
                "id", "userid", "username", "parentid", "status", "cardcount",
                "commission_cardA", "commission_cardB", "commission_cardC", "settled_commission_cents")
                .where(field("id").eq(selfAgentId)));
        List<Row> subRows = db.rows(select("ims_tpuser",
                "id", "userid", "username", "parentid", "status", "cardcount",
                "commission_cardA", "commission_cardB", "commission_cardC", "settled_commission_cents")
                .where(field("parentid").eq(selfAgentId))
                .and(field("typeid").eq(0))
                .and(field("id").gt(1))
                .orderBy(field("id").desc())
                .limit(500));

        List<Row> combined = new ArrayList<>(1 + subRows.size());
        combined.addAll(selfRows);
        combined.addAll(subRows);

        List<Map<String, Object>> allMetrics = buildRankedRows(combined, fromSec, untilSec, sinceLocal, untilLocal, sort);
        Map<String, Object> selfMetric = null;
        List<Map<String, Object>> subAgents = new ArrayList<>(subRows.size());
        for (var row : allMetrics) {
            if (asLong(row.get("agentId")) == selfAgentId) {
                selfMetric = row;
            } else {
                subAgents.add(row);
            }
        }
        for (int i = 0; i < subAgents.size(); i++) {
            subAgents.get(i).put("rank", i + 1);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("windowDays", days);
        out.put("from", fromDay.toString());
        out.put("to", today.toString());
        out.put("sort", sort);
        out.put("selfFunnel", selfMetric);
        out.put("downlineFunnel", summarizeFunnel(subAgents));
        out.put("totalSubAgents", subAgents.size());
        out.put("subAgents", subAgents);
        return out;
    }

    void writeLeaderboardCsv(OutputStream out, List<Map<String, Object>> rows) throws IOException {
        CsvExport.writeRow(out,
                "排名", "代理编号", "代理账号", "代理玩家UID", "上级代理编号", "状态",
                "区间GMV(元)", "区间订单数", "区间付费人数", "复购人数(>=2单)", "复购率(%)",
                "新增绑定玩家", "新绑转化付费", "新绑转化率(%)", "累计绑定玩家", "累计转化率(%)",
                "区间分佣(元)", "已结算分佣(元)", "待审批冻结(元)", "可结算余额(元)", "房卡库存");
        for (var r : rows) {
            CsvExport.writeRow(out,
                    r.get("rank"),
                    r.get("agentId"),
                    r.get("username"),
                    r.get("uid"),
                    r.get("parentId"),
                    Integer.valueOf(1).equals(r.get("status")) ? "启用" : "停用",
                    formatYuan(r.get("paidGmv")),
                    r.get("orderCount"),
                    r.get("uniquePayers"),
                    r.get("repeatPayers"),
                    r.get("repeatRatePct"),
                    r.get("newBoundPlayers"),
                    r.get("newBoundPayers"),
                    r.get("cohortConversionRatePct"),
                    r.get("totalBoundPlayers"),
                    r.get("overallConversionRatePct"),
                    centsToYuan(asLong(r.get("windowCommissionCents"))),
                    centsToYuan(asLong(r.get("settledCommissionCents"))),
                    centsToYuan(asLong(r.get("pendingSettlementCents"))),
                    centsToYuan(asLong(r.get("unsettledCommissionCents"))),
                    r.get("cardCount"));
        }
    }

    private List<Row> loadOpsCandidates(Long parentId, String trimmed, long fromSec, long untilSec,
                                        LocalDateTime sinceLocal, LocalDateTime untilLocal) {
        var q = select("ims_tpuser",
                "id", "userid", "username", "parentid", "status", "cardcount",
                "commission_cardA", "commission_cardB", "commission_cardC", "settled_commission_cents")
                .where(field("typeid").eq(0))
                .and(field("id").gt(1));
        if (parentId != null) {
            q.and(field("parentid").eq(parentId));
        }
        if (!trimmed.isEmpty()) {
            String escaped = "%" + trimmed.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
            Long num = trimmed.matches("[0-9]{1,12}") ? Long.parseLong(trimmed) : null;
            var cond = field("username").like(escaped);
            if (num != null) cond = cond.or(field("id").eq(num)).or(field("userid").eq(num));
            q.and(cond);
            return db.rows(q.orderBy(field("id").desc()).limit(500));
        }
        if (parentId != null) {
            return db.rows(q.orderBy(field("id").desc()).limit(500));
        }
        // 全量无条件视角：优先收集窗口内有下单或新增绑定的活跃代理，再补齐近期代理（总上限 1000）
        Set<Long> activeIds = new LinkedHashSet<>();
        for (var r : mapper.aggregateAgentOrderStats(fromSec, untilSec, sinceLocal, untilLocal, null)) {
            long aid = asLong(r.get("agent_id"));
            if (aid > 1) activeIds.add(aid);
        }
        for (var r : mapper.countNewBoundPlayersByAgent(sinceLocal, untilLocal, null)) {
            long aid = asLong(r.get("agent_id"));
            if (aid > 1) activeIds.add(aid);
        }
        Map<Long, Row> byId = new LinkedHashMap<>();
        if (!activeIds.isEmpty()) {
            List<Long> idList = new ArrayList<>(activeIds);
            if (idList.size() > 1000) idList = idList.subList(0, 1000);
            for (var r : db.rows(select("ims_tpuser",
                    "id", "userid", "username", "parentid", "status", "cardcount",
                    "commission_cardA", "commission_cardB", "commission_cardC", "settled_commission_cents")
                    .where(field("typeid").eq(0)).and(field("id").in(idList)))) {
                byId.put(r.getLong("id"), r);
            }
        }
        if (byId.size() < 200) {
            for (var r : db.rows(q.orderBy(field("id").desc()).limit(200))) {
                byId.putIfAbsent(r.getLong("id"), r);
            }
        }
        return new ArrayList<>(byId.values());
    }

    private List<Map<String, Object>> buildRankedRows(List<Row> agentRows, long fromSec, long untilSec,
                                                      LocalDateTime sinceLocal, LocalDateTime untilLocal, String sort) {
        if (agentRows.isEmpty()) return List.of();
        List<Long> ids = agentRows.stream().map(r -> r.getLong("id")).filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) return List.of();

        Map<Long, Map<String, Object>> orderStats = indexByAgent(mapper.aggregateAgentOrderStats(fromSec, untilSec, sinceLocal, untilLocal, ids));
        Map<Long, Map<String, Object>> newBounds = indexByAgent(mapper.countNewBoundPlayersByAgent(sinceLocal, untilLocal, ids));
        Map<Long, Map<String, Object>> totalBounds = indexByAgent(mapper.countTotalBoundPlayersByAgent(ids));
        Map<Long, Map<String, Object>> winComm = indexByAgent(mapper.sumWindowCommissionByAgents(sinceLocal, untilLocal, ids));
        Map<Long, Map<String, Object>> lifeComm = indexByAgent(mapper.sumLifetimeCommissionByAgents(ids));
        Map<Long, Map<String, Object>> pendingSettle = indexByAgent(mapper.sumPendingSettlementsByAgents(ids));

        List<Map<String, Object>> rows = new ArrayList<>(agentRows.size());
        for (var a : agentRows) {
            long aid = a.getLong("id");
            var os = orderStats.get(aid);
            long uniquePayers = os == null ? 0L : asLong(os.get("unique_payers"));
            long repeatPayers = os == null ? 0L : asLong(os.get("repeat_payers"));
            long newBoundPayers = os == null ? 0L : asLong(os.get("new_bound_payers"));
            long orderCount = os == null ? 0L : asLong(os.get("order_count"));
            BigDecimal paidGmv = os == null ? BigDecimal.ZERO : asDecimal(os.get("paid_gmv"));

            var nb = newBounds.get(aid);
            long newBoundPlayers = nb == null ? 0L : asLong(nb.get("new_bound_players"));
            var tb = totalBounds.get(aid);
            long totalBoundPlayers = tb == null ? 0L : asLong(tb.get("total_bound_players"));

            var wc = winComm.get(aid);
            long windowCommissionCents = wc == null ? 0L : Math.max(0L, asLong(wc.get("window_commission_cents")));
            long storedCards = Math.max(0L, a.getLong("commission_cardA", 0L))
                    + Math.max(0L, a.getLong("commission_cardB", 0L))
                    + Math.max(0L, a.getLong("commission_cardC", 0L));
            var lc = lifeComm.get(aid);
            long ledgerTotal = lc == null ? 0L : Math.max(0L, asLong(lc.get("lifetime_commission_cents")));
            long totalCommissionCents = Math.max(storedCards, ledgerTotal);
            long settledOrFrozen = Math.max(0L, a.getLong("settled_commission_cents", 0L));
            var ps = pendingSettle.get(aid);
            long pendingCents = ps == null ? 0L : Math.max(0L, asLong(ps.get("pending_cents")));
            long settledCents = Math.max(0L, settledOrFrozen - pendingCents);
            long unsettledCents = Math.max(0L, totalCommissionCents - settledOrFrozen);

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("agentId", aid);
            item.put("uid", a.getLong("userid", 0L));
            item.put("username", Objects.toString(a.getString("username"), ""));
            item.put("parentId", a.getLong("parentid", 0L));
            item.put("status", a.getInt("status", 0));
            item.put("cardCount", a.getInt("cardcount", 0));
            item.put("paidGmv", paidGmv.setScale(2, RoundingMode.HALF_UP));
            item.put("orderCount", orderCount);
            item.put("uniquePayers", uniquePayers);
            item.put("repeatPayers", repeatPayers);
            item.put("repeatRatePct", pct(repeatPayers, uniquePayers));
            item.put("newBoundPlayers", newBoundPlayers);
            item.put("newBoundPayers", newBoundPayers);
            item.put("cohortConversionRatePct", pct(newBoundPayers, newBoundPlayers));
            item.put("totalBoundPlayers", totalBoundPlayers);
            item.put("overallConversionRatePct", pct(uniquePayers, totalBoundPlayers));
            item.put("windowCommissionCents", windowCommissionCents);
            item.put("totalCommissionCents", totalCommissionCents);
            item.put("settledCommissionCents", settledCents);
            item.put("pendingSettlementCents", pendingCents);
            item.put("unsettledCommissionCents", unsettledCents);
            rows.add(item);
        }

        Comparator<Map<String, Object>> cmp = switch (sort) {
            case "orders" -> Comparator.<Map<String, Object>>comparingLong(r -> asLong(r.get("orderCount"))).reversed();
            case "payers" -> Comparator.<Map<String, Object>>comparingLong(r -> asLong(r.get("uniquePayers"))).reversed();
            case "repeat" -> Comparator.<Map<String, Object>>comparingDouble(r -> asDouble(r.get("repeatRatePct"))).reversed()
                    .thenComparing(Comparator.<Map<String, Object>>comparingLong(r -> asLong(r.get("repeatPayers"))).reversed());
            case "conversion" -> Comparator.<Map<String, Object>>comparingDouble(r -> asDouble(r.get("cohortConversionRatePct"))).reversed()
                    .thenComparing(Comparator.<Map<String, Object>>comparingDouble(r -> asDouble(r.get("overallConversionRatePct"))).reversed());
            case "commission" -> Comparator.<Map<String, Object>>comparingLong(r -> asLong(r.get("windowCommissionCents"))).reversed();
            case "newBound" -> Comparator.<Map<String, Object>>comparingLong(r -> asLong(r.get("newBoundPlayers"))).reversed();
            default -> Comparator.<Map<String, Object>, BigDecimal>comparing(r -> asDecimal(r.get("paidGmv"))).reversed();
        };
        rows.sort(cmp.thenComparing(Comparator.<Map<String, Object>, BigDecimal>comparing(r -> asDecimal(r.get("paidGmv"))).reversed())
                .thenComparingLong(r -> asLong(r.get("agentId"))));
        return rows;
    }

    private static Map<String, Object> summarizeFunnel(List<Map<String, Object>> rows) {
        BigDecimal totalGmv = BigDecimal.ZERO;
        long totalOrders = 0, uniquePayers = 0, repeatPayers = 0, newBound = 0, newBoundPayers = 0, totalBound = 0;
        long windowComm = 0, settledComm = 0, pendingComm = 0, unsettledComm = 0;
        for (var r : rows) {
            totalGmv = totalGmv.add(asDecimal(r.get("paidGmv")));
            totalOrders += asLong(r.get("orderCount"));
            uniquePayers += asLong(r.get("uniquePayers"));
            repeatPayers += asLong(r.get("repeatPayers"));
            newBound += asLong(r.get("newBoundPlayers"));
            newBoundPayers += asLong(r.get("newBoundPayers"));
            totalBound += asLong(r.get("totalBoundPlayers"));
            windowComm += asLong(r.get("windowCommissionCents"));
            settledComm += asLong(r.get("settledCommissionCents"));
            pendingComm += asLong(r.get("pendingSettlementCents"));
            unsettledComm += asLong(r.get("unsettledCommissionCents"));
        }
        Map<String, Object> f = new LinkedHashMap<>();
        f.put("agentCount", rows.size());
        f.put("paidGmv", totalGmv.setScale(2, RoundingMode.HALF_UP));
        f.put("orderCount", totalOrders);
        f.put("uniquePayers", uniquePayers);
        f.put("repeatPayers", repeatPayers);
        f.put("repeatRatePct", pct(repeatPayers, uniquePayers));
        f.put("newBoundPlayers", newBound);
        f.put("newBoundPayers", newBoundPayers);
        f.put("cohortConversionRatePct", pct(newBoundPayers, newBound));
        f.put("totalBoundPlayers", totalBound);
        f.put("overallConversionRatePct", pct(uniquePayers, totalBound));
        f.put("windowCommissionCents", windowComm);
        f.put("settledCommissionCents", settledComm);
        f.put("pendingSettlementCents", pendingComm);
        f.put("unsettledCommissionCents", unsettledComm);
        return f;
    }

    private static Map<Long, Map<String, Object>> indexByAgent(List<Map<String, Object>> list) {
        if (list == null || list.isEmpty()) return Map.of();
        Map<Long, Map<String, Object>> out = new HashMap<>(list.size() * 2);
        for (var row : list) {
            long aid = asLong(row.get("agent_id"));
            if (aid > 0) out.put(aid, row);
        }
        return out;
    }

    private static double pct(long num, long denom) {
        if (denom <= 0 || num <= 0) return 0.0;
        return Math.round(num * 10000.0 / denom) / 100.0;
    }

    private static long asLong(Object val) {
        return val instanceof Number n ? n.longValue() : 0L;
    }

    private static double asDouble(Object val) {
        return val instanceof Number n ? n.doubleValue() : 0.0;
    }

    private static BigDecimal asDecimal(Object val) {
        if (val instanceof BigDecimal bd) return bd;
        if (val instanceof Number n) return BigDecimal.valueOf(n.doubleValue());
        return BigDecimal.ZERO;
    }

    private static String formatYuan(Object val) {
        return asDecimal(val).setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private static String centsToYuan(long cents) {
        return BigDecimal.valueOf(cents, 2).toPlainString();
    }
}
