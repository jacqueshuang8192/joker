package com.j.joker.operations;

import static com.j.joker.datasource.FlexStore.field;
import static com.j.joker.datasource.FlexStore.select;
import static com.j.joker.operations.AgentDailyReports.BUSINESS_ZONE;
import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.NOT_FOUND;

import com.j.joker.datasource.FlexStore;
import com.j.joker.mapper.FinanceMapper;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * 代理三级伞下拓扑树与业绩下钻服务（纯零新表，常数次批量索引查询）：
 * - 支持运营后台任一代理下钻（含上级面包屑）与代理自助端本人伞下拓扑（严格隔离上级与敏感字段）。
 * - 严格有界：L1 最多 100 名直属下级、L2 最多 200 名二级下级，内置 visited 防环保护。
 */
@Component
class AgentTreeService {
    static final int MAX_LEVEL1 = 100;
    static final int MAX_LEVEL2 = 200;
    private static final Set<Integer> ALLOWED_DAYS = Set.of(7, 30);
    private static final String TABLE = "ims_tpuser";
    private static final String[] SAFE_COLUMNS = {
            "id", "username", "userid", "parentid", "status",
            "cardcount", "discount", "commission_cardA", "commission_cardB",
            "commission_cardC", "settled_commission_cents", "addtime"
    };
    private static final DateTimeFormatter TS_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final FlexStore db;
    private final FinanceMapper financeMapper;

    AgentTreeService(FlexStore db, FinanceMapper financeMapper) {
        this.db = db;
        this.financeMapper = financeMapper;
    }

    static void validateDays(int days) {
        if (!ALLOWED_DAYS.contains(days)) {
            throw new ResponseStatusException(BAD_REQUEST, "统计窗口仅支持 7 天或 30 天");
        }
    }

    static long computeAvailableCommissionCents(long colA, long colB, long colC,
                                                long ledgerTotalCents, long settledOrFrozenCents) {
        long colSum = Math.max(0L, colA) + Math.max(0L, colB) + Math.max(0L, colC);
        long lifetime = Math.max(colSum, Math.max(0L, ledgerTotalCents));
        return Math.max(0L, lifetime - Math.max(0L, settledOrFrozenCents));
    }

    record NodeMetrics(long boundPlayers, long paidOrders, BigDecimal paidGmv, long uniquePayers,
                       long windowCommissionCents, long pendingSettlementCents,
                       long availableCommissionCents, long directSubAgents) {}

    /** 纯函数构造带防环和自底向上汇总的三级拓扑节点，便于单测验证。 */
    static Map<String, Object> assembleTree(
            Map<String, Object> rootRow,
            List<Map<String, Object>> level1Rows,
            List<Map<String, Object>> level2Rows,
            Map<Long, NodeMetrics> metricsById) {
        long rootId = asLong(rootRow.get("id"));
        Map<Long, List<Map<String, Object>>> l2ByParent = new LinkedHashMap<>();
        for (var r : level2Rows) {
            long pid = asLong(r.get("parentid"));
            l2ByParent.computeIfAbsent(pid, k -> new ArrayList<>()).add(r);
        }

        List<Map<String, Object>> l1Nodes = new ArrayList<>();
        for (var l1 : level1Rows) {
            long l1Id = asLong(l1.get("id"));
            List<Map<String, Object>> l2Nodes = new ArrayList<>();
            for (var l2 : l2ByParent.getOrDefault(l1Id, List.of())) {
                l2Nodes.add(buildNode(l2, 2, List.of(), metricsById));
            }
            sortNodes(l2Nodes);
            l1Nodes.add(buildNode(l1, 1, l2Nodes, metricsById));
        }
        sortNodes(l1Nodes);
        return buildNode(rootRow, 0, l1Nodes, metricsById);
    }

