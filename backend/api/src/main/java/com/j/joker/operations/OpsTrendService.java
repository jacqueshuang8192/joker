package com.j.joker.operations;

import static com.j.joker.operations.AgentDailyReports.BUSINESS_ZONE;
import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.FORBIDDEN;

import com.j.joker.mapper.FinanceMapper;
import com.j.joker.mapper.OpsTrendMapper;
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
 * 运营全景多日趋势服务（7/14/30 日，纯零新表按岗位权限动态裁剪字段）：
 * - orders/ledger: 实收金额、已付订单数、日去重付费人数（及全周期去重付费人数）
 * - players: 每日新增注册
 * - rooms/clubs: 牛牛完局数、百人场真实完局数
 * - tickets: 新增工单、办结工单
 */
@Component
class OpsTrendService {
    private static final Set<Integer> ALLOWED_DAYS = Set.of(7, 14, 30);

    record Scopes(boolean revenue, boolean players, boolean activity, boolean tickets) {
        boolean any() {
            return revenue || players || activity || tickets;
        }
    }

    private final OpsTrendMapper trendMapper;
    private final FinanceMapper financeMapper;

    OpsTrendService(OpsTrendMapper trendMapper, FinanceMapper financeMapper) {
        this.trendMapper = trendMapper;
        this.financeMapper = financeMapper;
    }

    static void validateDays(int days) {
        if (!ALLOWED_DAYS.contains(days)) {
            throw new ResponseStatusException(BAD_REQUEST, "趋势周期仅支持 7、14 或 30 天");
        }
    }

    static Scopes resolveScopes(Set<String> perms) {
        Set<String> safe = perms == null ? Set.of() : perms;
        return new Scopes(
                safe.contains("orders") || safe.contains("ledger"),
                safe.contains("players"),
                safe.contains("rooms") || safe.contains("clubs"),
                safe.contains("tickets")
        );
    }

    static Double computeDeltaPct(BigDecimal current, BigDecimal previous) {
        if (current == null || previous == null || previous.signum() == 0) return null;
        return current.subtract(previous)
                .multiply(BigDecimal.valueOf(100))
                .divide(previous.abs(), 1, RoundingMode.HALF_UP)
                .doubleValue();
    }

    static List<LocalDate> buildDateAxis(LocalDate fromDay, int days) {
        List<LocalDate> axis = new ArrayList<>(days);
        for (int i = 0; i < days; i++) {
            axis.add(fromDay.plusDays(i));
        }
        return axis;
    }

