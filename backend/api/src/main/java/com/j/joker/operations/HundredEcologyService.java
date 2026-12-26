package com.j.joker.operations;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.j.joker.mapper.HundredEcologyMapper;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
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
 * 百人场庄家生态、门区下注结构与限红利用率监控服务（严格零新表、零财务表、严禁读取底牌 cards，100% support 安全）。
 */
@Service
public class HundredEcologyService {
    private static final ZoneId BUSINESS_ZONE = AgentDailyReports.BUSINESS_ZONE;
    private static final DateTimeFormatter TS_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final long SYSTEM_BANKER_UID = GameActivityReports.SYSTEM_BANKER_UID;
    private static final Set<Integer> ALLOWED_DAYS = Set.of(7, 14, 30);
    private static final Set<String> ALLOWED_SECTIONS = Set.of("tables", "areas", "bankers", "queue");
    private static final int ROUND_SCAN_LIMIT = 10_000;
    private static final long CACHE_TTL_MS = 60_000L;

    private final HundredEcologyMapper mapper;
    private final ObjectMapper json;
    private final ConcurrentHashMap<String, CacheEntry> cache = new ConcurrentHashMap<>();

    private record CacheEntry(long expiresAtMs, Map<String, Object> data) {}

    private static final class TableAcc {
        final int tid;
        final int levelId;
        final int bankerSeats;
        final int minCapital;
        final int maxRounds;
        final int areaLimit;
        final int betSeconds;
        long totalRounds;
        long humanBankerRounds;
        long totalBetChips;
        long totalBetOrders;
        long capHitRounds;
        double peakAreaUtilPct;
        long systemBankerNet;
        long humanBankerNet;
        int liveQueueDepth;

        TableAcc(int tid, int levelId, int bankerSeats, int minCapital, int maxRounds, int areaLimit, int betSeconds) {
            this.tid = tid;
            this.levelId = levelId;
            this.bankerSeats = bankerSeats;
            this.minCapital = minCapital;
            this.maxRounds = maxRounds;
            this.areaLimit = areaLimit;
            this.betSeconds = betSeconds;
        }
    }

    private static final class AreaAcc {
        final int tid;
        final int levelId;
        final int area;
        final int areaLimit;
        long betRounds;
        long betOrders;
        long totalChips;
        long maxRoundChips;
        double peakUtilPct;
        long capHit80Count;
        long capHit95Count;

        AreaAcc(int tid, int levelId, int area, int areaLimit) {
            this.tid = tid;
            this.levelId = levelId;
            this.area = area;
            this.areaLimit = areaLimit;
        }
    }

    private static final class BankerAcc {
        final long uid;
        long bankerRounds;
        final Set<Integer> tables = new LinkedHashSet<>();
        long totalNetChips;
        long winRounds;
        long maxSingleWin;
        long worstSingleLoss;

        BankerAcc(long uid) {
            this.uid = uid;
        }
    }

    public HundredEcologyService(HundredEcologyMapper mapper, ObjectMapper json) {
        this.mapper = mapper;
        this.json = json;
    }

    public static void validateCsvSection(String section) {
        if (section == null || !ALLOWED_SECTIONS.contains(section.strip())) {
            throw new ResponseStatusException(BAD_REQUEST, "导出维度仅支持 tables、areas、bankers 或 queue");
        }
    }

