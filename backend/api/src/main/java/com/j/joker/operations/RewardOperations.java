package com.j.joker.operations;

import com.j.joker.constants.Constants;
import com.j.joker.datasource.FlexStore;
import com.j.joker.mapper.OpsTrendMapper;
import com.mybatisflex.core.query.QueryWrapper;
import com.mybatisflex.core.row.Row;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import static com.j.joker.datasource.FlexStore.field;
import static com.j.joker.datasource.FlexStore.select;
import static org.springframework.http.HttpStatus.*;

/** 积分商城的线下交付记录，以及按活动隔离的奖池报名名单。 */
@RestController
@RequestMapping("/ops/workbench")
public class RewardOperations {
    private static final String EXCHANGE = "t_exchange_history";
    private static final String ENTRY = "joker_award_pool_entry";
    private static final int PAGE = 50;
    private static final String[] EXCHANGE_COLUMNS = {"id","user_id","goods_id","goods_name","exchange_code","time",
            "status","fulfilled_by","fulfilled_at"};
    private final OperationsController access;
    private final FlexStore db;
    @Autowired(required = false)
    private OpsTrendMapper trendMapper;

    public RewardOperations(OperationsController access, FlexStore db) {
        this.access = access;
        this.db = db;
    }

    @ModelAttribute
    void noCache(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
    }

    public record Search(String state, Long uid, String code, Long before, Boolean overdueOnly, Long goodsId) {}
    public record Claim(Long id, String code) {}
    public record Redemption(String id, String uid, String goods, String code, String exchangedAt,
                             Integer status, String operator, String fulfilledAt,
                             Long goodsId, Long pendingHours, boolean overdue24h) {}
    public record ExchangePage(List<Redemption> records, boolean more) {}
    public record Entry(String uid, String appliedAt) {}
    public record Roster(long total, List<Entry> records, boolean more) {}

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private static LocalDateTime rawTime(Row row, String field) {
        Object value = row.get(field);
        if (value == null) return null;
        return value instanceof LocalDateTime local ? local : ((Timestamp) value).toLocalDateTime();
    }

    private static String time(Row row, String field) {
        LocalDateTime local = rawTime(row, field);
        return local == null ? null : DATE.format(local);
    }

    static Long computePendingHours(Integer status, LocalDateTime exchangedAt, LocalDateTime now) {
        if (!Constants.NOT_SEND.equals(status) || exchangedAt == null || now == null) return null;
        return Math.max(0L, Duration.between(exchangedAt, now).toHours());
    }

    static boolean isOverdue24h(Long pendingHours) {
        return pendingHours != null && pendingHours >= 24L;
    }

    static void validateAnalyticsDays(int days) {
        if (!Set.of(7, 30).contains(days)) {
            throw new ResponseStatusException(BAD_REQUEST, "分析周期仅支持 7 天或 30 天");
        }
    }

    private static Redemption redemption(Row row) {
        Integer status = row.getInt("status");
        LocalDateTime exchanged = rawTime(row, "time");
        Long pendingHours = computePendingHours(status, exchanged, LocalDateTime.now(AgentDailyReports.BUSINESS_ZONE));
        Long goodsId = row.get("goods_id") instanceof Number n && n.longValue() > 0 ? n.longValue() : null;
        return new Redemption(row.getString("id"), row.getString("user_id"), row.getString("goods_name"),
                row.getString("exchange_code"), exchanged == null ? null : DATE.format(exchanged), status,
                row.getString("fulfilled_by"), time(row, "fulfilled_at"),
                goodsId, pendingHours, isOverdue24h(pendingHours));
    }