    private static Map<String, Object> buildNode(
            Map<String, Object> row,
            int depth,
            List<Map<String, Object>> children,
            Map<Long, NodeMetrics> metricsById) {
        long id = asLong(row.get("id"));
        NodeMetrics m = metricsById.getOrDefault(id,
                new NodeMetrics(0L, 0L, BigDecimal.ZERO, 0L, 0L, 0L, 0L, 0L));
        long selfCards = Math.max(0L, asLong(row.get("cardcount")));

        long subAgents = 0L;
        long subBound = m.boundPlayers();
        long subOrders = m.paidOrders();
        BigDecimal subGmv = m.paidGmv();
        long subWinComm = m.windowCommissionCents();
        long subPending = m.pendingSettlementCents();
        long subCards = selfCards;

        for (var child : children) {
            @SuppressWarnings("unchecked")
            Map<String, Object> cs = (Map<String, Object>) child.get("subtree");
            subAgents += 1L + asLong(cs.get("descendantAgents"));
            subBound += asLong(cs.get("boundPlayers"));
            subOrders += asLong(cs.get("paidOrders"));
            subGmv = subGmv.add(toBigDecimal(cs.get("paidGmv")));
            subWinComm += asLong(cs.get("windowCommissionCents"));
            subPending += asLong(cs.get("pendingSettlementCents"));
            subCards += asLong(cs.get("cardCount"));
        }

        Map<String, Object> selfMap = new LinkedHashMap<>();
        selfMap.put("boundPlayers", m.boundPlayers());
        selfMap.put("paidOrders", m.paidOrders());
        selfMap.put("paidGmv", m.paidGmv().setScale(2, RoundingMode.HALF_UP).toPlainString());
        selfMap.put("uniquePayers", m.uniquePayers());
        selfMap.put("windowCommissionCents", m.windowCommissionCents());
        selfMap.put("pendingSettlementCents", m.pendingSettlementCents());
        selfMap.put("availableCommissionCents", m.availableCommissionCents());

        Map<String, Object> subMap = new LinkedHashMap<>();
        subMap.put("descendantAgents", subAgents);
        subMap.put("boundPlayers", subBound);
        subMap.put("paidOrders", subOrders);
        subMap.put("paidGmv", subGmv.setScale(2, RoundingMode.HALF_UP).toPlainString());
        subMap.put("windowCommissionCents", subWinComm);
        subMap.put("pendingSettlementCents", subPending);
        subMap.put("cardCount", subCards);

        Map<String, Object> node = new LinkedHashMap<>();
        node.put("id", id);
        node.put("username", Objects.toString(row.get("username"), ""));
        node.put("uid", asLong(row.get("userid")));
        node.put("parentId", asLong(row.get("parentid")));
        node.put("depth", depth);
        node.put("status", (int) asLong(row.get("status")));
        node.put("cardCount", selfCards);
        node.put("discount", Math.max(0L, asLong(row.get("discount"))));
        node.put("addtime", formatTime(row.get("addtime")));
        node.put("directSubAgents", m.directSubAgents());
        node.put("self", selfMap);
        node.put("subtree", subMap);
        node.put("children", children);
        return node;
    }

    private static void sortNodes(List<Map<String, Object>> nodes) {
        nodes.sort((a, b) -> {
            @SuppressWarnings("unchecked")
            Map<String, Object> sa = (Map<String, Object>) a.get("subtree");
            @SuppressWarnings("unchecked")
            Map<String, Object> sb = (Map<String, Object>) b.get("subtree");
            int cmp = toBigDecimal(sb.get("paidGmv")).compareTo(toBigDecimal(sa.get("paidGmv")));
            if (cmp != 0) return cmp;
            cmp = Long.compare(asLong(sb.get("boundPlayers")), asLong(sa.get("boundPlayers")));
            if (cmp != 0) return cmp;
            return Long.compare(asLong(a.get("id")), asLong(b.get("id")));
        });
    }

