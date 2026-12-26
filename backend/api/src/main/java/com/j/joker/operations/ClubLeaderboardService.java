package com.j.joker.operations;

import static com.j.joker.datasource.FlexStore.field;
import static com.j.joker.datasource.FlexStore.select;
import static com.j.joker.operations.AgentDailyReports.BUSINESS_ZONE;
import static org.springframework.http.HttpStatus.BAD_REQUEST;

import com.j.joker.datasource.FlexStore;
import com.j.joker.mapper.ClubLeaderboardMapper;
import java.io.IOException;
import java.io.OutputStream;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * 俱乐部活跃度与营收健康榜服务（零新表两阶段有界索引聚合）：
 * 汇总俱乐部近 7/30 日完局数、开桌数、扣费营收、成员结构、保险箱清分与异常健康预警。
 */
@Component
class ClubLeaderboardService {
    private static final Set<Integer> ALLOWED_DAYS = Set.of(7, 30);
    private static final Set<String> ALLOWED_SORTS = Set.of("revenue", "rounds", "members", "tables");
    private static final Set<String> ALLOWED_HEALTH = Set.of("all", "active", "low", "anomaly");
    private static final int MAX_CANDIDATES = 500;
    private static final DateTimeFormatter TS_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final ClubLeaderboardMapper mapper;
    private final FlexStore db;

    ClubLeaderboardService(ClubLeaderboardMapper mapper, FlexStore db) {
        this.mapper = mapper;
        this.db = db;
    }

    record HealthAssessment(String status, String reason) {}

    static void validateParams(int days, String sort, String health, String key, int limit, int maxLimit) {
        if (!ALLOWED_DAYS.contains(days)) {
            throw new ResponseStatusException(BAD_REQUEST, "统计窗口仅支持 7 天或 30 天");
        }
        if (sort == null || !ALLOWED_SORTS.contains(sort)) {
            throw new ResponseStatusException(BAD_REQUEST, "排序维度仅支持 revenue、rounds、members 或 tables");
        }
        if (health == null || !ALLOWED_HEALTH.contains(health)) {
            throw new ResponseStatusException(BAD_REQUEST, "健康度筛选仅支持 all、active、low 或 anomaly");
        }
        if (key != null && key.length() > 64) {
            throw new ResponseStatusException(BAD_REQUEST, "检索关键词过长");
        }
        if (limit < 1 || limit > maxLimit) {
            throw new ResponseStatusException(BAD_REQUEST, "返回条数超出允许范围");
        }
    }

    static HealthAssessment evaluateHealth(int days, boolean ownerBanned, long completedRounds,
                                           long activeTables, long feeRevenue, double commission,
                                           long pointPool, long ownerUnclaimedProfit, int memberCount) {
        List<String> anomalies = new ArrayList<>();
        if (ownerBanned && (completedRounds > 0 || memberCount > 1)) {
            anomalies.add("会长账号已封禁");
        }
        if (completedRounds > 0 && feeRevenue == 0 && commission > 0.0001d) {
            anomalies.add("已配抽水但零扣费");
        }
        if (feeRevenue > 0 && completedRounds == 0) {
            anomalies.add("有扣费账单但无完局");
        }
        if (pointPool < 0) {
            anomalies.add("积分池为负(" + pointPool + ")");
        }
        if (ownerUnclaimedProfit >= 100_000L) {
            anomalies.add("会长未领分成积压(" + ownerUnclaimedProfit + ")");
        }
        if (!anomalies.isEmpty()) {
            return new HealthAssessment("anomaly", String.join("；", anomalies));
        }
        boolean active = days <= 7
                ? (completedRounds >= 10 || (activeTables >= 3 && completedRounds >= 5))
                : (completedRounds >= 30 || (activeTables >= 8 && completedRounds >= 15));
        if (active) {
            return new HealthAssessment("active", "近 " + days + " 日活跃正常");
        }
        return new HealthAssessment("low", completedRounds == 0 ? ("近 " + days + " 日无完局（沉睡）") : ("近 " + days + " 日局数偏低"));
    }

