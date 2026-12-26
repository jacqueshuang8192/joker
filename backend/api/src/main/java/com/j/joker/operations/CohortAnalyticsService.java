package com.j.joker.operations;

import static com.j.joker.operations.AgentDailyReports.BUSINESS_ZONE;
import static org.springframework.http.HttpStatus.BAD_REQUEST;

import com.j.joker.mapper.CohortAnalyticsMapper;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * 玩家注册队列滚存留存、付费转化与累计 LTV 分析服务（纯零新表）。
 * 当 canRevenue == false（如 support 岗位）时，严禁查询 ims_tporders，且响应与 CSV 不包含任何财务字段。
 */
@Component
class CohortAnalyticsService {
    private static final Set<Integer> ALLOWED_DAYS = Set.of(7, 14, 30);
    private static final Set<String> ALLOWED_CHANNELS = Set.of("all", "agent", "organic");

    private final CohortAnalyticsMapper mapper;

    CohortAnalyticsService(CohortAnalyticsMapper mapper) {
        this.mapper = mapper;
    }

    static String validateParams(int days, String channel, Long agentId) {
        if (!ALLOWED_DAYS.contains(days)) {
            throw new ResponseStatusException(BAD_REQUEST, "留存队列窗口仅支持 7、14 或 30 天");
        }
        String ch = (channel == null || channel.isBlank()) ? "all" : channel.strip();
        if (!ALLOWED_CHANNELS.contains(ch)) {
            throw new ResponseStatusException(BAD_REQUEST, "渠道筛选仅支持 all/agent/organic");
        }
        if (agentId != null && agentId <= 0L) {
            throw new ResponseStatusException(BAD_REQUEST, "代理编号必须为正整数");
        }
        return ch;
    }

    /** 仅当队列已满 horizonDays 天时计算比率，否则返回 null（未满周期）。 */
    static Double maturedRatePct(long count, long base, long ageDays, int horizonDays) {
        if (ageDays < horizonDays) return null;
        if (base <= 0L || count <= 0L) return 0.0;
        return BigDecimal.valueOf(count * 100.0 / base).setScale(1, RoundingMode.HALF_UP).doubleValue();
    }

    /** 仅当队列已满 horizonDays 天时计算累计 LTV（元/人），否则返回 null。 */
    static String maturedLtv(BigDecimal amount, long base, long ageDays, int horizonDays) {
        if (ageDays < horizonDays) return null;
        if (base <= 0L || amount == null || amount.signum() <= 0) return "0.00";
        return amount.divide(BigDecimal.valueOf(base), 2, RoundingMode.HALF_UP).toPlainString();
    }

