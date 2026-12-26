package com.j.joker.operations;

import static com.j.joker.datasource.FlexStore.field;
import static com.j.joker.datasource.FlexStore.select;
import static com.j.joker.operations.AgentDailyReports.BUSINESS_ZONE;
import static org.springframework.http.HttpStatus.BAD_REQUEST;

import com.j.joker.datasource.FlexStore;
import com.j.joker.mapper.FinanceMapper;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * VIP 高价值玩家留存与流失预警服务（零新表两阶段有界聚合）：
 * 基于历史实收订单、最近登录及牛牛/好友房/百人场最近对局时间，识别沉默高付费 VIP 玩家。
 */
@Component
class VipChurnService {
    private static final Set<Integer> ALLOWED_INACTIVE_DAYS = Set.of(7, 14, 30);
    private static final Set<Integer> ALLOWED_LOOKBACK_DAYS = Set.of(90, 180, 365);
    private static final Set<String> ALLOWED_ACCOUNT_STATES = Set.of("all", "normal", "banned");
    private static final long MIN_PAID_CENTS = 100L;
    private static final long MAX_PAID_CENTS = 100_000_000L;
    private static final int CANDIDATE_LIMIT = 500;
    private static final DateTimeFormatter TS_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final FinanceMapper financeMapper;
    private final FlexStore db;

    VipChurnService(FinanceMapper financeMapper, FlexStore db) {
        this.financeMapper = financeMapper;
        this.db = db;
    }

    static void validateParams(int inactiveDays, long minPaidCents, int lookbackDays,
                               String accountState, int limit, int maxLimit) {
        if (!ALLOWED_INACTIVE_DAYS.contains(inactiveDays)) {
            throw new ResponseStatusException(BAD_REQUEST, "沉默天数仅支持 7、14 或 30 天");
        }
        if (minPaidCents < MIN_PAID_CENTS || minPaidCents > MAX_PAID_CENTS) {
            throw new ResponseStatusException(BAD_REQUEST, "历史充值门槛须在 1 元至 100 万元之间");
        }
        if (!ALLOWED_LOOKBACK_DAYS.contains(lookbackDays)) {
            throw new ResponseStatusException(BAD_REQUEST, "回溯窗口仅支持 90、180 或 365 天");
        }
        if (accountState == null || !ALLOWED_ACCOUNT_STATES.contains(accountState)) {
            throw new ResponseStatusException(BAD_REQUEST, "账号状态筛选仅支持 all、normal 或 banned");
        }
        if (limit < 1 || limit > maxLimit) {
            throw new ResponseStatusException(BAD_REQUEST, "返回条数超出允许范围");
        }
    }

    static String classifyRisk(long inactiveDays, BigDecimal lifetimePaidYuan) {
        if (inactiveDays >= 30 || (lifetimePaidYuan != null && lifetimePaidYuan.compareTo(BigDecimal.valueOf(1000)) >= 0)) {
            return "high";
        }
        if (inactiveDays >= 14) {
            return "warn";
        }
        return "watch";
    }