    Map<String, Object> buildTree(long rootId, int days, boolean includeParentBreadcrumb) {
        validateDays(days);
        if (rootId <= 1) {
            throw new ResponseStatusException(BAD_REQUEST, "代理编号无效");
        }
        var rootRows = db.list(select(TABLE, SAFE_COLUMNS)
                .where(field("id").eq(rootId)).and(field("typeid").eq(0)).and(field("id").gt(1)));
        if (rootRows.isEmpty()) {
            throw new ResponseStatusException(NOT_FOUND, "未找到该代理账号");
        }
        Map<String, Object> rootRow = rootRows.getFirst();

        Set<Long> visited = new LinkedHashSet<>();
        visited.add(rootId);

        // Level 1: 直属下级代理（有界 LIMIT 101，内置 visited 防自环）
        var rawL1 = db.list(select(TABLE, SAFE_COLUMNS)
                .where(field("parentid").eq(rootId)).and(field("typeid").eq(0)).and(field("id").gt(1))
                .orderBy(field("id").desc()).limit(MAX_LEVEL1 + 1));
        List<Map<String, Object>> l1Rows = new ArrayList<>();
        List<Long> l1Ids = new ArrayList<>();
        boolean l1Truncated = false;
        for (var r : rawL1) {
            long id = asLong(r.get("id"));
            if (id <= 1 || visited.contains(id)) continue;
            if (l1Rows.size() >= MAX_LEVEL1) {
                l1Truncated = true;
                break;
            }
            visited.add(id);
            l1Rows.add(r);
            l1Ids.add(id);
        }

        // Level 2: 二级下级代理（单次批量 IN 查询，有界 LIMIT 201，visited 防二元环）
        List<Map<String, Object>> l2Rows = new ArrayList<>();
        boolean l2Truncated = false;
        if (!l1Ids.isEmpty()) {
            var rawL2 = db.list(select(TABLE, SAFE_COLUMNS)
                    .where(field("parentid").in(l1Ids)).and(field("typeid").eq(0)).and(field("id").gt(1))
                    .orderBy(field("id").desc()).limit(MAX_LEVEL2 + 1));
            for (var r : rawL2) {
                long id = asLong(r.get("id"));
                if (id <= 1 || visited.contains(id)) continue;
                if (l2Rows.size() >= MAX_LEVEL2) {
                    l2Truncated = true;
                    break;
                }
                visited.add(id);
                l2Rows.add(r);
            }
        }

        List<Long> allIds = new ArrayList<>(visited);
        LocalDate today = LocalDate.now(BUSINESS_ZONE);
        LocalDate fromDay = today.minusDays(days - 1L);
        LocalDate untilDay = today.plusDays(1L);
        long fromSec = AgentDailyReports.start(fromDay);
        long untilSec = AgentDailyReports.start(untilDay);
        LocalDateTime sinceLocal = fromDay.atStartOfDay();
        LocalDateTime untilLocal = untilDay.atStartOfDay();

        // 常数次批量索引聚合（零 N+1）
        Map<Long, Long> boundById = indexLong(financeMapper.countTotalBoundPlayersByAgent(allIds), "agent_id", "total_bound_players");
        Map<Long, Long> subCountById = indexLong(financeMapper.countDirectSubAgentsByParents(allIds), "agent_id", "direct_sub_agents");
        Map<Long, Long> winCommById = indexLong(financeMapper.sumWindowCommissionByAgents(sinceLocal, untilLocal, allIds), "agent_id", "window_commission_cents");
        Map<Long, Long> lifeCommById = indexLong(financeMapper.sumLifetimeCommissionByAgents(allIds), "agent_id", "lifetime_commission_cents");
        Map<Long, Long> pendingById = indexLong(financeMapper.sumPendingSettlementsByAgents(allIds), "agent_id", "pending_cents");
        Map<Long, Map<String, Object>> orderStatsById = new HashMap<>();
        for (var r : safeList(financeMapper.aggregateAgentOrderStats(fromSec, untilSec, sinceLocal, untilLocal, allIds))) {
            long aid = asLong(r.get("agent_id"));
            if (aid > 0) orderStatsById.put(aid, r);
        }

        Map<Long, Map<String, Object>> allRowsById = new HashMap<>();
        allRowsById.put(rootId, rootRow);
        for (var r : l1Rows) allRowsById.put(asLong(r.get("id")), r);
        for (var r : l2Rows) allRowsById.put(asLong(r.get("id")), r);

        Map<Long, NodeMetrics> metricsById = new HashMap<>();
        for (Long id : allIds) {
            var row = allRowsById.get(id);
            var ord = orderStatsById.get(id);
            long available = computeAvailableCommissionCents(
                    asLong(row.get("commission_cardA")),
                    asLong(row.get("commission_cardB")),
                    asLong(row.get("commission_cardC")),
                    lifeCommById.getOrDefault(id, 0L),
                    asLong(row.get("settled_commission_cents")));
            metricsById.put(id, new NodeMetrics(
                    boundById.getOrDefault(id, 0L),
                    ord == null ? 0L : asLong(ord.get("order_count")),
                    ord == null ? BigDecimal.ZERO : toBigDecimal(ord.get("paid_gmv")),
                    ord == null ? 0L : asLong(ord.get("unique_payers")),
                    winCommById.getOrDefault(id, 0L),
                    pendingById.getOrDefault(id, 0L),
                    available,
                    subCountById.getOrDefault(id, 0L)));
        }

        Map<String, Object> parentBreadcrumb = null;
        if (includeParentBreadcrumb) {
            long parentId = asLong(rootRow.get("parentid"));
            if (parentId > 1 && parentId != rootId) {
                var pRows = db.list(select(TABLE, "id", "username", "status")
                        .where(field("id").eq(parentId)).and(field("typeid").eq(0)));
                if (!pRows.isEmpty()) {
                    var pr = pRows.getFirst();
                    parentBreadcrumb = Map.of(
                            "id", asLong(pr.get("id")),
                            "username", Objects.toString(pr.get("username"), ""),
                            "status", (int) asLong(pr.get("status")));
                }
            }
        }

        Map<String, Object> rootNode = assembleTree(rootRow, l1Rows, l2Rows, metricsById);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("windowDays", days);
        out.put("from", fromDay.toString());
        out.put("to", today.toString());
        out.put("level1Count", l1Rows.size());
        out.put("level2Count", l2Rows.size());
        out.put("level1Total", subCountById.getOrDefault(rootId, 0L));
        out.put("level1Truncated", l1Truncated);
        out.put("level2Truncated", l2Truncated);
        if (parentBreadcrumb != null) out.put("parent", parentBreadcrumb);
        out.put("root", rootNode);
        return out;
    }