    // 查询使用 POST，避免把玩家的兑换码写进反向代理访问日志。
    @PostMapping(value="/redemptions/search", headers="X-Joker-Ops=1", consumes="application/json")
    public ExchangePage redemptions(HttpServletRequest req, @RequestBody Search search) {
        var permissions = access.session(req).permissions();
        if (!permissions.contains("content") && !permissions.contains("fulfill")) throw new ResponseStatusException(FORBIDDEN);
        String state = search.state() == null ? "all" : search.state();
        var q = select(EXCHANGE, EXCHANGE_COLUMNS);
        if (Boolean.TRUE.equals(search.overdueOnly())) {
            LocalDateTime cutoff24h = LocalDateTime.now(AgentDailyReports.BUSINESS_ZONE).minusHours(24);
            q.where(field("status").eq(Constants.NOT_SEND))
             .and(field("time").isNotNull()).and(field("time").le(cutoff24h));
        } else {
            switch (state) {
                case "pending" -> q.where(field("status").eq(Constants.NOT_SEND));
                case "delivered" -> q.where(field("status").in(Constants.NOT_CONFIRMED, Constants.CONFIRMED));
                case "unknown" -> q.where(field("status").isNull().or(field("status").notIn(0, 1, 2)));
                case "all" -> { }
                default -> throw new ResponseStatusException(BAD_REQUEST, "兑换状态无效");
            }
        }
        if (search.uid() != null) q.and(field("user_id").eq(positive(search.uid())));
        if (search.goodsId() != null) q.and(field("goods_id").eq(positive(search.goodsId())));
        if (search.before() != null) q.and(field("id").lt(positive(search.before())));
        if (search.code() != null) q.and(field("exchange_code").eq(code(search.code())));
        var rows = db.rows(q.orderBy(field("id").desc()).limit(PAGE + 1));
        return new ExchangePage(rows.stream().limit(PAGE).map(RewardOperations::redemption).toList(), rows.size() > PAGE);
    }

    @Transactional
    @PostMapping(value="/redemptions/fulfill", headers="X-Joker-Ops=1", consumes="application/json")
    public Redemption fulfill(HttpServletRequest req, @RequestBody Claim claim) {
        String who = access.permit(req, "fulfill");
        if ((claim.id() == null) == (claim.code() == null)) {
            throw new ResponseStatusException(BAD_REQUEST, "请选择一个兑换记录或兑换码");
        }
        var key = claim.id() != null ? field("id").eq(positive(claim.id())) : field("exchange_code").eq(code(claim.code()));
        var rows = db.rows(select(EXCHANGE, EXCHANGE_COLUMNS).where(key).orderBy(field("id").asc()).limit(2).forUpdate());
        if (rows.isEmpty()) throw new ResponseStatusException(NOT_FOUND, "未找到兑换记录");
        if (rows.size() > 1) throw new ResponseStatusException(CONFLICT, "历史兑换码重复，请核对玩家和记录编号");
        var row = rows.getFirst();
        Integer status = row.getInt("status");
        if (Constants.NOT_CONFIRMED.equals(status) || Constants.CONFIRMED.equals(status)) return redemption(row);
        if (!Constants.NOT_SEND.equals(status)) throw new ResponseStatusException(CONFLICT, "历史发放状态不明，请先核实");
        long id = row.getLong("id");
        var update = Row.of("status", Constants.NOT_CONFIRMED).set("fulfilled_by", who)
                .set("fulfilled_at", LocalDateTime.now(AgentDailyReports.BUSINESS_ZONE));
        db.update(EXCHANGE, update, field("id").eq(id));
        access.audit(who, "积分兑换核销", Long.toString(id), "玩家 UID " + row.getString("user_id"));
        return redemption(db.one(select(EXCHANGE, EXCHANGE_COLUMNS).where(field("id").eq(id))));
    }

    private static long positive(long n) {
        if (n <= 0) throw new ResponseStatusException(BAD_REQUEST, "编号必须为正整数");
        return n;
    }

    private static String code(String code) {
        var value = code.strip();
        if (value.isEmpty() || value.length() > 255) throw new ResponseStatusException(BAD_REQUEST, "兑换码无效");
        return value;
    }