    Map<String, Object> queryChurn(int inactiveDays, long minPaidCents, int lookbackDays,
                                   String accountState, int limit, boolean includeTickets) {
        validateParams(inactiveDays, minPaidCents, lookbackDays, accountState, limit, 500);

        Instant now = Instant.now();
        long untilSec = now.getEpochSecond();
        long lookbackFromSec = now.minus(lookbackDays, ChronoUnit.DAYS).getEpochSecond();
        long cutoffSec = now.minus(inactiveDays, ChronoUnit.DAYS).getEpochSecond();
        LocalDateTime nowLocal = LocalDateTime.ofInstant(now, BUSINESS_ZONE);
        LocalDateTime cutoffLocal = LocalDateTime.ofInstant(Instant.ofEpochSecond(cutoffSec), BUSINESS_ZONE);
        BigDecimal minPaidYuan = BigDecimal.valueOf(minPaidCents, 2);

        List<Map<String, Object>> candidates = financeMapper.findVipChurnCandidates(
                lookbackFromSec, untilSec, cutoffSec, minPaidYuan, CANDIDATE_LIMIT);

        if (candidates == null || candidates.isEmpty()) {
            return buildResponse(inactiveDays, minPaidCents, lookbackDays, accountState, includeTickets, List.of());
        }

        List<Long> candidateUids = new ArrayList<>(candidates.size());
        for (var row : candidates) {
            long uid = asLong(row.get("uid"));
            if (uid > 0) candidateUids.add(uid);
        }
        if (candidateUids.isEmpty()) {
            return buildResponse(inactiveDays, minPaidCents, lookbackDays, accountState, includeTickets, List.of());
        }

        Map<Long, Map<String, Object>> userByUid = new HashMap<>();
        for (var u : db.list(select("t_user", "userid", "nick_name", "state", "agent_id", "last_login", "create_date", "is_robot")
                .where(field("userid").in(candidateUids)))) {
            long uid = asLong(u.get("userid"));
            if (uid > 0) userByUid.put(uid, u);
        }

        Map<Long, LocalDateTime> playerLogonByUid = new HashMap<>();
        for (var p : db.list(select("t_player", "player_id", "LastLogonDate")
                .where(field("player_id").in(candidateUids)))) {
            long uid = asLong(p.get("player_id"));
            LocalDateTime dt = toLocalDateTime(p.get("LastLogonDate"));
            if (uid > 0 && dt != null) playerLogonByUid.put(uid, dt);
        }

        // 先按账号状态、机器人标记与登录时间初筛，缩小对局表批量查询规模
        record Preliminary(long uid, long orderCount, BigDecimal paidYuan, LocalDateTime lastPaidAt,
                           LocalDateTime lastLoginAt, Map<String, Object> user, boolean banned) {}
        List<Preliminary> remaining = new ArrayList<>();
        List<Long> remainingUids = new ArrayList<>();
        for (var cand : candidates) {
            long uid = asLong(cand.get("uid"));
            Map<String, Object> user = userByUid.get(uid);
            if (user == null) continue;
            if (asLong(user.get("is_robot")) == 1L) continue;
            boolean banned = "0".equals(Objects.toString(user.get("state"), "1"));
            if ("normal".equals(accountState) && banned) continue;
            if ("banned".equals(accountState) && !banned) continue;

            LocalDateTime lastPaidAt = Instant.ofEpochSecond(asLong(cand.get("last_paid_sec")))
                    .atZone(BUSINESS_ZONE).toLocalDateTime();
            LocalDateTime lastLoginAt = maxTime(toLocalDateTime(user.get("last_login")), playerLogonByUid.get(uid));
            if (lastLoginAt != null && !lastLoginAt.isBefore(cutoffLocal)) {
                continue;
            }
            BigDecimal paidYuan = toBigDecimal(cand.get("lifetime_paid")).setScale(2, RoundingMode.HALF_UP);
            remaining.add(new Preliminary(uid, asLong(cand.get("order_count")), paidYuan, lastPaidAt, lastLoginAt, user, banned));
            remainingUids.add(uid);
        }

        if (remainingUids.isEmpty()) {
            return buildResponse(inactiveDays, minPaidCents, lookbackDays, accountState, includeTickets, List.of());
        }

        // 批量补齐百人场、好友桌、牛牛对局最近活跃时间
        Map<Long, LocalDateTime> lastPlayByUid = new HashMap<>();
        for (var row : financeMapper.findLastHundredPlayByUids(remainingUids)) {
            long uid = asLong(row.get("uid"));
            long closedMs = asLong(row.get("last_closed_ms"));
            if (uid > 0 && closedMs > 0) {
                LocalDateTime dt = Instant.ofEpochMilli(closedMs).atZone(BUSINESS_ZONE).toLocalDateTime();
                lastPlayByUid.merge(uid, dt, VipChurnService::maxTime);
            }
        }
        for (var row : financeMapper.findLastFriendPlayByUids(remainingUids)) {
            long uid = asLong(row.get("uid"));
            LocalDateTime utcDt = toLocalDateTime(row.get("last_utc_at"));
            if (uid > 0 && utcDt != null) {
                LocalDateTime localDt = utcDt.atOffset(ZoneOffset.UTC).atZoneSameInstant(BUSINESS_ZONE).toLocalDateTime();
                lastPlayByUid.merge(uid, localDt, VipChurnService::maxTime);
            }
        }
        Map<Integer, List<Long>> byShard = new HashMap<>();
        for (Long uid : remainingUids) {
            if (uid == null) continue;
            int shard = Math.floorMod(uid, 10);
            byShard.computeIfAbsent(shard, k -> new ArrayList<>()).add(uid);
        }
        for (var entry : byShard.entrySet()) {
            int shard = entry.getKey();
            if (shard < 0 || shard > 9 || entry.getValue().isEmpty()) continue;
            for (var row : financeMapper.findLastDouniuPlayByShard(shard, entry.getValue())) {
                long uid = asLong(row.get("uid"));
                LocalDateTime dt = toLocalDateTime(row.get("last_play_at"));
                if (uid > 0 && dt != null) {
                    lastPlayByUid.merge(uid, dt, VipChurnService::maxTime);
                }
            }
        }

        List<Map<String, Object>> filtered = new ArrayList<>();
        for (var item : remaining) {
            LocalDateTime lastPlayAt = lastPlayByUid.get(item.uid());
            LocalDateTime lastActiveAt = maxTime(maxTime(item.lastPaidAt(), item.lastLoginAt()), lastPlayAt);
            if (lastActiveAt == null || !lastActiveAt.isBefore(cutoffLocal)) {
                continue;
            }
            long silentDays = Math.max(inactiveDays, ChronoUnit.DAYS.between(lastActiveAt, nowLocal));
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("uid", item.uid());
            row.put("nick_name", Objects.toString(item.user().get("nick_name"), ""));
            row.put("agent_id", item.user().get("agent_id"));
            row.put("lifetime_paid_yuan", item.paidYuan().toPlainString());
            row.put("lifetime_paid_cents", item.paidYuan().movePointRight(2).longValue());
            row.put("order_count", item.orderCount());
            row.put("last_paid_at", formatTime(item.lastPaidAt()));
            row.put("last_login_at", formatTime(item.lastLoginAt()));
            row.put("last_play_at", formatTime(lastPlayAt));
            row.put("last_active_at", formatTime(lastActiveAt));
            row.put("inactive_days", silentDays);
            row.put("banned", item.banned());
            row.put("risk_level", classifyRisk(silentDays, item.paidYuan()));
            filtered.add(row);
        }

        filtered.sort(Comparator
                .comparingLong((Map<String, Object> r) -> asLong(r.get("lifetime_paid_cents"))).reversed()
                .thenComparing(Comparator.comparingLong((Map<String, Object> r) -> asLong(r.get("inactive_days"))).reversed())
                .thenComparingLong(r -> asLong(r.get("uid"))));

        List<Map<String, Object>> finalRows = filtered.size() > limit
                ? new ArrayList<>(filtered.subList(0, limit)) : filtered;

        if (includeTickets && !finalRows.isEmpty()) {
            List<Long> finalUids = finalRows.stream().map(r -> asLong(r.get("uid"))).toList();
            Map<Long, Map<String, Object>> caseByUid = new HashMap<>();
            for (var c : financeMapper.countOpenCasesByUids(finalUids)) {
                caseByUid.put(asLong(c.get("uid")), c);
            }
            for (var r : finalRows) {
                var c = caseByUid.get(asLong(r.get("uid")));
                r.put("open_case_count", c == null ? 0L : asLong(c.get("open_case_count")));
                r.put("latest_case_id", c == null ? null : c.get("latest_case_id"));
            }
        } else {
            for (var r : finalRows) {
                r.put("open_case_count", null);
                r.put("latest_case_id", null);
            }
        }

        return buildResponse(inactiveDays, minPaidCents, lookbackDays, accountState, includeTickets, finalRows);
    }