    public Map<String, Object> analyze(int days, Integer tid, boolean refresh) {
        if (!ALLOWED_DAYS.contains(days)) {
            throw new ResponseStatusException(BAD_REQUEST, "统计窗口仅支持 7、14 或 30 天");
        }
        if (tid != null && tid <= 0) {
            throw new ResponseStatusException(BAD_REQUEST, "百人桌号必须为正整数");
        }
        String cacheKey = days + ":" + (tid == null ? "all" : tid);
        long nowMs = System.currentTimeMillis();
        if (!refresh) {
            CacheEntry hit = cache.get(cacheKey);
            if (hit != null && hit.expiresAtMs() > nowMs) return hit.data();
        }

        LocalDate today = LocalDate.now(BUSINESS_ZONE);
        LocalDate fromDay = today.minusDays(days - 1L);
        long fromMs = AgentDailyReports.start(fromDay) * 1000L;
        long untilMs = AgentDailyReports.start(today.plusDays(1L)) * 1000L;
        LocalDateTime nowBj = LocalDateTime.now(BUSINESS_ZONE);

        List<Map<String, Object>> roomsRaw = safeList(mapper.listHundredRooms());
        Map<Integer, TableAcc> tablesByTid = new LinkedHashMap<>();
        for (var rm : roomsRaw) {
            int roomTid = (int) asLong(rm.get("tid"));
            if (roomTid <= 0) continue;
            if (tid != null && roomTid != tid) continue;
            tablesByTid.put(roomTid, new TableAcc(
                    roomTid,
                    (int) asLong(rm.get("level_id")),
                    (int) asLong(rm.get("banker_seats")),
                    (int) asLong(rm.get("min_capital")),
                    (int) asLong(rm.get("max_rounds")),
                    Math.max(1, (int) asLong(rm.get("area_limit"))),
                    (int) asLong(rm.get("bet_seconds"))));
        }

        List<Map<String, Object>> roundsRaw = safeList(mapper.listClosedHundredRounds(fromMs, untilMs, tid, ROUND_SCAN_LIMIT));
        boolean roundsTruncated = roundsRaw.size() >= ROUND_SCAN_LIMIT;
        Map<String, Integer> roundTidMap = new HashMap<>(roundsRaw.size() * 2);
        Map<String, Integer> roundLimitMap = new HashMap<>(roundsRaw.size() * 2);
        List<String> roundIds = new ArrayList<>(roundsRaw.size());

        Map<Long, BankerAcc> bankersByUid = new HashMap<>();
        long totalClosedRounds = 0L;
        long totalHumanBankerRounds = 0L;
        long totalSystemBankerNet = 0L;
        long totalHumanBankerNet = 0L;

        for (var r : roundsRaw) {
            String rid = Objects.toString(r.get("id"), "").strip();
            int rTid = (int) asLong(r.get("tid"));
            if (rid.isEmpty() || rTid <= 0) continue;
            TableAcc tAcc = tablesByTid.computeIfAbsent(rTid, k -> new TableAcc(
                    k, (int) (k >>> 16), 1, 0, 5, Math.max(1, (int) asLong(r.get("area_limit"))), 30));
            int roundLimit = Math.max(1, (int) asLong(r.get("area_limit")));
            if (roundLimit <= 1 && tAcc.areaLimit > 1) roundLimit = tAcc.areaLimit;
            roundIds.add(rid);
            roundTidMap.put(rid, rTid);
            roundLimitMap.put(rid, roundLimit);

            totalClosedRounds++;
            tAcc.totalRounds++;

            Set<Long> humanBankers = new LinkedHashSet<>();
            String rawBankers = Objects.toString(r.get("bankers"), "");
            if (!rawBankers.isBlank()) {
                try {
                    JsonNode arr = json.readTree(rawBankers);
                    if (arr.isArray()) {
                        for (JsonNode b : arr) {
                            long buid = b.path("uid").asLong(0L);
                            if (buid > 0L && buid != SYSTEM_BANKER_UID) humanBankers.add(buid);
                        }
                    }
                } catch (Exception ignored) {
                }
            }
            if (!humanBankers.isEmpty()) {
                totalHumanBankerRounds++;
                tAcc.humanBankerRounds++;
                for (long buid : humanBankers) {
                    BankerAcc bAcc = bankersByUid.computeIfAbsent(buid, BankerAcc::new);
                    bAcc.bankerRounds++;
                    bAcc.tables.add(rTid);
                }
            }

            String rawReceipt = Objects.toString(r.get("receipt"), "");
            if (!rawReceipt.isBlank()) {
                try {
                    JsonNode arr = json.readTree(rawReceipt);
                    if (arr.isArray()) {
                        for (JsonNode item : arr) {
                            long uid = item.path("uid").asLong(0L);
                            long delta = item.path("turnBlc").asLong(0L);
                            if (uid == SYSTEM_BANKER_UID) {
                                tAcc.systemBankerNet += delta;
                                totalSystemBankerNet += delta;
                            } else if (humanBankers.contains(uid)) {
                                tAcc.humanBankerNet += delta;
                                totalHumanBankerNet += delta;
                                BankerAcc bAcc = bankersByUid.computeIfAbsent(uid, BankerAcc::new);
                                bAcc.totalNetChips += delta;
                                if (delta > 0L) bAcc.winRounds++;
                                if (delta > bAcc.maxSingleWin) bAcc.maxSingleWin = delta;
                                if (delta < bAcc.worstSingleLoss) bAcc.worstSingleLoss = delta;
                            }
                        }
                    }
                } catch (Exception ignored) {
                }
            }
        }

        // 分块聚合各局各门区下注与限红利用率（每块 500 个 roundId）
        Map<String, AreaAcc> areasByKey = new LinkedHashMap<>();
        Set<String> capHitRoundIds = new HashSet<>();
        long totalBetChips = 0L;
        long totalBetOrders = 0L;

        for (int i = 0; i < roundIds.size(); i += 500) {
            List<String> chunk = roundIds.subList(i, Math.min(i + 500, roundIds.size()));
            for (var ao : safeList(mapper.aggregateAreaOrdersByRoundIds(chunk))) {
                String rid = Objects.toString(ao.get("round_id"), "").strip();
                Integer rTid = roundTidMap.get(rid);
                if (rTid == null) continue;
                TableAcc tAcc = tablesByTid.get(rTid);
                if (tAcc == null) continue;
                int area = (int) asLong(ao.get("area"));
                long orders = asLong(ao.get("bet_orders"));
                long chips = asLong(ao.get("total_chips"));
                int limit = Math.max(1, roundLimitMap.getOrDefault(rid, tAcc.areaLimit));

                totalBetChips += chips;
                totalBetOrders += orders;
                tAcc.totalBetChips += chips;
                tAcc.totalBetOrders += orders;

                double utilPct = chips * 100.0 / limit;
                if (utilPct > tAcc.peakAreaUtilPct) tAcc.peakAreaUtilPct = utilPct;
                if (utilPct >= 80.0 && capHitRoundIds.add(rid)) {
                    tAcc.capHitRounds++;
                }

                String aKey = rTid + ":" + area;
                AreaAcc aAcc = areasByKey.computeIfAbsent(aKey, k -> new AreaAcc(rTid, tAcc.levelId, area, tAcc.areaLimit));
                aAcc.betRounds++;
                aAcc.betOrders += orders;
                aAcc.totalChips += chips;
                if (chips > aAcc.maxRoundChips) aAcc.maxRoundChips = chips;
                if (utilPct > aAcc.peakUtilPct) aAcc.peakUtilPct = utilPct;
                if (utilPct >= 80.0) aAcc.capHit80Count++;
                if (utilPct >= 95.0) aAcc.capHit95Count++;
            }
        }

        // 当前实时排庄队列
        List<Map<String, Object>> liveQueueRaw = safeList(mapper.listLiveBankerQueue(tid));
        Set<Long> uidsToLookup = new LinkedHashSet<>(bankersByUid.keySet());
        for (var q : liveQueueRaw) {
            int qTid = (int) asLong(q.get("tid"));
            TableAcc tAcc = tablesByTid.get(qTid);
            if (tAcc != null) tAcc.liveQueueDepth++;
            long uid = asLong(q.get("uid"));
            if (uid > 0L && uid != SYSTEM_BANKER_UID) uidsToLookup.add(uid);
        }

        Map<Long, Map<String, Object>> userMap = new HashMap<>();
        if (!uidsToLookup.isEmpty()) {
            List<Long> idList = new ArrayList<>(uidsToLookup);
            for (int i = 0; i < idList.size(); i += 500) {
                for (var u : safeList(mapper.lookupUsers(idList.subList(i, Math.min(i + 500, idList.size()))))) {
                    userMap.put(asLong(u.get("uid")), u);
                }
            }
        }

        // 1. 组装牌桌生态列表
        List<Map<String, Object>> tableRows = new ArrayList<>(tablesByTid.size());
        for (var t : tablesByTid.values()) {
            double humanPct = pct(t.humanBankerRounds, t.totalRounds);
            double peakUtil = round1(t.peakAreaUtilPct);
            String health;
            String healthLabel;
            if (t.totalRounds == 0L) {
                health = "idle";
                healthLabel = "无封盘记录";
            } else if (peakUtil >= 85.0 || pct(t.capHitRounds, t.totalRounds) >= 15.0) {
                health = "cap_tight";
                healthLabel = "限红紧绷";
            } else if (humanPct < 20.0) {
                health = "system_heavy";
                healthLabel = "系统庄偏重";
            } else {
                health = "healthy";
                healthLabel = "生态健康";
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("tid", t.tid);
            row.put("levelId", t.levelId);
            row.put("gameName", gameName(t.levelId));
            row.put("bankerSeats", t.bankerSeats);
            row.put("minCapital", t.minCapital);
            row.put("areaLimit", t.areaLimit);
            row.put("betSeconds", t.betSeconds);
            row.put("totalRounds", t.totalRounds);
            row.put("humanBankerRounds", t.humanBankerRounds);
            row.put("humanBankerPct", humanPct);
            row.put("totalBetChips", t.totalBetChips);
            row.put("totalBetOrders", t.totalBetOrders);
            row.put("capHitRounds", t.capHitRounds);
            row.put("peakAreaUtilPct", peakUtil);
            row.put("systemBankerNet", t.systemBankerNet);
            row.put("humanBankerNet", t.humanBankerNet);
            row.put("liveQueueDepth", t.liveQueueDepth);
            row.put("health", health);
            row.put("healthLabel", healthLabel);
            tableRows.add(row);
        }
        tableRows.sort(Comparator.comparingLong((Map<String, Object> r) -> asLong(r.get("totalBetChips"))).reversed()
                .thenComparingInt(r -> (int) asLong(r.get("tid"))));

        // 2. 组装门区下注与限红利用率明细
        List<Map<String, Object>> areaRows = new ArrayList<>(areasByKey.size());
        for (var a : areasByKey.values()) {
            TableAcc parent = tablesByTid.get(a.tid);
            long tableChips = parent == null ? a.totalChips : parent.totalBetChips;
            double sharePct = pct(a.totalChips, tableChips);
            double peakUtil = round1(a.peakUtilPct);
            long avgPerRound = a.betRounds > 0L ? (a.totalChips / a.betRounds) : 0L;
            boolean skewAlert = sharePct >= 65.0 || peakUtil >= 80.0;
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("tid", a.tid);
            row.put("levelId", a.levelId);
            row.put("gameName", gameName(a.levelId));
            row.put("area", a.area);
            row.put("areaLabel", OperationsRooms.hundredAreaLabel(a.levelId, a.area));
            row.put("betRounds", a.betRounds);
            row.put("betOrders", a.betOrders);
            row.put("totalChips", a.totalChips);
            row.put("chipSharePct", sharePct);
            row.put("avgChipsPerRound", avgPerRound);
            row.put("maxRoundChips", a.maxRoundChips);
            row.put("areaLimit", a.areaLimit);
            row.put("peakUtilPct", peakUtil);
            row.put("capHit80Count", a.capHit80Count);
            row.put("capHit95Count", a.capHit95Count);
            row.put("skewAlert", skewAlert);
            areaRows.add(row);
        }
        areaRows.sort(Comparator.comparingDouble((Map<String, Object> r) -> ((Number) r.get("peakUtilPct")).doubleValue()).reversed()
                .thenComparing(Comparator.comparingLong((Map<String, Object> r) -> asLong(r.get("totalChips"))).reversed()));

        // 3. 真人庄家胜率与净损益榜
        List<Map<String, Object>> bankerRows = new ArrayList<>(bankersByUid.size());
        for (var b : bankersByUid.values()) {
            var u = userMap.get(b.uid);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("uid", b.uid);
            row.put("nickName", u == null ? "" : Objects.toString(u.get("nick_name"), ""));
            row.put("banned", u != null && !"1".equals(Objects.toString(u.get("state"), "1")));
            row.put("bankerRounds", b.bankerRounds);
            row.put("tablesServed", b.tables.size());
            row.put("totalNetChips", b.totalNetChips);
            row.put("winRounds", b.winRounds);
            row.put("winRatePct", pct(b.winRounds, b.bankerRounds));
            row.put("avgNetPerRound", b.bankerRounds > 0L ? (b.totalNetChips / b.bankerRounds) : 0L);
            row.put("maxSingleWin", b.maxSingleWin);
            row.put("worstSingleLoss", b.worstSingleLoss);
            bankerRows.add(row);
        }
        bankerRows.sort(Comparator.comparingLong((Map<String, Object> r) -> asLong(r.get("bankerRounds"))).reversed()
                .thenComparing(Comparator.comparingLong((Map<String, Object> r) -> Math.abs(asLong(r.get("totalNetChips")))).reversed()));
        if (bankerRows.size() > 150) bankerRows = new ArrayList<>(bankerRows.subList(0, 150));

        // 4. 实时上庄队列快照
        List<Map<String, Object>> queueRows = new ArrayList<>(liveQueueRaw.size());
        for (var q : liveQueueRaw) {
            int qTid = (int) asLong(q.get("tid"));
            long uid = asLong(q.get("uid"));
            int served = (int) asLong(q.get("served"));
            boolean retiring = asBool(q.get("retiring"));
            TableAcc tAcc = tablesByTid.get(qTid);
            int levelId = tAcc == null ? (int) (qTid >>> 16) : tAcc.levelId;
            int maxRounds = tAcc == null ? 5 : tAcc.maxRounds;
            var u = userMap.get(uid);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("seq", asLong(q.get("seq")));
            row.put("tid", qTid);
            row.put("gameName", gameName(levelId));
            row.put("uid", uid);
            row.put("nickName", u == null ? "" : Objects.toString(u.get("nick_name"), ""));
            row.put("banned", u != null && !"1".equals(Objects.toString(u.get("state"), "1")));
            row.put("served", served);
            row.put("maxRounds", maxRounds);
            row.put("remainingRounds", Math.max(0, maxRounds - served));
            row.put("retiring", retiring);
            row.put("statusLabel", retiring ? "申请下庄中" : (served > 0 ? "连庄在座" : "候补排队"));
            queueRows.add(row);
        }

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("days", days);
        summary.put("fromDay", fromDay.toString());
        summary.put("untilDay", today.toString());
        summary.put("roomCount", tableRows.size());
        summary.put("closedRounds", totalClosedRounds);
        summary.put("roundsTruncated", roundsTruncated);
        summary.put("humanBankerRounds", totalHumanBankerRounds);
        summary.put("humanBankerPct", pct(totalHumanBankerRounds, totalClosedRounds));
        summary.put("totalBetChips", totalBetChips);
        summary.put("totalBetOrders", totalBetOrders);
        summary.put("capHitRounds", capHitRoundIds.size());
        summary.put("capHitPct", pct(capHitRoundIds.size(), totalClosedRounds));
        summary.put("systemBankerNet", totalSystemBankerNet);
        summary.put("humanBankerNet", totalHumanBankerNet);
        summary.put("distinctHumanBankers", bankersByUid.size());
        summary.put("liveQueueCount", queueRows.size());

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("generatedAt", TS_FMT.format(nowBj));
        result.put("summary", summary);
        result.put("tables", tableRows);
        result.put("areas", areaRows);
        result.put("bankers", bankerRows);
        result.put("queue", queueRows);

        cache.entrySet().removeIf(e -> e.getValue().expiresAtMs() <= nowMs);
        if (cache.size() >= 32) cache.clear();
        cache.put(cacheKey, new CacheEntry(nowMs + CACHE_TTL_MS, result));
        return result;
    }

    @SuppressWarnings("unchecked")
    public void writeCsv(OutputStream out, String section, Map<String, Object> data) throws IOException {
        validateCsvSection(section);
        switch (section.strip()) {
            case "tables" -> {
                CsvExport.writeRow(out, "桌号TID", "玩法", "庄位", "最低坐庄门槛", "单门限红", "窗口封盘局数",
                        "真人坐庄局数", "真人坐庄占比(%)", "累计下注筹码", "下注单数", "触限红≥80%局数",
                        "最高门区利用率(%)", "系统庄净损益", "真人庄净损益", "当前排庄人数", "生态诊断");
                for (var r : (List<Map<String, Object>>) data.getOrDefault("tables", List.of())) {
                    CsvExport.writeRow(out, r.get("tid"), r.get("gameName"), r.get("bankerSeats"),
                            r.get("minCapital"), r.get("areaLimit"), r.get("totalRounds"),
                            r.get("humanBankerRounds"), r.get("humanBankerPct"), r.get("totalBetChips"),
                            r.get("totalBetOrders"), r.get("capHitRounds"), r.get("peakAreaUtilPct"),
                            r.get("systemBankerNet"), r.get("humanBankerNet"), r.get("liveQueueDepth"), r.get("healthLabel"));
                }
            }
            case "areas" -> {
                CsvExport.writeRow(out, "桌号TID", "玩法", "门区", "有下注局数", "下注单数", "累计筹码",
                        "占该桌筹码比(%)", "局均筹码", "单局峰值筹码", "单门限红", "峰值利用率(%)", "≥80%次数", "≥95%次数", "偏斜/顶限预警");
                for (var r : (List<Map<String, Object>>) data.getOrDefault("areas", List.of())) {
                    CsvExport.writeRow(out, r.get("tid"), r.get("gameName"), r.get("areaLabel"),
                            r.get("betRounds"), r.get("betOrders"), r.get("totalChips"), r.get("chipSharePct"),
                            r.get("avgChipsPerRound"), r.get("maxRoundChips"), r.get("areaLimit"),
                            r.get("peakUtilPct"), r.get("capHit80Count"), r.get("capHit95Count"),
                            Boolean.TRUE.equals(r.get("skewAlert")) ? "是" : "否");
                }
            }
            case "bankers" -> {
                CsvExport.writeRow(out, "庄家UID", "昵称", "状态", "坐庄局数", "涉及桌数", "净盈亏筹码",
                        "胜局数", "胜率(%)", "局均盈亏", "最大单局赢", "最大单局输");
                for (var r : (List<Map<String, Object>>) data.getOrDefault("bankers", List.of())) {
                    CsvExport.writeRow(out, r.get("uid"), r.get("nickName"),
                            Boolean.TRUE.equals(r.get("banned")) ? "封禁" : "正常",
                            r.get("bankerRounds"), r.get("tablesServed"), r.get("totalNetChips"),
                            r.get("winRounds"), r.get("winRatePct"), r.get("avgNetPerRound"),
                            r.get("maxSingleWin"), r.get("worstSingleLoss"));
                }
            }
            default -> {
                CsvExport.writeRow(out, "队列序号", "桌号TID", "玩法", "玩家UID", "昵称", "账号状态",
                        "已坐庄局数", "最大连庄", "剩余局数", "排庄状态");
                for (var r : (List<Map<String, Object>>) data.getOrDefault("queue", List.of())) {
                    CsvExport.writeRow(out, r.get("seq"), r.get("tid"), r.get("gameName"),
                            r.get("uid"), r.get("nickName"),
                            Boolean.TRUE.equals(r.get("banned")) ? "封禁" : "正常",
                            r.get("served"), r.get("maxRounds"), r.get("remainingRounds"), r.get("statusLabel"));
                }
            }
        }
    }

    private static String gameName(int levelId) {
        return switch (levelId) {
            case 101 -> "龙虎斗";
            case 102 -> "神兽百人";
            case 9103 -> "百家乐";
            default -> "百人#" + levelId;
        };
    }

    private static double pct(long num, long denom) {
        if (denom <= 0L || num <= 0L) return 0.0;
        return BigDecimal.valueOf(num * 100.0 / denom).setScale(1, RoundingMode.HALF_UP).doubleValue();
    }

    private static double round1(double v) {
        if (!Double.isFinite(v)) return 0.0;
        return BigDecimal.valueOf(v).setScale(1, RoundingMode.HALF_UP).doubleValue();
    }

    private static long asLong(Object v) {
        if (v instanceof Number n) return n.longValue();
        if (v == null) return 0L;
        try { return Long.parseLong(v.toString().strip()); } catch (NumberFormatException e) { return 0L; }
    }

    private static boolean asBool(Object v) {
        if (v instanceof Boolean b) return b;
        if (v instanceof Number n) return n.intValue() != 0;
        String s = Objects.toString(v, "").strip().toLowerCase(Locale.ROOT);
        return "1".equals(s) || "true".equals(s);
    }

    private static List<Map<String, Object>> safeList(List<Map<String, Object>> list) {
        return list == null ? List.of() : list;
    }
}
