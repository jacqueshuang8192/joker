package com.j.joker.operations;

import com.j.joker.mapper.UnionCrossClubMapper;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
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
 * 联盟生态汇总、跨俱乐部玩家重叠分析与僵尸俱乐部治理服务（严格零新表、零财务订单/代理表，100% support 安全）。
 */
@Service
public class UnionCrossClubService {
    private static final ZoneId BUSINESS_ZONE = AgentDailyReports.BUSINESS_ZONE;
    private static final DateTimeFormatter TS_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final Set<Integer> ALLOWED_DAYS = Set.of(7, 14, 30);
    private static final Set<String> ALLOWED_SECTIONS = Set.of("unions", "overlap", "ghosts");
    private static final int UNION_LIMIT = 200;
    private static final int CLUB_LIMIT = 500;
    private static final int MEMBERSHIP_SCAN_LIMIT = 20_000;
    private static final int OVERLAP_PAIR_LIMIT = 80;
    private static final int MULTI_CLUB_PLAYER_LIMIT = 60;
    private static final long CACHE_TTL_MS = 60_000L;

    private final UnionCrossClubMapper mapper;
    private final ConcurrentHashMap<String, CacheEntry> cache = new ConcurrentHashMap<>();

    private record CacheEntry(long expiresAtMs, Map<String, Object> data) {}

    public UnionCrossClubService(UnionCrossClubMapper mapper) {
        this.mapper = mapper;
    }

    public static void validateCsvSection(String section) {
        if (section == null || !ALLOWED_SECTIONS.contains(section.strip())) {
            throw new ResponseStatusException(BAD_REQUEST, "导出维度仅支持 unions、overlap 或 ghosts");
        }
    }