    Map<String, Object> queryLeaderboard(int days, String sort, String health, String key, int limit) {
        validateParams(days, sort, health, key, limit, 500);

        LocalDateTime untilLocal = LocalDateTime.now(BUSINESS_ZONE);
        LocalDateTime sinceLocal = untilLocal.minusDays(days);
        LocalDateTime recent2Days = untilLocal.minusDays(2);
        long fromSec = sinceLocal.atZone(BUSINESS_ZONE).toEpochSecond();
        long untilSec = untilLocal.atZone(BUSINESS_ZONE).toEpochSecond();

        String trimmedKey = key == null ? "" : key.strip();
        LinkedHashSet<Integer> candidateIds = new LinkedHashSet<>();
        if (!trimmedKey.isEmpty()) {
            Long numericKey = trimmedKey.matches("[0-9]{1,18}") ? Long.valueOf(trimmedKey) : null;
            List<Integer> matched = mapper.searchClubIds(SupportText.escapeLike(trimmedKey), numericKey);
            if (matched != null) {
                for (Integer cid : matched) {
                    if (cid != null && cid > 0) candidateIds.add(cid);
                    if (candidateIds.size() >= MAX_CANDIDATES) break;
                }
            }
        } else {
            addCapped(candidateIds, mapper.findTopRoundClubIds(sinceLocal, untilLocal), MAX_CANDIDATES);
            addCapped(candidateIds, mapper.findRecentTableClubIds(sinceLocal, untilLocal), MAX_CANDIDATES);
            if (candidateIds.size() < 200) {
                addCapped(candidateIds, mapper.findRecentClubIds(200), MAX_CANDIDATES);
            }
        }

        if (candidateIds.isEmpty()) {
            return buildResponse(days, sort, health, List.of());
        }

        List<Integer> clubIds = new ArrayList<>(candidateIds);

        // Phase 2: 批量主表、会长与五维索引聚合
        Map<Integer, Map<String, Object>> clubMeta = new LinkedHashMap<>();
        Set<Long> ownerIds = new LinkedHashSet<>();
        for (var c : db.list(select("t_group_player",
                "group_id", "show_group_id", "group_name", "ower_id", "create_time",
                "commission", "point_pool", "profit_club_count", "choushui_count")
                .where(field("group_id").in(clubIds)))) {
            int cid = asInt(c.get("group_id"));
            if (cid <= 0) continue;
            clubMeta.put(cid, c);
            long ownerId = asLong(c.get("ower_id"));
            if (ownerId > 0) ownerIds.add(ownerId);
        }
        if (clubMeta.isEmpty()) {
            return buildResponse(days, sort, health, List.of());
        }

        Map<Long, Map<String, Object>> owners = new HashMap<>();
        if (!ownerIds.isEmpty()) {
            for (var u : db.list(select("t_user", "userid", "nick_name", "state")
                    .where(field("userid").in(ownerIds)))) {
                long uid = asLong(u.get("userid"));
                if (uid > 0) owners.put(uid, u);
            }
        }

        Map<Integer, Map<String, Object>> membersByClub = indexByClub(mapper.aggregateClubMembers(clubIds, sinceLocal));
        Map<Integer, Map<String, Object>> roundsByClub = indexByClub(mapper.aggregateClubRounds(clubIds, sinceLocal, untilLocal));
        Map<Integer, Map<String, Object>> liveByClub = indexByClub(mapper.countLiveClubTables(clubIds, recent2Days));
        Map<Integer, Map<String, Object>> feesByClub = indexByClub(mapper.aggregateClubFees(clubIds, fromSec, untilSec));
        Map<Integer, Map<String, Object>> vaultByClub = indexByClub(mapper.aggregateClubVaultCleared(clubIds, fromSec, untilSec));

        List<Map<String, Object>> rows = new ArrayList<>(clubMeta.size());
        for (var entry : clubMeta.entrySet()) {
            int cid = entry.getKey();
            var meta = entry.getValue();
            long ownerId = asLong(meta.get("ower_id"));
            var owner = owners.get(ownerId);
            boolean ownerBanned = owner != null && "0".equals(Objects.toString(owner.get("state"), "1"));

            var mem = membersByClub.get(cid);
            int memberCount = mem == null ? 0 : asInt(mem.get("member_count"));
            int realMemberCount = mem == null ? 0 : asInt(mem.get("real_member_count"));
            int partnerCount = mem == null ? 0 : asInt(mem.get("partner_count"));
            int newMembers = mem == null ? 0 : asInt(mem.get("new_members"));
            long memberVaultPoints = mem == null ? 0L : asLong(mem.get("member_vault_points"));

            var rnd = roundsByClub.get(cid);
            long completedRounds = rnd == null ? 0L : asLong(rnd.get("completed_rounds"));
            long activeTables = rnd == null ? 0L : asLong(rnd.get("active_tables"));
            String lastRoundAt = rnd == null ? "" : formatTime(rnd.get("last_round_at"));

            var live = liveByClub.get(cid);
            long liveTables = live == null ? 0L : asLong(live.get("live_tables"));

            var fee = feesByClub.get(cid);
            long feeRevenue = fee == null ? 0L : asLong(fee.get("fee_revenue"));
            long billCount = fee == null ? 0L : asLong(fee.get("bill_count"));

            var vault = vaultByClub.get(cid);
            long vaultCleared = vault == null ? 0L : asLong(vault.get("vault_cleared"));

            double commission = asDouble(meta.get("commission"));
            long pointPool = asLong(meta.get("point_pool"));
            long ownerUnclaimedProfit = asLong(meta.get("profit_club_count"));

            HealthAssessment assessment = evaluateHealth(
                    days, ownerBanned, completedRounds, activeTables, feeRevenue,
                    commission, pointPool, ownerUnclaimedProfit, memberCount);

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("group_id", cid);
            row.put("show_group_id", meta.get("show_group_id"));
            row.put("group_name", Objects.toString(meta.get("group_name"), ""));
            row.put("ower_id", ownerId);
            row.put("owner_nick", owner == null ? "" : Objects.toString(owner.get("nick_name"), ""));
            row.put("owner_banned", ownerBanned);
            row.put("member_count", memberCount);
            row.put("real_member_count", realMemberCount);
            row.put("partner_count", partnerCount);
            row.put("new_members", newMembers);
            row.put("completed_rounds", completedRounds);
            row.put("active_tables", activeTables);
            row.put("live_tables", liveTables);
            row.put("fee_revenue", feeRevenue);
            row.put("bill_count", billCount);
            row.put("vault_cleared", vaultCleared);
            row.put("member_vault_points", memberVaultPoints);
            row.put("point_pool", pointPool);
            row.put("owner_unclaimed_profit", ownerUnclaimedProfit);
            row.put("commission", commission);
            row.put("last_round_at", lastRoundAt);
            row.put("health_status", assessment.status());
            row.put("health_reason", assessment.reason());
            rows.add(row);
        }

        // 先按全量计算汇总，再按健康度筛选并排序
        Map<String, Object> summary = computeSummary(rows);

        List<Map<String, Object>> filtered = "all".equals(health)
                ? rows
                : rows.stream().filter(r -> health.equals(r.get("health_status"))).collect(java.util.stream.Collectors.toList());

        Comparator<Map<String, Object>> comparator = switch (sort) {
            case "rounds" -> Comparator
                    .comparingLong((Map<String, Object> r) -> asLong(r.get("completed_rounds"))).reversed()
                    .thenComparing(Comparator.comparingLong((Map<String, Object> r) -> asLong(r.get("fee_revenue"))).reversed());
            case "members" -> Comparator
                    .comparingLong((Map<String, Object> r) -> asLong(r.get("member_count"))).reversed()
                    .thenComparing(Comparator.comparingLong((Map<String, Object> r) -> asLong(r.get("completed_rounds"))).reversed());
            case "tables" -> Comparator
                    .comparingLong((Map<String, Object> r) -> asLong(r.get("active_tables"))).reversed()
                    .thenComparing(Comparator.comparingLong((Map<String, Object> r) -> asLong(r.get("live_tables"))).reversed())
                    .thenComparing(Comparator.comparingLong((Map<String, Object> r) -> asLong(r.get("completed_rounds"))).reversed());
            default -> Comparator
                    .comparingLong((Map<String, Object> r) -> asLong(r.get("fee_revenue"))).reversed()
                    .thenComparing(Comparator.comparingLong((Map<String, Object> r) -> asLong(r.get("completed_rounds"))).reversed());
        };
        filtered.sort(comparator.thenComparingInt(r -> asInt(r.get("group_id"))));

        List<Map<String, Object>> limited = filtered.size() > limit
                ? new ArrayList<>(filtered.subList(0, limit)) : filtered;

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("days", days);
        out.put("sort", sort);
        out.put("health", health);
        out.put("summary", summary);
        out.put("rows", limited);
        return out;
    }