    private void checkPool(HttpServletRequest req, long pool) {
        access.permit(req, "content");
        if (db.rows(select("joker_award_pool","id").where(field("id").eq(positive(pool)))).isEmpty()) {
            throw new ResponseStatusException(NOT_FOUND, "奖池活动不存在");
        }
    }

    private QueryWrapper entries(long pool, Long uid, Long after) {
        var q = select(ENTRY, "uid", "applied_at").where(field("pool_id").eq(pool));
        if (uid != null) q.and(field("uid").eq(positive(uid)));
        if (after != null) q.and(field("uid").gt(positive(after)));
        return q;
    }

    @Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
    @GetMapping("/pools/{pool}/entries")
    public Roster roster(HttpServletRequest req, @PathVariable long pool, @RequestParam(required=false) Long uid,
                         @RequestParam(required=false) Long after) {
        checkPool(req, pool);
        long total = db.count(entries(pool, null, null));
        var rows = db.rows(entries(pool, uid, after).orderBy(field("uid").asc()).limit(PAGE + 1));
        var records = rows.stream().limit(PAGE).map(r -> new Entry(r.getString("uid"), time(r, "applied_at"))).toList();
        return new Roster(total, records, rows.size() > PAGE);
    }

    // 单次一致性快照中按复合主键分批输出，统一经 CsvExport 写入 UTF-8 BOM 与空值安全转义。
    @Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
    @GetMapping("/pools/{pool}/entries.csv")
    public void export(HttpServletRequest req, HttpServletResponse res, @PathVariable long pool,
                       @RequestParam(required=false) Long uid) throws IOException {
        checkPool(req, pool);
        if (uid != null) positive(uid);
        res.setHeader("X-Export-Limit", "10000");
        if (db.count(entries(pool, uid, null)) > 10_000) res.setHeader("X-Export-Truncated", "true");
        var out = CsvExport.begin(res, "pool-" + pool + "-entries.csv");
        CsvExport.writeRow(out, "活动编号", "玩家UID", "报名时间");
        Long after = null;
        int exported = 0;
        while (exported < 10_000) {
            var rows = db.rows(entries(pool, uid, after).orderBy(field("uid").asc()).limit(500));
            if (rows.isEmpty()) break;
            for (var row : rows) {
                if (exported >= 10_000) break;
                after = row.getLong("uid");
                CsvExport.writeRow(out, pool, after, time(row, "applied_at"));
                exported++;
            }
            if (rows.size() < 500) break;
        }
        access.auditNewTx(access.session(req).username(), "导出奖池报名名单", String.valueOf(pool),
                "uid=" + (uid == null ? "全部" : uid) + " · 条数=" + exported);
    }