    private Map<String, Object> buildResponse(int inactiveDays, long minPaidCents, int lookbackDays,
                                              String accountState, boolean includeTickets,
                                              List<Map<String, Object>> rows) {
        long highRiskCount = 0;
        long bannedCount = 0;
        long openCaseTotal = 0;
        long totalPaidCents = 0;
        for (var r : rows) {
            if ("high".equals(r.get("risk_level"))) highRiskCount++;
            if (Boolean.TRUE.equals(r.get("banned"))) bannedCount++;
            totalPaidCents += asLong(r.get("lifetime_paid_cents"));
            if (includeTickets && r.get("open_case_count") != null) {
                openCaseTotal += asLong(r.get("open_case_count"));
            }
        }
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("totalAtRisk", rows.size());
        summary.put("highRiskCount", highRiskCount);
        summary.put("totalPaidAtRiskYuan", BigDecimal.valueOf(totalPaidCents, 2).toPlainString());
        summary.put("bannedAtRiskCount", bannedCount);
        summary.put("openCaseTotal", includeTickets ? openCaseTotal : null);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("inactiveDays", inactiveDays);
        out.put("minPaidCents", minPaidCents);
        out.put("lookbackDays", lookbackDays);
        out.put("accountState", accountState);
        out.put("canViewTickets", includeTickets);
        out.put("summary", summary);
        out.put("rows", rows);
        return out;
    }