    Map<String, Object> queryTrends(int days, Set<String> permissions) {
        validateDays(days);
        Scopes scopes = resolveScopes(permissions);
        if (!scopes.any()) {
            throw new ResponseStatusException(FORBIDDEN, "当前账号无可见经营趋势指标权限");
        }

        LocalDate today = LocalDate.now(BUSINESS_ZONE);
        LocalDate fromDay = today.minusDays(days - 1L);
        LocalDate untilDay = today.plusDays(1L);
        long fromSec = AgentDailyReports.start(fromDay);
        long untilSec = AgentDailyReports.start(untilDay);
        long fromMs = fromSec * 1000L;
        long untilMs = untilSec * 1000L;
        LocalDateTime sinceLocal = fromDay.atStartOfDay();
        LocalDateTime untilLocal = untilDay.atStartOfDay();

        List<LocalDate> axis = buildDateAxis(fromDay, days);
        Map<String, Map<String, Object>> revByDay = new HashMap<>();
        long periodUniquePayers = 0L;
        if (scopes.revenue()) {
            for (var r : safeList(trendMapper.dailyRevenue(fromSec, untilSec))) {
                int off = (int) asLong(r.get("day_offset"));
                if (off >= 0 && off < days) {
                    revByDay.put(fromDay.plusDays(off).toString(), r);
                }
            }
            Map<String, Object> totals = financeMapper.summarizeRevenueTotals(fromSec, untilSec);
            if (totals != null) {
                periodUniquePayers = asLong(totals.get("unique_payers"));
            }
        }

        Map<String, Long> newUsersByDay = new HashMap<>();
        if (scopes.players()) {
            for (var r : safeList(trendMapper.dailyNewUsers(sinceLocal, untilLocal))) {
                String d = Objects.toString(r.get("day"), "");
                if (!d.isEmpty()) newUsersByDay.put(d, asLong(r.get("new_users")));
            }
        }

        Map<String, Long> douniuByDay = new HashMap<>();
        Map<String, Long> hundredByDay = new HashMap<>();
        if (scopes.activity()) {
            for (var r : safeList(trendMapper.dailyDouniuRounds(sinceLocal, untilLocal))) {
                String d = Objects.toString(r.get("day"), "");
                if (!d.isEmpty()) douniuByDay.put(d, asLong(r.get("douniu_rounds")));
            }
            for (var r : safeList(trendMapper.dailyHundredRounds(fromSec, fromMs, untilMs))) {
                int off = (int) asLong(r.get("day_offset"));
                if (off >= 0 && off < days) {
                    hundredByDay.put(fromDay.plusDays(off).toString(), asLong(r.get("hundred_rounds")));
                }
            }
        }

        Map<String, Long> newCasesByDay = new HashMap<>();
        Map<String, Long> resolvedCasesByDay = new HashMap<>();
        if (scopes.tickets()) {
            for (var r : safeList(trendMapper.dailyNewCases(fromSec, untilSec))) {
                int off = (int) asLong(r.get("day_offset"));
                if (off >= 0 && off < days) {
                    newCasesByDay.put(fromDay.plusDays(off).toString(), asLong(r.get("new_cases")));
                }
            }
            for (var r : safeList(trendMapper.dailyResolvedCases(sinceLocal, untilLocal))) {
                String d = Objects.toString(r.get("day"), "");
                if (!d.isEmpty()) resolvedCasesByDay.put(d, asLong(r.get("resolved_cases")));
            }
        }

        List<String> enabledMetrics = new ArrayList<>();
        if (scopes.revenue()) {
            enabledMetrics.add("paid_amount_yuan");
            enabledMetrics.add("paid_orders");
            enabledMetrics.add("unique_payers");
        }
        if (scopes.players()) {
            enabledMetrics.add("new_users");
        }
        if (scopes.activity()) {
            enabledMetrics.add("douniu_rounds");
            enabledMetrics.add("hundred_rounds");
        }
        if (scopes.tickets()) {
            enabledMetrics.add("new_cases");
            enabledMetrics.add("resolved_cases");
        }

        List<Map<String, Object>> series = new ArrayList<>(days);
        for (LocalDate day : axis) {
            String key = day.toString();
            Map<String, Object> point = new LinkedHashMap<>();
            point.put("day", key);
            if (scopes.revenue()) {
                var r = revByDay.get(key);
                BigDecimal amount = r == null ? BigDecimal.ZERO.setScale(2)
                        : toBigDecimal(r.get("paid_amount")).setScale(2, RoundingMode.HALF_UP);
                point.put("paid_amount_yuan", amount.toPlainString());
                point.put("paid_orders", r == null ? 0L : asLong(r.get("paid_orders")));
                point.put("unique_payers", r == null ? 0L : asLong(r.get("unique_payers")));
            }
            if (scopes.players()) {
                point.put("new_users", newUsersByDay.getOrDefault(key, 0L));
            }
            if (scopes.activity()) {
                point.put("douniu_rounds", douniuByDay.getOrDefault(key, 0L));
                point.put("hundred_rounds", hundredByDay.getOrDefault(key, 0L));
            }
            if (scopes.tickets()) {
                point.put("new_cases", newCasesByDay.getOrDefault(key, 0L));
                point.put("resolved_cases", resolvedCasesByDay.getOrDefault(key, 0L));
            }
            series.add(point);
        }

        Map<String, Object> summary = new LinkedHashMap<>();
        for (String metric : enabledMetrics) {
            boolean decimal = "paid_amount_yuan".equals(metric);
            Map<String, Object> stats = summarizeMetric(series, metric, decimal);
            if ("unique_payers".equals(metric)) {
                stats.put("periodUnique", periodUniquePayers);
            }
            summary.put(metric, stats);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("days", days);
        out.put("from", fromDay.toString());
        out.put("to", today.toString());
        out.put("timezone", BUSINESS_ZONE.getId());
        out.put("enabledMetrics", enabledMetrics);
        out.put("series", series);
        out.put("summary", summary);
        return out;
    }

    static Map<String, Object> summarizeMetric(List<Map<String, Object>> series, String metric, boolean decimal) {
        BigDecimal total = BigDecimal.ZERO;
        BigDecimal peak = BigDecimal.valueOf(-1);
        String peakDay = "";
        int n = series.size();
        for (var point : series) {
            BigDecimal val = toBigDecimal(point.get(metric));
            total = total.add(val);
            if (val.compareTo(peak) > 0) {
                peak = val;
                peakDay = Objects.toString(point.get("day"), "");
            }
        }
        if (peak.signum() < 0) peak = BigDecimal.ZERO;
        BigDecimal avg = n > 0
                ? total.divide(BigDecimal.valueOf(n), decimal ? 2 : 1, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;
        BigDecimal todayVal = n >= 1 ? toBigDecimal(series.get(n - 1).get(metric)) : BigDecimal.ZERO;
        BigDecimal yesterdayVal = n >= 2 ? toBigDecimal(series.get(n - 2).get(metric)) : BigDecimal.ZERO;

        Map<String, Object> m = new LinkedHashMap<>();
        if (decimal) {
            m.put("total", total.setScale(2, RoundingMode.HALF_UP).toPlainString());
            m.put("avg", avg.setScale(2, RoundingMode.HALF_UP).toPlainString());
            m.put("peakValue", peak.setScale(2, RoundingMode.HALF_UP).toPlainString());
            m.put("todayValue", todayVal.setScale(2, RoundingMode.HALF_UP).toPlainString());
            m.put("yesterdayValue", yesterdayVal.setScale(2, RoundingMode.HALF_UP).toPlainString());
        } else {
            m.put("total", total.longValue());
            m.put("avg", avg.doubleValue());
            m.put("peakValue", peak.longValue());
            m.put("todayValue", todayVal.longValue());
            m.put("yesterdayValue", yesterdayVal.longValue());
        }
        m.put("peakDay", peakDay);
        m.put("deltaPct", computeDeltaPct(todayVal, yesterdayVal));
        return m;
    }

    void writeCsv(OutputStream out, Map<String, Object> data) throws IOException {
        @SuppressWarnings("unchecked")
        List<String> enabled = (List<String>) data.getOrDefault("enabledMetrics", List.of());
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> series = (List<Map<String, Object>>) data.getOrDefault("series", List.of());

        List<Object> header = new ArrayList<>();
        header.add("营业日(北京时间)");
        for (String m : enabled) {
            header.add(metricLabel(m));
        }
        CsvExport.writeRow(out, header.toArray());

        for (var pt : series) {
            List<Object> row = new ArrayList<>();
            row.add(pt.get("day"));
            for (String m : enabled) {
                row.add(pt.get(m));
            }
            CsvExport.writeRow(out, row.toArray());
        }
    }

    private static String metricLabel(String key) {
        return switch (key) {
            case "paid_amount_yuan" -> "实收金额(元)";
            case "paid_orders" -> "已付订单数";
            case "unique_payers" -> "日去重付费人数";
            case "new_users" -> "新增注册玩家";
            case "douniu_rounds" -> "牛牛完局数";
            case "hundred_rounds" -> "百人场完局数";
            case "new_cases" -> "新增工单数";
            case "resolved_cases" -> "办结工单数";
            default -> key;
        };
    }

    private static List<Map<String, Object>> safeList(List<Map<String, Object>> rows) {
        return rows == null ? List.of() : rows;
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