    Map<String, Object> analyze(int days, String channel, Long agentId, boolean canRevenue) {
        String safeChannel = validateParams(days, channel, agentId);
        LocalDate today = LocalDate.now(BUSINESS_ZONE);
        LocalDate fromDay = today.minusDays(days);
        LocalDate untilDay = today.plusDays(1L);
        LocalDateTime fromLocal = fromDay.atStartOfDay();
        LocalDateTime untilLocal = untilDay.atStartOfDay();
        long fromSec = AgentDailyReports.start(fromDay);
        long untilSec = AgentDailyReports.start(untilDay);

        Map<String, Map<String, Object>> retByDay = new HashMap<>();
        for (var r : safeList(mapper.cohortRetention(fromLocal, untilLocal, safeChannel, agentId))) {
            retByDay.put(Objects.toString(r.get("cohort_day"), ""), r);
        }

        Map<String, Map<String, Object>> revByDay = new HashMap<>();
        if (canRevenue) {
            for (var r : safeList(mapper.cohortRevenue(fromLocal, untilLocal, fromDay.toString(), fromSec, untilSec, safeChannel, agentId))) {
                revByDay.put(Objects.toString(r.get("cohort_day"), ""), r);
            }
        }

        List<Map<String, Object>> rows = new ArrayList<>(days + 1);
        long totUsers = 0L, totAgentUsers = 0L, totOrganicUsers = 0L;
        long r1Base = 0L, r1Hit = 0L, r7Base = 0L, r7Hit = 0L, r30Base = 0L, r30Hit = 0L;
        long totPayers = 0L, totRepeatPayers = 0L, d7PayBase = 0L, d7PayHit = 0L;
        BigDecimal totPaidAmt = BigDecimal.ZERO, d7PaidAmt = BigDecimal.ZERO;

        for (int i = 0; i <= days; i++) {
            LocalDate day = today.minusDays(i);
            String dayStr = day.toString();
            long ageDays = ChronoUnit.DAYS.between(day, today);
            Map<String, Object> ret = retByDay.getOrDefault(dayStr, Map.of());
            long newUsers = asLong(ret.get("new_users"));
            long agentUsers = asLong(ret.get("agent_users"));
            long organicUsers = asLong(ret.get("organic_users"));
            long r1 = asLong(ret.get("r1_cnt"));
            long r3 = asLong(ret.get("r3_cnt"));
            long r7 = asLong(ret.get("r7_cnt"));
            long r14 = asLong(ret.get("r14_cnt"));
            long r30 = asLong(ret.get("r30_cnt"));

            totUsers += newUsers;
            totAgentUsers += agentUsers;
            totOrganicUsers += organicUsers;
            if (ageDays >= 1) { r1Base += newUsers; r1Hit += r1; }
            if (ageDays >= 7) { r7Base += newUsers; r7Hit += r7; }
            if (ageDays >= 30) { r30Base += newUsers; r30Hit += r30; }

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("cohortDay", dayStr);
            row.put("ageDays", ageDays);
            row.put("newUsers", newUsers);
            row.put("agentUsers", agentUsers);
            row.put("organicUsers", organicUsers);
            row.put("r1Pct", maturedRatePct(r1, newUsers, ageDays, 1));
            row.put("r3Pct", maturedRatePct(r3, newUsers, ageDays, 3));
            row.put("r7Pct", maturedRatePct(r7, newUsers, ageDays, 7));
            row.put("r14Pct", maturedRatePct(r14, newUsers, ageDays, 14));
            row.put("r30Pct", maturedRatePct(r30, newUsers, ageDays, 30));

            if (canRevenue) {
                Map<String, Object> rev = revByDay.getOrDefault(dayStr, Map.of());
                long payers = asLong(rev.get("total_payers"));
                long repeatPayers = asLong(rev.get("repeat_payers"));
                long d0P = asLong(rev.get("d0_payers"));
                long d7P = asLong(rev.get("d7_payers"));
                BigDecimal d0Amt = asMoney(rev.get("d0_amt"));
                BigDecimal d7Amt = asMoney(rev.get("d7_amt"));
                BigDecimal d30Amt = asMoney(rev.get("d30_amt"));
                BigDecimal allAmt = asMoney(rev.get("total_amt"));

                totPayers += payers;
                totRepeatPayers += repeatPayers;
                totPaidAmt = totPaidAmt.add(allAmt);
                if (ageDays >= 7) {
                    d7PayBase += newUsers;
                    d7PayHit += d7P;
                    d7PaidAmt = d7PaidAmt.add(d7Amt);
                }

                row.put("payers", payers);
                row.put("repeatPayers", repeatPayers);
                row.put("d0PayRatePct", maturedRatePct(d0P, newUsers, ageDays, 0));
                row.put("d7PayRatePct", maturedRatePct(d7P, newUsers, ageDays, 7));
                row.put("d0Ltv", maturedLtv(d0Amt, newUsers, ageDays, 0));
                row.put("d7Ltv", maturedLtv(d7Amt, newUsers, ageDays, 7));
                row.put("d30Ltv", maturedLtv(d30Amt, newUsers, ageDays, 30));
                row.put("totalPaid", allAmt.toPlainString());
                row.put("arppu", payers > 0 ? allAmt.divide(BigDecimal.valueOf(payers), 2, RoundingMode.HALF_UP).toPlainString() : "0.00");
            }
            rows.add(row);
        }

        // 代理引流 vs 自然注册对比汇总（按已满周期分母统计，与上方队列摘要口径保持一致）
        Map<String, Map<String, Object>> chRet = new HashMap<>();
        for (var r : safeList(mapper.channelRetentionSummary(fromLocal, untilLocal, today.toString()))) {
            chRet.put(Objects.toString(r.get("channel_type"), ""), r);
        }
        Map<String, Map<String, Object>> chRev = new HashMap<>();
        if (canRevenue) {
            for (var r : safeList(mapper.channelRevenueSummary(fromLocal, untilLocal, fromDay.toString(), today.toString(), fromSec, untilSec))) {
                chRev.put(Objects.toString(r.get("channel_type"), ""), r);
            }
        }
        List<Map<String, Object>> channelComparison = new ArrayList<>(2);
        for (String[] spec : new String[][]{{"agent", "代理引流"}, {"organic", "自然注册"}}) {
            Map<String, Object> rr = chRet.getOrDefault(spec[0], Map.of());
            long nu = asLong(rr.get("new_users"));
            long r1b = asLong(rr.get("r1_base"));
            long r1c = asLong(rr.get("r1_cnt"));
            long r7b = asLong(rr.get("r7_base"));
            long r7c = asLong(rr.get("r7_cnt"));
            Map<String, Object> cm = new LinkedHashMap<>();
            cm.put("channel", spec[0]);
            cm.put("label", spec[1]);
            cm.put("newUsers", nu);
            cm.put("r1Pct", r1b > 0 ? BigDecimal.valueOf(r1c * 100.0 / r1b).setScale(1, RoundingMode.HALF_UP).doubleValue() : null);
            cm.put("r7Pct", r7b > 0 ? BigDecimal.valueOf(r7c * 100.0 / r7b).setScale(1, RoundingMode.HALF_UP).doubleValue() : null);
            if (canRevenue) {
                Map<String, Object> rv = chRev.getOrDefault(spec[0], Map.of());
                long tp = asLong(rv.get("total_payers"));
                long d7p = asLong(rv.get("d7_payers"));
                BigDecimal d7a = asMoney(rv.get("d7_amt"));
                BigDecimal ta = asMoney(rv.get("total_amt"));
                cm.put("totalPayers", tp);
                cm.put("d7PayRatePct", r7b > 0 ? BigDecimal.valueOf(d7p * 100.0 / r7b).setScale(1, RoundingMode.HALF_UP).doubleValue() : null);
                cm.put("d7Ltv", r7b > 0 ? d7a.divide(BigDecimal.valueOf(r7b), 2, RoundingMode.HALF_UP).toPlainString() : null);
                cm.put("totalPaid", ta.toPlainString());
            }
            channelComparison.add(cm);
        }

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("newUsers", totUsers);
        summary.put("agentUsers", totAgentUsers);
        summary.put("organicUsers", totOrganicUsers);
        summary.put("avgR1Pct", r1Base > 0 ? BigDecimal.valueOf(r1Hit * 100.0 / r1Base).setScale(1, RoundingMode.HALF_UP).doubleValue() : null);
        summary.put("avgR7Pct", r7Base > 0 ? BigDecimal.valueOf(r7Hit * 100.0 / r7Base).setScale(1, RoundingMode.HALF_UP).doubleValue() : null);
        summary.put("avgR30Pct", r30Base > 0 ? BigDecimal.valueOf(r30Hit * 100.0 / r30Base).setScale(1, RoundingMode.HALF_UP).doubleValue() : null);
        if (canRevenue) {
            summary.put("totalPayers", totPayers);
            summary.put("repeatPayers", totRepeatPayers);
            summary.put("repeatPayRatePct", totPayers > 0 ? BigDecimal.valueOf(totRepeatPayers * 100.0 / totPayers).setScale(1, RoundingMode.HALF_UP).doubleValue() : 0.0);
            summary.put("d7PayRatePct", d7PayBase > 0 ? BigDecimal.valueOf(d7PayHit * 100.0 / d7PayBase).setScale(1, RoundingMode.HALF_UP).doubleValue() : null);
            summary.put("d7Ltv", d7PayBase > 0 ? d7PaidAmt.divide(BigDecimal.valueOf(d7PayBase), 2, RoundingMode.HALF_UP).toPlainString() : null);
            summary.put("totalPaid", totPaidAmt.toPlainString());
            summary.put("arppu", totPayers > 0 ? totPaidAmt.divide(BigDecimal.valueOf(totPayers), 2, RoundingMode.HALF_UP).toPlainString() : "0.00");
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("days", days);
        out.put("channel", safeChannel);
        out.put("agentId", agentId);
        out.put("fromDay", fromDay.toString());
        out.put("toDay", today.toString());
        out.put("canViewRevenue", canRevenue);
        out.put("retentionDefinition", "滚存活跃留存率（≥D+N 仍有登录活跃）");
        out.put("summary", summary);
        out.put("channelComparison", channelComparison);
        out.put("rows", rows);
        return out;
    }

    void writeCsv(OutputStream out, Map<String, Object> data, boolean canRevenue) throws IOException {
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) data.getOrDefault("rows", List.of());
        if (canRevenue) {
            CsvExport.writeRow(out, "注册日", "注册人数", "代理引流", "自然注册",
                    "R1留存(%)", "R3留存(%)", "R7留存(%)", "R14留存(%)", "R30留存(%)",
                    "付费人数", "复购人数", "首日付费率(%)", "7日付费率(%)", "首日LTV(元)", "7日LTV(元)", "30日LTV(元)", "窗口实收(元)", "ARPPU(元)");
            for (var r : rows) {
                CsvExport.writeRow(out, r.get("cohortDay"), r.get("newUsers"), r.get("agentUsers"), r.get("organicUsers"),
                        r.get("r1Pct"), r.get("r3Pct"), r.get("r7Pct"), r.get("r14Pct"), r.get("r30Pct"),
                        r.get("payers"), r.get("repeatPayers"), r.get("d0PayRatePct"), r.get("d7PayRatePct"),
                        r.get("d0Ltv"), r.get("d7Ltv"), r.get("d30Ltv"), r.get("totalPaid"), r.get("arppu"));
            }
        } else {
            CsvExport.writeRow(out, "注册日", "注册人数", "代理引流", "自然注册",
                    "R1留存(%)", "R3留存(%)", "R7留存(%)", "R14留存(%)", "R30留存(%)");
            for (var r : rows) {
                CsvExport.writeRow(out, r.get("cohortDay"), r.get("newUsers"), r.get("agentUsers"), r.get("organicUsers"),
                        r.get("r1Pct"), r.get("r3Pct"), r.get("r7Pct"), r.get("r14Pct"), r.get("r30Pct"));
            }
        }
    }

    private static long asLong(Object v) { return v instanceof Number n ? n.longValue() : 0L; }

    private static BigDecimal asMoney(Object v) {
        if (v instanceof BigDecimal bd) return bd.setScale(2, RoundingMode.HALF_UP);
        if (v instanceof Number n) return BigDecimal.valueOf(n.doubleValue()).setScale(2, RoundingMode.HALF_UP);
        return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
    }

    private static <T> List<T> safeList(List<T> l) { return l == null ? List.of() : l; }
}