    void writeTreeCsv(OutputStream out, Map<String, Object> tree) throws IOException {
        CsvExport.writeRow(out, "层级", "代理编号", "代理账号", "绑定玩家UID", "上级代理ID", "账号状态",
                "房卡库存", "购卡折扣(%)", "直属下级代理数", "直属绑定玩家", "区间直属订单数", "区间直属GMV(元)",
                "区间分佣(元)", "待批冻结(元)", "可结算余额(元)", "伞下加载代理数", "伞下总玩家", "伞下总GMV(元)", "登记时间");
        @SuppressWarnings("unchecked")
        Map<String, Object> root = (Map<String, Object>) tree.get("root");
        if (root != null) {
            writeNodeCsv(out, root);
        }
    }

    private void writeNodeCsv(OutputStream out, Map<String, Object> node) throws IOException {
        int depth = (int) asLong(node.get("depth"));
        String depthLabel = depth == 0 ? "根代理(L0)" : (depth == 1 ? "直属下级(L1)" : "二级下级(L2)");
        int st = (int) asLong(node.get("status"));
        String stLabel = st == 1 ? "正常" : (st == 0 ? "待审核" : "已停用");
        @SuppressWarnings("unchecked")
        Map<String, Object> self = (Map<String, Object>) node.get("self");
        @SuppressWarnings("unchecked")
        Map<String, Object> sub = (Map<String, Object>) node.get("subtree");
        CsvExport.writeRow(out,
                depthLabel,
                node.get("id"),
                node.get("username"),
                node.get("uid"),
                node.get("parentId"),
                stLabel,
                node.get("cardCount"),
                node.get("discount"),
                node.get("directSubAgents"),
                self.get("boundPlayers"),
                self.get("paidOrders"),
                self.get("paidGmv"),
                BigDecimal.valueOf(asLong(self.get("windowCommissionCents")), 2).toPlainString(),
                BigDecimal.valueOf(asLong(self.get("pendingSettlementCents")), 2).toPlainString(),
                BigDecimal.valueOf(asLong(self.get("availableCommissionCents")), 2).toPlainString(),
                sub.get("descendantAgents"),
                sub.get("boundPlayers"),
                sub.get("paidGmv"),
                node.get("addtime"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> children = (List<Map<String, Object>>) node.get("children");
        if (children != null) {
            for (var child : children) {
                writeNodeCsv(out, child);
            }
        }
    }

    private static Map<Long, Long> indexLong(List<Map<String, Object>> rows, String idCol, String valCol) {
        Map<Long, Long> map = new HashMap<>();
        if (rows == null) return map;
        for (var r : rows) {
            long id = asLong(r.get(idCol));
            if (id > 0) map.put(id, asLong(r.get(valCol)));
        }
        return map;
    }

    private static List<Map<String, Object>> safeList(List<Map<String, Object>> rows) {
        return rows == null ? List.of() : rows;
    }

    private static String formatTime(Object v) {
        if (v == null) return "";
        if (v instanceof LocalDateTime ldt) return TS_FMT.format(ldt);
        if (v instanceof Timestamp ts) return TS_FMT.format(ts.toLocalDateTime());
        if (v instanceof Date d) return TS_FMT.format(Instant.ofEpochMilli(d.getTime()).atZone(BUSINESS_ZONE).toLocalDateTime());
        return v.toString();
    }

    private static long asLong(Object v) {
        if (v instanceof Number n) return n.longValue();
        if (v == null) return 0L;
        try {
            return Long.parseLong(v.toString().strip());
        } catch (NumberFormatException ignored) {
            return 0L;
        }
    }

    private static BigDecimal toBigDecimal(Object v) {
        if (v instanceof BigDecimal bd) return bd;
        if (v instanceof Number n) return BigDecimal.valueOf(n.doubleValue());
        if (v == null) return BigDecimal.ZERO;
        try {
            return new BigDecimal(v.toString().strip());
        } catch (NumberFormatException ignored) {
            return BigDecimal.ZERO;
        }
    }
}