    private Map<String, Object> buildResponse(int days, String sort, String health, List<Map<String, Object>> rows) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("days", days);
        out.put("sort", sort);
        out.put("health", health);
        out.put("summary", computeSummary(rows));
        out.put("rows", rows);
        return out;
    }

    private static Map<String, Object> computeSummary(List<Map<String, Object>> rows) {
        long activeCount = 0;
        long lowCount = 0;
        long anomalyCount = 0;
        long totalRounds = 0;
        long totalFeeRevenue = 0;
        long totalLiveTables = 0;
        for (var r : rows) {
            String hs = Objects.toString(r.get("health_status"), "low");
            if ("active".equals(hs)) activeCount++;
            else if ("anomaly".equals(hs)) anomalyCount++;
            else lowCount++;
            totalRounds += asLong(r.get("completed_rounds"));
            totalFeeRevenue += asLong(r.get("fee_revenue"));
            totalLiveTables += asLong(r.get("live_tables"));
        }
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("monitoredCount", rows.size());
        summary.put("activeCount", activeCount);
        summary.put("lowCount", lowCount);
        summary.put("anomalyCount", anomalyCount);
        summary.put("totalRounds", totalRounds);
        summary.put("totalFeeRevenue", totalFeeRevenue);
        summary.put("totalLiveTables", totalLiveTables);
        return summary;
    }

    void writeCsv(OutputStream out, List<Map<String, Object>> rows) throws IOException {
        CsvExport.writeRow(out, "俱乐部ID", "展示编号", "俱乐部名称", "会长UID", "会长昵称", "健康状态", "诊断说明",
                "成员数", "新增成员", "合伙人数", "窗口完局数", "窗口开桌数", "当前活跃桌", "窗口扣费营收",
                "账单笔数", "保险箱清分额", "成员保险箱余额", "积分池", "最近完局时间");
        for (var r : rows) {
            String statusLabel = switch (Objects.toString(r.get("health_status"), "")) {
                case "active" -> "活跃";
                case "anomaly" -> "异常预警";
                default -> "低活跃";
            };
            CsvExport.writeRow(out,
                    r.get("group_id"), Objects.toString(r.get("show_group_id"), ""), r.get("group_name"),
                    r.get("ower_id"), r.get("owner_nick"), statusLabel, r.get("health_reason"),
                    r.get("member_count"), r.get("new_members"), r.get("partner_count"),
                    r.get("completed_rounds"), r.get("active_tables"), r.get("live_tables"),
                    r.get("fee_revenue"), r.get("bill_count"), r.get("vault_cleared"),
                    r.get("member_vault_points"), r.get("point_pool"), r.get("last_round_at"));
        }
    }

    private static void addCapped(Set<Integer> target, List<Integer> ids, int cap) {
        if (ids == null) return;
        for (Integer id : ids) {
            if (target.size() >= cap) break;
            if (id != null && id > 0) target.add(id);
        }
    }

    private static Map<Integer, Map<String, Object>> indexByClub(List<Map<String, Object>> rows) {
        Map<Integer, Map<String, Object>> map = new HashMap<>();
        if (rows == null) return map;
        for (var r : rows) {
            int cid = asInt(r.get("group_id"));
            if (cid > 0) map.put(cid, r);
        }
        return map;
    }

    private static String formatTime(Object v) {
        if (v == null) return "";
        if (v instanceof LocalDateTime ldt) return TS_FMT.format(ldt);
        if (v instanceof Timestamp ts) return TS_FMT.format(ts.toLocalDateTime());
        if (v instanceof Date d) return TS_FMT.format(Instant.ofEpochMilli(d.getTime()).atZone(BUSINESS_ZONE).toLocalDateTime());
        return v.toString();
    }

    private static int asInt(Object v) {
        return (int) asLong(v);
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

    private static double asDouble(Object v) {
        if (v instanceof Number n) return n.doubleValue();
        if (v == null) return 0d;
        try {
            return Double.parseDouble(v.toString().strip());
        } catch (NumberFormatException ignored) {
            return 0d;
        }
    }
}