    /** 积分商城核销时效 SLA 与商品/经办人兑换分析（7/30 日，纯零新表有界查询）。 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    @GetMapping("/redemptions/analytics")
    public Map<String, Object> redemptionAnalytics(HttpServletRequest req,
                                                   @RequestParam(defaultValue = "7") int days) {
        var permissions = access.session(req).permissions();
        if (!permissions.contains("content") && !permissions.contains("fulfill")) {
            throw new ResponseStatusException(FORBIDDEN);
        }
        return buildRedemptionAnalytics(days);
    }

    /** 导出积分商城商品兑换与待发积压分析 CSV。 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    @GetMapping("/redemptions/analytics.csv")
    public void exportRedemptionAnalytics(HttpServletRequest req, HttpServletResponse res,
                                          @RequestParam(defaultValue = "7") int days) throws IOException {
        var permissions = access.session(req).permissions();
        if (!permissions.contains("content") && !permissions.contains("fulfill")) {
            throw new ResponseStatusException(FORBIDDEN);
        }
        Map<String, Object> data = buildRedemptionAnalytics(days);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> byGoods = (List<Map<String, Object>>) data.getOrDefault("byGoods", List.of());
        var out = CsvExport.begin(res, "redemption-analytics-" + days + "d.csv");
        CsvExport.writeRow(out, "商品编号", "商品名称", "上架状态", "单价积分", "区间兑换笔数",
                "区间消耗积分", "区间已核销", "当前待发放", "超24h积压", "平均核销耗时(小时)");
        for (var r : byGoods) {
            String stLabel = "1".equals(Objects.toString(r.get("goodsStatus"), "")) ? "上架" : "下架/历史";
            CsvExport.writeRow(out,
                    r.get("goodsId"), r.get("goodsName"), stLabel, r.get("unitPrice"),
                    r.get("windowCount"), r.get("windowPointsSpent"), r.get("fulfilledCount"),
                    r.get("pendingCount"), r.get("pendingOver24h"),
                    r.get("avgFulfillHours") == null ? "" : r.get("avgFulfillHours"));
        }
        access.auditNewTx(access.session(req).username(), "导出积分兑换分析", days + "d",
                "商品数=" + byGoods.size());
    }

    private Map<String, Object> buildRedemptionAnalytics(int days) {
        validateAnalyticsDays(days);
        LocalDateTime now = LocalDateTime.now(AgentDailyReports.BUSINESS_ZONE);
        LocalDateTime cutoff24h = now.minusHours(24);
        LocalDateTime cutoff72h = now.minusHours(72);
        LocalDateTime sinceLocal = now.toLocalDate().minusDays(days - 1L).atStartOfDay();
        LocalDateTime todayLocal = now.toLocalDate().atStartOfDay();

        Map<String, Object> pendRow = trendMapper == null ? Map.of() : Objects.requireNonNullElse(
                trendMapper.redemptionPendingSummary(cutoff24h, cutoff72h), Map.of());
        Map<String, Object> winRow = trendMapper == null ? Map.of() : Objects.requireNonNullElse(
                trendMapper.redemptionWindowSummary(sinceLocal, todayLocal), Map.of());
        List<Map<String, Object>> pendGoods = trendMapper == null ? List.of() : Objects.requireNonNullElse(
                trendMapper.redemptionPendingByGoods(cutoff24h), List.of());
        List<Map<String, Object>> winGoods = trendMapper == null ? List.of() : Objects.requireNonNullElse(
                trendMapper.redemptionWindowByGoods(sinceLocal), List.of());
        List<Map<String, Object>> opsRows = trendMapper == null ? List.of() : Objects.requireNonNullElse(
                trendMapper.redemptionWindowByOperator(sinceLocal), List.of());

        long pendingTotal = asLong(pendRow.get("pending_total"));
        long pendingOver24h = asLong(pendRow.get("pending_over_24h"));
        long pendingOver72h = asLong(pendRow.get("pending_over_72h"));
        LocalDateTime oldest = toLocalDateTime(pendRow.get("oldest_pending_at"));
        Long oldestHours = oldest == null ? null : Math.max(0L, Duration.between(oldest, now).toHours());

        long fulfilledWithin24h = asLong(winRow.get("fulfilled_within_24h"));
        long fulfilledWithTime = asLong(winRow.get("fulfilled_with_time"));
        Double within24hRate = fulfilledWithTime > 0
                ? BigDecimal.valueOf(fulfilledWithin24h * 100.0 / fulfilledWithTime).setScale(1, RoundingMode.HALF_UP).doubleValue()
                : null;

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("pendingTotal", pendingTotal);
        summary.put("pendingOver24h", pendingOver24h);
        summary.put("pendingOver72h", pendingOver72h);
        summary.put("oldestPendingAt", oldest == null ? "" : DATE.format(oldest));
        summary.put("oldestPendingHours", oldestHours);
        summary.put("windowTotal", asLong(winRow.get("window_total")));
        summary.put("windowUniqueUsers", asLong(winRow.get("window_unique_users")));
        summary.put("windowPointsSpent", asLong(winRow.get("window_points_spent")));
        summary.put("windowFulfilled", asLong(winRow.get("window_fulfilled")));
        summary.put("todayFulfilled", asLong(winRow.get("today_fulfilled")));
        summary.put("avgFulfillHours", winRow.get("avg_fulfill_hours"));
        summary.put("within24hRate", within24hRate);

        // 合并待发积压与窗口兑换商品维度
        Map<Long, Map<String, Object>> pendingByGid = new HashMap<>();
        for (var p : pendGoods) {
            pendingByGid.put(asLong(p.get("goods_id")), p);
        }
        Map<Long, Map<String, Object>> mergedGoods = new LinkedHashMap<>();
        for (var g : winGoods) {
            long gid = asLong(g.get("goods_id"));
            var p = pendingByGid.remove(gid);
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("goodsId", gid);
            item.put("goodsName", Objects.toString(g.get("goods_name"), "未登记商品"));
            item.put("unitPrice", asLong(g.get("unit_price")));
            item.put("goodsStatus", Objects.toString(g.get("goods_status"), ""));
            item.put("windowCount", asLong(g.get("window_count")));
            item.put("windowPointsSpent", asLong(g.get("window_points_spent")));
            item.put("fulfilledCount", asLong(g.get("fulfilled_count")));
            item.put("pendingCount", p == null ? 0L : asLong(p.get("pending_count")));
            item.put("pendingOver24h", p == null ? 0L : asLong(p.get("pending_over_24h")));
            item.put("avgFulfillHours", g.get("avg_fulfill_hours"));
            mergedGoods.put(gid, item);
        }
        for (var entry : pendingByGid.entrySet()) {
            long gid = entry.getKey();
            var p = entry.getValue();
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("goodsId", gid);
            item.put("goodsName", Objects.toString(p.get("goods_name"), "未登记商品"));
            item.put("unitPrice", 0L);
            item.put("goodsStatus", "");
            item.put("windowCount", 0L);
            item.put("windowPointsSpent", 0L);
            item.put("fulfilledCount", 0L);
            item.put("pendingCount", asLong(p.get("pending_count")));
            item.put("pendingOver24h", asLong(p.get("pending_over_24h")));
            item.put("avgFulfillHours", null);
            mergedGoods.put(gid, item);
        }
        List<Map<String, Object>> goodsList = new ArrayList<>(mergedGoods.values());
        goodsList.sort(Comparator
                .comparingLong((Map<String, Object> m) -> asLong(m.get("pendingOver24h"))).reversed()
                .thenComparing(Comparator.comparingLong((Map<String, Object> m) -> asLong(m.get("windowCount"))).reversed())
                .thenComparing(Comparator.comparingLong((Map<String, Object> m) -> asLong(m.get("pendingCount"))).reversed()));

        List<Map<String, Object>> operators = new ArrayList<>();
        for (var op : opsRows) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("operatorName", Objects.toString(op.get("operator_name"), "未知经办人"));
            row.put("fulfilledCount", asLong(op.get("fulfilled_count")));
            row.put("within24hCount", asLong(op.get("within_24h_count")));
            row.put("avgFulfillHours", op.get("avg_fulfill_hours"));
            operators.add(row);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("days", days);
        out.put("summary", summary);
        out.put("byGoods", goodsList);
        out.put("byOperator", operators);
        return out;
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

    private static LocalDateTime toLocalDateTime(Object v) {
        if (v == null) return null;
        if (v instanceof LocalDateTime ldt) return ldt;
        if (v instanceof Timestamp ts) return ts.toLocalDateTime();
        return null;
    }

    /** 导出积分商城兑换与核销台账 CSV（按记录 ID 倒序分批输出，不含查询串兑换码以避免泄露至代理日志）。 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    @GetMapping("/redemptions.csv")
    public void exportRedemptions(HttpServletRequest req, HttpServletResponse res,
                                  @RequestParam(defaultValue = "all") String state,
                                  @RequestParam(required = false) Long uid,
                                  @RequestParam(defaultValue = "false") boolean overdueOnly,
                                  @RequestParam(required = false) Long goodsId) throws IOException {
        var permissions = access.session(req).permissions();
        if (!permissions.contains("content") && !permissions.contains("fulfill")) {
            throw new ResponseStatusException(FORBIDDEN);
        }
        if (!java.util.Set.of("pending", "delivered", "unknown", "all").contains(state)) {
            throw new ResponseStatusException(BAD_REQUEST, "兑换状态无效");
        }
        if (uid != null) positive(uid);
        if (goodsId != null) positive(goodsId);
        LocalDateTime cutoff24h = LocalDateTime.now(AgentDailyReports.BUSINESS_ZONE).minusHours(24);
        var countQ = select(EXCHANGE, "id");
        if (overdueOnly) {
            countQ.where(field("status").eq(Constants.NOT_SEND))
                  .and(field("time").isNotNull()).and(field("time").le(cutoff24h));
        } else {
            switch (state) {
                case "pending" -> countQ.where(field("status").eq(Constants.NOT_SEND));
                case "delivered" -> countQ.where(field("status").in(Constants.NOT_CONFIRMED, Constants.CONFIRMED));
                case "unknown" -> countQ.where(field("status").isNull().or(field("status").notIn(0, 1, 2)));
                case "all" -> { }
                default -> throw new ResponseStatusException(BAD_REQUEST, "兑换状态无效");
            }
        }
        if (uid != null) countQ.and(field("user_id").eq(uid));
        if (goodsId != null) countQ.and(field("goods_id").eq(goodsId));
        res.setHeader("X-Export-Limit", "10000");
        if (db.count(countQ) > 10_000) res.setHeader("X-Export-Truncated", "true");
        var out = CsvExport.begin(res, "redemptions-" + (overdueOnly ? "overdue24h" : state) + ".csv");
        CsvExport.writeRow(out, "记录编号", "玩家UID", "兑换商品", "兑换码", "兑换时间", "核销状态", "待发等待(小时)", "核销经办人", "核销时间");
        Long before = null;
        int exported = 0;
        while (exported < 10_000) {
            var q = select(EXCHANGE, EXCHANGE_COLUMNS);
            if (overdueOnly) {
                q.where(field("status").eq(Constants.NOT_SEND))
                 .and(field("time").isNotNull()).and(field("time").le(cutoff24h));
            } else {
                switch (state) {
                    case "pending" -> q.where(field("status").eq(Constants.NOT_SEND));
                    case "delivered" -> q.where(field("status").in(Constants.NOT_CONFIRMED, Constants.CONFIRMED));
                    case "unknown" -> q.where(field("status").isNull().or(field("status").notIn(0, 1, 2)));
                    case "all" -> { }
                    default -> throw new ResponseStatusException(BAD_REQUEST, "兑换状态无效");
                }
            }
            if (uid != null) q.and(field("user_id").eq(uid));
            if (goodsId != null) q.and(field("goods_id").eq(goodsId));
            if (before != null) q.and(field("id").lt(before));
            var rows = db.rows(q.orderBy(field("id").desc()).limit(500));
            if (rows.isEmpty()) break;
            for (var row : rows) {
                before = row.getLong("id");
                Redemption r = redemption(row);
                String statusLabel = switch (r.status() == null ? -1 : r.status()) {
                    case 0 -> "待核销";
                    case 1 -> "已发放(待确认)";
                    case 2 -> "已完成";
                    default -> "状态未知";
                };
                CsvExport.writeRow(out, r.id(), r.uid(), r.goods(), r.code(), r.exchangedAt(),
                        statusLabel, r.pendingHours() == null ? "" : r.pendingHours(), r.operator(), r.fulfilledAt());
                exported++;
                if (exported >= 10_000) break;
            }
            if (rows.size() < 500) break;
        }
        access.auditNewTx(access.session(req).username(), "导出积分兑换台账", overdueOnly ? "overdue24h" : state,
                "uid=" + (uid == null ? "全部" : uid)
                        + (goodsId != null ? (" · goods=" + goodsId) : "")
                        + " · 条数=" + exported);
    }
}