    public Map<String, Object> analyze(int days, int minShared, boolean refresh) {
        if (!ALLOWED_DAYS.contains(days)) {
            throw new ResponseStatusException(BAD_REQUEST, "统计窗口仅支持 7、14 或 30 天");
        }
        if (minShared < 1 || minShared > 100) {
            throw new ResponseStatusException(BAD_REQUEST, "最小重合人数须在 1 到 100 之间");
        }
        String cacheKey = days + ":" + minShared;
        long nowMs = System.currentTimeMillis();
        if (!refresh) {
            CacheEntry hit = cache.get(cacheKey);
            if (hit != null && hit.expiresAtMs() > nowMs) return hit.data();
        }

        LocalDate today = LocalDate.now(BUSINESS_ZONE);
        LocalDate fromDay = today.minusDays(days - 1L);
        LocalDate untilDay = today.plusDays(1L);
        long fromSec = AgentDailyReports.start(fromDay);
        long untilSec = AgentDailyReports.start(untilDay);
        LocalDateTime sinceLocal = fromDay.atStartOfDay();
        LocalDateTime untilLocal = untilDay.atStartOfDay();
        LocalDateTime nowBj = LocalDateTime.now(BUSINESS_ZONE);

        // 1. 拉取俱乐部与联盟主档
        List<Map<String, Object>> clubsRaw = safeList(mapper.listClubs(CLUB_LIMIT));
        Map<Integer, Map<String, Object>> clubById = new LinkedHashMap<>();
        List<Integer> clubIds = new ArrayList<>(clubsRaw.size());
        Set<Long> uidsToLookup = new LinkedHashSet<>();
        for (var c : clubsRaw) {
            int cid = (int) asLong(c.get("group_id"));
            if (cid <= 0) continue;
            clubIds.add(cid);
            clubById.put(cid, c);
            long ownerId = asLong(c.get("ower_id"));
            if (ownerId > 0L) uidsToLookup.add(ownerId);
        }

        Map<Integer, Map<String, Object>> memberAggByClub = new HashMap<>();
        Map<Integer, Map<String, Object>> roundAggByClub = new HashMap<>();
        Map<Integer, Map<String, Object>> billAggByClub = new HashMap<>();
        Map<Integer, Map<String, Object>> actAggByClub = new HashMap<>();
        if (!clubIds.isEmpty()) {
            for (var m : safeList(mapper.aggregateClubMemberships(clubIds))) {
                memberAggByClub.put((int) asLong(m.get("group_id")), m);
            }
            for (var r : safeList(mapper.aggregateClubRounds(clubIds, sinceLocal, untilLocal))) {
                roundAggByClub.put((int) asLong(r.get("group_id")), r);
            }
            for (var b : safeList(mapper.aggregateClubBills(clubIds, fromSec, untilSec))) {
                billAggByClub.put((int) asLong(b.get("group_id")), b);
            }
        }
        for (var a : safeList(mapper.aggregateClubActivities(sinceLocal, untilLocal))) {
            int cid = (int) asLong(a.get("group_id"));
            if (cid > 0) actAggByClub.put(cid, a);
        }

        // 2. 联盟维度生态汇总
        List<Map<String, Object>> unionsRaw = safeList(mapper.listUnions(UNION_LIMIT));
        List<Integer> unionIds = new ArrayList<>(unionsRaw.size());
        for (var u : unionsRaw) {
            int uid = (int) asLong(u.get("id"));
            if (uid > 0) unionIds.add(uid);
        }
        Map<Integer, List<Map<String, Object>>> unionClubsMap = new HashMap<>();
        Set<Integer> clubsInAnyUnion = new HashSet<>();
        if (!unionIds.isEmpty()) {
            for (var uc : safeList(mapper.listUnionClubAggregates(unionIds))) {
                int unionId = (int) asLong(uc.get("union_id"));
                int fromClubId = (int) asLong(uc.get("from_group_id"));
                unionClubsMap.computeIfAbsent(unionId, k -> new ArrayList<>()).add(uc);
                if (fromClubId > 0) clubsInAnyUnion.add(fromClubId);
            }
        }

        List<Map<String, Object>> unionRows = new ArrayList<>(unionsRaw.size());
        int activeUnions = 0;
        int emptyUnions = 0;
        for (var u : unionsRaw) {
            int unionId = (int) asLong(u.get("id"));
            var links = unionClubsMap.getOrDefault(unionId, List.of());
            Set<Integer> linkedClubs = new LinkedHashSet<>();
            long unionMembers = 0L;
            long unionPartners = 0L;
            long windowRounds = 0L;
            long windowRooms = 0L;
            long windowFeeTotal = 0L;
            long totalPointPool = 0L;
            int activeMemberClubs = 0;

            for (var l : links) {
                int cid = (int) asLong(l.get("from_group_id"));
                unionMembers += asLong(l.get("member_count"));
                unionPartners += asLong(l.get("partner_count"));
                if (cid > 0 && linkedClubs.add(cid)) {
                    var c = clubById.get(cid);
                    if (c != null) totalPointPool += Math.max(0L, asLong(c.get("point_pool")));
                    var ra = roundAggByClub.get(cid);
                    var ba = billAggByClub.get(cid);
                    var aa = actAggByClub.get(cid);
                    long rCnt = ra == null ? 0L : asLong(ra.get("round_count"));
                    long rmCnt = aa == null ? 0L : asLong(aa.get("room_count"));
                    long fee = ba == null ? 0L : asLong(ba.get("fee_total"));
                    windowRounds += rCnt;
                    windowRooms += rmCnt;
                    windowFeeTotal += fee;
                    if (rCnt > 0L || rmCnt > 0L) activeMemberClubs++;
                }
            }
            String health;
            if (linkedClubs.isEmpty() && unionMembers == 0L) {
                health = "empty";
                emptyUnions++;
            } else if (windowRounds > 0L || windowRooms > 0L) {
                health = "active";
                activeUnions++;
            } else {
                health = "dormant";
            }

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("unionId", unionId);
            row.put("unionName", Objects.toString(u.get("union_name"), "联盟#" + unionId));
            row.put("costPattern", asLong(u.get("cost_pattern")));
            row.put("commission", asDecimal(u.get("commission")).setScale(2, RoundingMode.HALF_UP).toPlainString());
            row.put("clubCount", linkedClubs.size());
            row.put("activeClubCount", activeMemberClubs);
            row.put("unionMembers", unionMembers);
            row.put("unionPartners", unionPartners);
            row.put("windowRounds", windowRounds);
            row.put("windowRooms", windowRooms);
            row.put("windowFeeTotal", windowFeeTotal);
            row.put("totalPointPool", totalPointPool);
            row.put("health", health);
            row.put("healthLabel", unionHealthLabel(health));
            row.put("createdAt", formatTime(u.get("create_time")));
            unionRows.add(row);
        }
        unionRows.sort(Comparator.comparingLong((Map<String, Object> r) -> asLong(r.get("windowRounds"))).reversed()
                .thenComparing(Comparator.comparingLong((Map<String, Object> r) -> asLong(r.get("unionMembers"))).reversed()));

        // 3. 跨俱乐部真人重合度（有界尾窗 20000 行）
        List<Map<String, Object>> recentLinks = safeList(mapper.listRecentRealMemberships(MEMBERSHIP_SCAN_LIMIT));
        boolean membershipSampleTruncated = recentLinks.size() >= MEMBERSHIP_SCAN_LIMIT;
        Map<Long, Set<Integer>> clubsByPlayer = new HashMap<>();
        Map<Integer, Set<Long>> playersByClub = new HashMap<>();
        for (var l : recentLinks) {
            if (asLong(l.get("is_robot")) != 0L) continue;
            long pid = asLong(l.get("player_id"));
            int cid = (int) asLong(l.get("group_id"));
            if (pid <= 0L || cid <= 0) continue;
            clubsByPlayer.computeIfAbsent(pid, k -> new LinkedHashSet<>()).add(cid);
            playersByClub.computeIfAbsent(cid, k -> new HashSet<>()).add(pid);
        }

        Map<Long, Integer> pairCounts = new HashMap<>();
        List<Map.Entry<Long, Set<Integer>>> multiClubPlayersRaw = new ArrayList<>();
        for (var entry : clubsByPlayer.entrySet()) {
            Set<Integer> cset = entry.getValue();
            if (cset.size() < 2) continue;
            multiClubPlayersRaw.add(entry);
            List<Integer> sorted = new ArrayList<>(cset);
            Collections.sort(sorted);
            // 保护极端多群号，避免 O(k^2) 放大
            int cap = Math.min(sorted.size(), 20);
            for (int i = 0; i < cap; i++) {
                for (int j = i + 1; j < cap; j++) {
                    long pairKey = (((long) sorted.get(i)) << 32) | (sorted.get(j) & 0xffffffffL);
                    pairCounts.merge(pairKey, 1, Integer::sum);
                }
            }
        }

        List<Map<String, Object>> overlapPairs = new ArrayList<>();
        for (var e : pairCounts.entrySet()) {
            int shared = e.getValue();
            if (shared < minShared) continue;
            int clubA = (int) (e.getKey() >>> 32);
            int clubB = (int) (e.getKey() & 0xffffffffL);
            int sizeA = playersByClub.getOrDefault(clubA, Set.of()).size();
            int sizeB = playersByClub.getOrDefault(clubB, Set.of()).size();
            int unionSize = sizeA + sizeB - shared;
            double jaccardPct = pct(shared, unionSize);
            var metaA = clubById.get(clubA);
            var metaB = clubById.get(clubB);
            boolean sameOwner = metaA != null && metaB != null
                    && asLong(metaA.get("ower_id")) > 0L
                    && asLong(metaA.get("ower_id")) == asLong(metaB.get("ower_id"));
            String severity = (jaccardPct >= 50.0 || shared >= 10) ? "high" : (jaccardPct >= 25.0 ? "medium" : "low");

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("clubAId", clubA);
            row.put("clubAName", clubDisplayName(clubA, metaA));
            row.put("clubAMembers", sizeA);
            row.put("clubBId", clubB);
            row.put("clubBName", clubDisplayName(clubB, metaB));
            row.put("clubBMembers", sizeB);
            row.put("sharedPlayers", shared);
            row.put("jaccardPct", jaccardPct);
            row.put("sameOwner", sameOwner);
            row.put("severity", severity);
            row.put("severityLabel", overlapSeverityLabel(severity));
            overlapPairs.add(row);
        }
        overlapPairs.sort(Comparator.comparingInt((Map<String, Object> r) -> (int) asLong(r.get("sharedPlayers"))).reversed()
                .thenComparing(Comparator.comparingDouble((Map<String, Object> r) -> ((Number) r.get("jaccardPct")).doubleValue()).reversed()));
        if (overlapPairs.size() > OVERLAP_PAIR_LIMIT) {
            overlapPairs = new ArrayList<>(overlapPairs.subList(0, OVERLAP_PAIR_LIMIT));
        }

        multiClubPlayersRaw.sort((a, b) -> Integer.compare(b.getValue().size(), a.getValue().size()));
        int multiLimit = Math.min(multiClubPlayersRaw.size(), MULTI_CLUB_PLAYER_LIMIT);
        for (int i = 0; i < multiLimit; i++) {
            uidsToLookup.add(multiClubPlayersRaw.get(i).getKey());
        }

        Map<Long, Map<String, Object>> userIdentities = new HashMap<>();
        if (!uidsToLookup.isEmpty()) {
            List<Long> idList = new ArrayList<>(uidsToLookup);
            for (int i = 0; i < idList.size(); i += 500) {
                var chunk = idList.subList(i, Math.min(i + 500, idList.size()));
                for (var u : safeList(mapper.lookupUserIdentities(chunk))) {
                    userIdentities.put(asLong(u.get("uid")), u);
                }
            }
        }

        List<Map<String, Object>> multiClubPlayers = new ArrayList<>(multiLimit);
        for (int i = 0; i < multiLimit; i++) {
            var e = multiClubPlayersRaw.get(i);
            long uid = e.getKey();
            var prof = userIdentities.get(uid);
            List<String> names = new ArrayList<>();
            for (int cid : e.getValue()) {
                names.add(clubDisplayName(cid, clubById.get(cid)));
                if (names.size() >= 6) break;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("uid", uid);
            row.put("nickName", prof == null ? "" : Objects.toString(prof.get("nick_name"), ""));
            row.put("banned", prof != null && !"1".equals(Objects.toString(prof.get("state"), "1")));
            row.put("clubCount", e.getValue().size());
            row.put("clubsSummary", String.join(" / ", names));
            multiClubPlayers.add(row);
        }

        // 4. 僵尸/异常俱乐部治理雷达（零局数、高机器人占比、无人空壳或大额沉睡积分池）
        List<Map<String, Object>> ghostClubs = new ArrayList<>();
        int zeroActivityClubs = 0;
        int highRobotClubs = 0;
        int dormantPoolClubs = 0;
        long totalDormantPoolPoints = 0L;
        for (var c : clubsRaw) {
            int cid = (int) asLong(c.get("group_id"));
            if (cid <= 0) continue;
            var ma = memberAggByClub.get(cid);
            var ra = roundAggByClub.get(cid);
            var ba = billAggByClub.get(cid);
            var aa = actAggByClub.get(cid);

            long totalMembers = ma == null ? 0L : asLong(ma.get("total_members"));
            long realMembers = ma == null ? 0L : asLong(ma.get("real_members"));
            long robotMembers = ma == null ? 0L : asLong(ma.get("robot_members"));
            double robotRatioPct = pct(robotMembers, totalMembers);
            long windowRounds = ra == null ? 0L : asLong(ra.get("round_count"));
            long windowRooms = aa == null ? 0L : asLong(aa.get("room_count"));
            long windowFee = ba == null ? 0L : asLong(ba.get("fee_total"));
            long pointPool = Math.max(0L, asLong(c.get("point_pool")));
            long memberPoints = ma == null ? 0L : Math.max(0L, asLong(ma.get("total_points")));
            long memberVault = ma == null ? 0L : Math.max(0L, asLong(ma.get("total_vault_points")));
            long totalPointsLocked = pointPool + memberPoints + memberVault;

            boolean inactive = windowRounds == 0L && windowRooms == 0L;
            boolean highRobot = totalMembers >= 3L && robotRatioPct >= 50.0;
            boolean emptyShell = realMembers <= 1L && inactive;
            boolean dormantPool = inactive && totalPointsLocked >= 1000L;

            if (inactive) zeroActivityClubs++;
            if (highRobot) highRobotClubs++;
            if (dormantPool) {
                dormantPoolClubs++;
                totalDormantPoolPoints += totalPointsLocked;
            }
            if (!inactive && !highRobot) continue;

            List<String> flags = new ArrayList<>();
            if (emptyShell) flags.add("空壳群");
            else if (inactive) flags.add("窗口零开局");
            if (highRobot) flags.add("高机器人占比");
            if (dormantPool) flags.add("沉睡积分池");

            long ownerId = asLong(c.get("ower_id"));
            var ownerProf = userIdentities.get(ownerId);
            String risk = (dormantPool || highRobot) ? "high" : (emptyShell ? "medium" : "low");

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("groupId", cid);
            row.put("showGroupId", asLong(c.get("show_group_id")));
            row.put("groupName", Objects.toString(c.get("group_name"), "俱乐部#" + cid));
            row.put("ownerUid", ownerId);
            row.put("ownerNick", ownerProf == null ? "" : Objects.toString(ownerProf.get("nick_name"), ""));
            row.put("inUnion", clubsInAnyUnion.contains(cid));
            row.put("totalMembers", totalMembers);
            row.put("realMembers", realMembers);
            row.put("robotMembers", robotMembers);
            row.put("robotRatioPct", robotRatioPct);
            row.put("windowRounds", windowRounds);
            row.put("windowRooms", windowRooms);
            row.put("windowFeeTotal", windowFee);
            row.put("pointPool", pointPool);
            row.put("totalPointsLocked", totalPointsLocked);
            row.put("flags", String.join(" · ", flags));
            row.put("risk", risk);
            row.put("riskLabel", ghostRiskLabel(risk));
            row.put("createdAt", formatTime(c.get("create_time")));
            ghostClubs.add(row);
        }
        ghostClubs.sort(Comparator.comparingInt((Map<String, Object> r) -> "high".equals(r.get("risk")) ? 0 : ("medium".equals(r.get("risk")) ? 1 : 2))
                .thenComparing(Comparator.comparingLong((Map<String, Object> r) -> asLong(r.get("totalPointsLocked"))).reversed())
                .thenComparing(Comparator.comparingLong((Map<String, Object> r) -> asLong(r.get("totalMembers"))).reversed()));

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("days", days);
        summary.put("minShared", minShared);
        summary.put("fromDay", fromDay.toString());
        summary.put("untilDay", today.toString());
        summary.put("totalUnions", unionsRaw.size());
        summary.put("activeUnions", activeUnions);
        summary.put("emptyUnions", emptyUnions);
        summary.put("totalClubs", clubsRaw.size());
        summary.put("clubsInUnionCount", clubsInAnyUnion.size());
        summary.put("overlapPairCount", overlapPairs.size());
        summary.put("multiClubPlayerCount", multiClubPlayersRaw.size());
        summary.put("membershipSampleSize", recentLinks.size());
        summary.put("membershipSampleTruncated", membershipSampleTruncated);
        summary.put("zeroActivityClubs", zeroActivityClubs);
        summary.put("highRobotClubs", highRobotClubs);
        summary.put("dormantPoolClubs", dormantPoolClubs);
        summary.put("totalDormantPoolPoints", totalDormantPoolPoints);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("generatedAt", TS_FMT.format(nowBj));
        result.put("summary", summary);
        result.put("unions", unionRows);
        result.put("overlapPairs", overlapPairs);
        result.put("multiClubPlayers", multiClubPlayers);
        result.put("ghostClubs", ghostClubs);

        cache.entrySet().removeIf(e -> e.getValue().expiresAtMs() <= nowMs);
        if (cache.size() >= 32) cache.clear();
        cache.put(cacheKey, new CacheEntry(nowMs + CACHE_TTL_MS, result));
        return result;
    }

    @SuppressWarnings("unchecked")
    public void writeCsv(OutputStream out, String section, Map<String, Object> data) throws IOException {
        validateCsvSection(section);
        switch (section.strip()) {
            case "unions" -> {
                CsvExport.writeRow(out, "联盟ID", "联盟名称", "成员俱乐部数", "活跃俱乐部数", "联盟成员数",
                        "合伙人数", "窗口完赛局数", "窗口302开桌", "窗口抽水累计", "下属积分池合计", "健康状态", "创建时间");
                for (var r : (List<Map<String, Object>>) data.getOrDefault("unions", List.of())) {
                    CsvExport.writeRow(out, r.get("unionId"), r.get("unionName"), r.get("clubCount"),
                            r.get("activeClubCount"), r.get("unionMembers"), r.get("unionPartners"),
                            r.get("windowRounds"), r.get("windowRooms"), r.get("windowFeeTotal"),
                            r.get("totalPointPool"), r.get("healthLabel"), r.get("createdAt"));
                }
            }
            case "overlap" -> {
                CsvExport.writeRow(out, "俱乐部A ID", "俱乐部A名称", "A样本真人", "俱乐部B ID", "俱乐部B名称",
                        "B样本真人", "重合真人数", "Jaccard重合率(%)", "同盟主", "风险级别");
                for (var r : (List<Map<String, Object>>) data.getOrDefault("overlapPairs", List.of())) {
                    CsvExport.writeRow(out, r.get("clubAId"), r.get("clubAName"), r.get("clubAMembers"),
                            r.get("clubBId"), r.get("clubBName"), r.get("clubBMembers"),
                            r.get("sharedPlayers"), r.get("jaccardPct"),
                            Boolean.TRUE.equals(r.get("sameOwner")) ? "是" : "否", r.get("severityLabel"));
                }
            }
            default -> {
                CsvExport.writeRow(out, "俱乐部ID", "展示ID", "俱乐部名称", "盟主UID", "盟主昵称",
                        "是否入盟", "总成员", "真人", "机器人", "机器人占比(%)",
                        "窗口局数", "窗口开桌", "沉淀总积分", "诊断标签", "风险级别", "创建时间");
                for (var r : (List<Map<String, Object>>) data.getOrDefault("ghostClubs", List.of())) {
                    CsvExport.writeRow(out, r.get("groupId"), r.get("showGroupId"), r.get("groupName"),
                            r.get("ownerUid"), r.get("ownerNick"), Boolean.TRUE.equals(r.get("inUnion")) ? "是" : "否",
                            r.get("totalMembers"), r.get("realMembers"), r.get("robotMembers"), r.get("robotRatioPct"),
                            r.get("windowRounds"), r.get("windowRooms"), r.get("totalPointsLocked"),
                            r.get("flags"), r.get("riskLabel"), r.get("createdAt"));
                }
            }
        }
    }

    private static String clubDisplayName(int cid, Map<String, Object> meta) {
        if (meta == null) return "俱乐部#" + cid;
        String name = Objects.toString(meta.get("group_name"), "").strip();
        return name.isEmpty() ? ("俱乐部#" + cid) : name + "(#" + cid + ")";
    }

    private static String unionHealthLabel(String health) {
        return switch (health) {
            case "active" -> "活跃运行";
            case "dormant" -> "静默无局";
            default -> "空联盟";
        };
    }

    private static String overlapSeverityLabel(String sev) {
        return switch (sev) {
            case "high" -> "高度重合";
            case "medium" -> "中度重合";
            default -> "常规重合";
        };
    }

    private static String ghostRiskLabel(String risk) {
        return switch (risk) {
            case "high" -> "重点治理";
            case "medium" -> "空壳观察";
            default -> "低活提醒";
        };
    }

    private static String formatTime(Object v) {
        if (v == null) return "";
        if (v instanceof LocalDateTime ldt) return TS_FMT.format(ldt);
        if (v instanceof Timestamp ts) return TS_FMT.format(ts.toLocalDateTime());
        if (v instanceof Instant ins) return TS_FMT.format(LocalDateTime.ofInstant(ins, BUSINESS_ZONE));
        return v.toString();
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

    private static List<Map<String, Object>> safeList(List<Map<String, Object>> list) {
        return list == null ? List.of() : list;
    }
}