    void writeChurnCsv(OutputStream out, List<Map<String, Object>> rows, boolean includeTickets) throws IOException {
        if (includeTickets) {
            CsvExport.writeRow(out, "玩家UID", "玩家昵称", "风险等级", "归属代理ID", "累计付费(元)", "付费笔数",
                    "沉默天数", "最近活跃时间", "最近付费时间", "最近登录时间", "最近对局时间", "账号状态", "进行中工单数");
        } else {
            CsvExport.writeRow(out, "玩家UID", "玩家昵称", "风险等级", "归属代理ID", "累计付费(元)", "付费笔数",
                    "沉默天数", "最近活跃时间", "最近付费时间", "最近登录时间", "最近对局时间", "账号状态");
        }
        for (var r : rows) {
            String levelLabel = switch (Objects.toString(r.get("risk_level"), "")) {
                case "high" -> "高危流失";
                case "warn" -> "中度预警";
                default -> "轻度关注";
            };
            String stateLabel = Boolean.TRUE.equals(r.get("banned")) ? "已封禁" : "正常";
            if (includeTickets) {
                CsvExport.writeRow(out,
                        r.get("uid"), r.get("nick_name"), levelLabel, Objects.toString(r.get("agent_id"), ""),
                        r.get("lifetime_paid_yuan"), r.get("order_count"), r.get("inactive_days"),
                        r.get("last_active_at"), r.get("last_paid_at"), r.get("last_login_at"),
                        r.get("last_play_at"), stateLabel, Objects.toString(r.get("open_case_count"), "0"));
            } else {
                CsvExport.writeRow(out,
                        r.get("uid"), r.get("nick_name"), levelLabel, Objects.toString(r.get("agent_id"), ""),
                        r.get("lifetime_paid_yuan"), r.get("order_count"), r.get("inactive_days"),
                        r.get("last_active_at"), r.get("last_paid_at"), r.get("last_login_at"),
                        r.get("last_play_at"), stateLabel);
            }
        }
    }

    private static LocalDateTime maxTime(LocalDateTime a, LocalDateTime b) {
        if (a == null) return b;
        if (b == null) return a;
        return a.isAfter(b) ? a : b;
    }

    private static String formatTime(LocalDateTime dt) {
        return dt == null ? "" : TS_FMT.format(dt);
    }

    private static LocalDateTime toLocalDateTime(Object v) {
        if (v == null) return null;
        if (v instanceof LocalDateTime ldt) return ldt;
        if (v instanceof Timestamp ts) return ts.toLocalDateTime();
        if (v instanceof Date d) return Instant.ofEpochMilli(d.getTime()).atZone(BUSINESS_ZONE).toLocalDateTime();
        String s = v.toString().strip();
        if (s.isEmpty()) return null;
        try {
            return LocalDateTime.parse(s.replace('T', ' ').substring(0, Math.min(19, s.length())), TS_FMT);
        } catch (Exception ignored) {
            return null;
        }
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
