package com.j.joker.operations;

import static com.j.joker.operations.AgentDailyReports.BUSINESS_ZONE;
import static org.springframework.http.HttpStatus.BAD_REQUEST;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.j.joker.mapper.LiveRoomMonitorMapper;
import java.io.IOException;
import java.io.OutputStream;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * 实时牌桌与百人场运行态势监控服务（纯零新表，严禁暴露未开奖牌面，不返回任何充值/订单财务字段）。
 */
@Component
class LiveRoomMonitorService {
    static final long SYSTEM_BANKER_UID = 999_999_999L;
    private static final Set<String> ALLOWED_PHASES = Set.of("all", "WAITING", "ACTIVE", "INTERMISSION");
    private static final Set<String> ALLOWED_SECTIONS = Set.of("hundred", "friend", "douniu");
    private static final DateTimeFormatter TS_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final Map<Integer, String> LEVEL_NAMES = buildLevelNames();

    private static Map<Integer, String> buildLevelNames() {
        Map<Integer, String> m = new LinkedHashMap<>();
        for (var g : OperationsGameCatalog.definitions(Map.of())) {
            m.put(g.level(), g.name());
        }
        return Collections.unmodifiableMap(m);
    }

    private final LiveRoomMonitorMapper mapper;
    private final ObjectMapper json;

    LiveRoomMonitorService(LiveRoomMonitorMapper mapper, ObjectMapper json) {
        this.mapper = mapper;
        this.json = json;
    }

    static void validateParams(String phase, Integer level, int limit) {
        String p = phase == null || phase.isBlank() ? "all" : phase.strip();
        if (!ALLOWED_PHASES.contains(p)) {
            throw new ResponseStatusException(BAD_REQUEST, "牌桌阶段筛选仅支持 all/WAITING/ACTIVE/INTERMISSION");
        }
        if (level != null && (level <= 0 || level > 999_999)) {
            throw new ResponseStatusException(BAD_REQUEST, "场次 Level 参数无效");
        }
        if (limit < 1 || limit > 100) {
            throw new ResponseStatusException(BAD_REQUEST, "返回条数须在 1 至 100 之间");
        }
    }

    static void validateCsvSection(String section) {
        if (section == null || !ALLOWED_SECTIONS.contains(section)) {
            throw new ResponseStatusException(BAD_REQUEST, "导出分区仅支持 hundred/friend/douniu");
        }
    }

    /** 未封盘且超过截止时间 15 秒以上视为卡局预警。 */
    static boolean isRoundStuck(Long closedAt, Long deadlineMs, long nowMs) {
        return closedAt == null && deadlineMs != null && deadlineMs > 0L && (nowMs - deadlineMs) > 15_000L;
    }

    static String levelLabel(int level) {
        return LEVEL_NAMES.getOrDefault(level, "玩法 " + level);
    }

    Map<String, Object> snapshot(String phase, Integer level, int limit) {
        String safePhase = phase == null || phase.isBlank() ? "all" : phase.strip();
        validateParams(safePhase, level, limit);

        long nowMs = System.currentTimeMillis();
        long from24hMs = nowMs - 86_400_000L;
        LocalDateTime nowBj = LocalDateTime.ofInstant(Instant.ofEpochMilli(nowMs), BUSINESS_ZONE);
        LocalDateTime since48hLocal = nowBj.minusHours(48);

        // 1. 百人场实时局况（严禁读取 cards）
        List<Map<String, Object>> rooms = safeList(mapper.listHundredRooms());
        List<String> openRoundIds = new ArrayList<>();
        for (var r : rooms) {
            String rid = Objects.toString(r.get("round_id"), "").strip();
            if (!rid.isEmpty()) openRoundIds.add(rid);
        }
        Map<String, Map<String, Object>> roundById = new HashMap<>();
        Map<String, List<Map<String, Object>>> areaOrdersByRound = new HashMap<>();
        Map<String, Map<String, Object>> openTotalsByRound = new HashMap<>();
        Map<String, Map<String, Object>> holdsByRound = new HashMap<>();
        if (!openRoundIds.isEmpty()) {
            for (var r : safeList(mapper.listHundredRoundsByIds(openRoundIds))) {
                roundById.put(Objects.toString(r.get("id"), ""), r);
            }
            for (var r : safeList(mapper.aggregateOpenHundredOrdersByArea(openRoundIds))) {
                areaOrdersByRound.computeIfAbsent(Objects.toString(r.get("round_id"), ""), k -> new ArrayList<>()).add(r);
            }
            for (var r : safeList(mapper.aggregateOpenHundredTotals(openRoundIds))) {
                openTotalsByRound.put(Objects.toString(r.get("round_id"), ""), r);
            }
            for (var r : safeList(mapper.aggregateOpenHundredHolds(openRoundIds))) {
                holdsByRound.put(Objects.toString(r.get("round_id"), ""), r);
            }
        }
        Map<Integer, List<Map<String, Object>>> queueByTid = new HashMap<>();
        for (var q : safeList(mapper.listHundredBankerQueue())) {
            queueByTid.computeIfAbsent((int) asLong(q.get("tid")), k -> new ArrayList<>()).add(q);
        }
        Map<Integer, Map<String, Object>> closed24hByTid = new HashMap<>();
        for (var c : safeList(mapper.aggregateHundredClosed24h(from24hMs, nowMs))) {
            closed24hByTid.put((int) asLong(c.get("tid")), c);
        }
        Map<Integer, Map<String, Object>> orders24hByTid = new HashMap<>();
        for (var o : safeList(mapper.aggregateHundredOrders24h(from24hMs, nowMs))) {
            orders24hByTid.put((int) asLong(o.get("tid")), o);
        }

        // 2. 活跃好友桌
        List<Map<String, Object>> friendPhases = safeList(mapper.summarizeFriendPhases());
        List<Map<String, Object>> friendRows = safeList(mapper.listActiveFriendTables(safePhase, level, limit));
        List<Long> friendCodes = new ArrayList<>();
        for (var f : friendRows) {
            long code = asLong(f.get("code"));
            if (code > 0) friendCodes.add(code);
        }
        Map<Long, Map<String, Object>> seatsByCode = new HashMap<>();
        if (!friendCodes.isEmpty()) {
            for (var s : safeList(mapper.aggregateFriendSeats(friendCodes))) {
                seatsByCode.put(asLong(s.get("code")), s);
            }
        }

        // 3. 活跃牛牛房（48h 内未结束）
        List<Map<String, Object>> douniuRows = safeList(mapper.listActiveDouniuActivities(since48hLocal, limit));
        List<Long> activityIds = new ArrayList<>();
        for (var d : douniuRows) {
            long aid = asLong(d.get("activity_id"));
            if (aid > 0) activityIds.add(aid);
        }
        Map<Long, Map<String, Object>> freeMetaByAid = new HashMap<>();
        Map<Long, Map<String, Object>> douniuRoundsByAid = new HashMap<>();
        if (!activityIds.isEmpty()) {
            for (var m : safeList(mapper.listFreeGameActivityMeta(activityIds))) {
                freeMetaByAid.put(asLong(m.get("activity_id")), m);
            }
            for (var r : safeList(mapper.aggregateDouniuRounds(activityIds))) {
                douniuRoundsByAid.put(asLong(r.get("activity_id")), r);
            }
        }

        // 批量解析涉及玩家昵称（排除 999999999 系统庄）
        Set<Long> allUids = new LinkedHashSet<>();
        for (var qList : queueByTid.values()) {
            for (var q : qList) {
                long uid = asLong(q.get("uid"));
                if (uid > 0 && uid != SYSTEM_BANKER_UID) allUids.add(uid);
            }
        }
        for (var rnd : roundById.values()) {
            for (long uid : parseBankerUids(rnd.get("bankers"))) {
                if (uid > 0 && uid != SYSTEM_BANKER_UID) allUids.add(uid);
            }
        }
        for (var f : friendRows) {
            long uid = asLong(f.get("owner_uid"));
            if (uid > 0) allUids.add(uid);
        }
        for (var d : douniuRows) {
            long uid = asLong(d.get("owner_id"));
            if (uid > 0) allUids.add(uid);
        }
        Map<Long, String> nickByUid = new HashMap<>();
        if (!allUids.isEmpty()) {
            for (var u : safeList(mapper.lookupUserNickNames(allUids))) {
                long uid = asLong(u.get("userid"));
                if (uid > 0) nickByUid.put(uid, Objects.toString(u.get("nick_name"), ""));
            }
        }

        // 组装百人场实时视图
        long totalLiveBetChips = 0L;
        long totalLiveBettors = 0L;
        int stuckHundredCount = 0;
        int activeHundredCount = 0;
        List<Map<String, Object>> hundredRooms = new ArrayList<>();
        for (var rm : rooms) {
            int tid = (int) asLong(rm.get("tid"));
            int levelId = (int) asLong(rm.get("level_id"));
            String rid = Objects.toString(rm.get("round_id"), "").strip();
            var rnd = rid.isEmpty() ? null : roundById.get(rid);
            Long closedAt = rnd == null ? null : asNullableLong(rnd.get("closed_at"));
            Long deadline = rnd == null ? null : asNullableLong(rnd.get("deadline"));
            boolean open = rnd != null && closedAt == null;
            boolean stuck = open && isRoundStuck(closedAt, deadline, nowMs);
            if (open) activeHundredCount++;
            if (stuck) stuckHundredCount++;

            var totals = rid.isEmpty() ? null : openTotalsByRound.get(rid);
            var holds = rid.isEmpty() ? null : holdsByRound.get(rid);
            long liveChips = totals == null ? 0L : asLong(totals.get("total_bet_chips"));
            long liveBettors = totals == null ? 0L : asLong(totals.get("unique_bettors"));
            long liveOrders = totals == null ? 0L : asLong(totals.get("order_count"));
            if (open) {
                totalLiveBetChips += liveChips;
                totalLiveBettors += liveBettors;
            }

            List<Map<String, Object>> areas = new ArrayList<>();
            for (var ao : areaOrdersByRound.getOrDefault(rid, List.of())) {
                int area = (int) asLong(ao.get("area"));
                Map<String, Object> aItem = new LinkedHashMap<>();
                aItem.put("area", area);
                aItem.put("label", OperationsRooms.hundredAreaLabel(levelId, area));
                aItem.put("orderCount", asLong(ao.get("order_count")));
                aItem.put("bettorCount", asLong(ao.get("bettor_count")));
                aItem.put("chips", asLong(ao.get("total_chips")));
                areas.add(aItem);
            }

            List<Map<String, Object>> bankers = new ArrayList<>();
            if (rnd != null) {
                for (var b : parseBankers(rnd.get("bankers"))) {
                    long buid = asLong(b.get("uid"));
                    Map<String, Object> bItem = new LinkedHashMap<>();
                    bItem.put("uid", buid);
                    bItem.put("nickName", buid == SYSTEM_BANKER_UID ? "系统庄家" : nickByUid.getOrDefault(buid, ""));
                    bItem.put("isSystem", buid == SYSTEM_BANKER_UID);
                    bItem.put("capital", asLong(b.get("capital")));
                    bankers.add(bItem);
                }
            }

            List<Map<String, Object>> bankerQueue = new ArrayList<>();
            for (var q : queueByTid.getOrDefault(tid, List.of())) {
                long quid = asLong(q.get("uid"));
                Map<String, Object> qItem = new LinkedHashMap<>();
                qItem.put("uid", quid);
                qItem.put("nickName", quid == SYSTEM_BANKER_UID ? "系统庄家" : nickByUid.getOrDefault(quid, ""));
                qItem.put("served", asLong(q.get("served")));
                qItem.put("retiring", asBool(q.get("retiring")));
                bankerQueue.add(qItem);
            }

            var c24 = closed24hByTid.get(tid);
            var o24 = orders24hByTid.get(tid);
            Long lastClosedMs = c24 == null ? null : asNullableLong(c24.get("last_closed_at"));

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("tid", tid);
            item.put("levelId", levelId);
            item.put("gameName", levelLabel(levelId));
            item.put("roundId", rid);
            item.put("phase", rnd == null ? "IDLE" : (open ? (stuck ? "STUCK" : "OPEN") : "CLOSED"));
            item.put("roundStuck", stuck);
            item.put("deadlineAt", formatEpochMs(deadline));
            item.put("remainSec", open && deadline != null ? Math.max(0L, (deadline - nowMs) / 1000L) : 0L);
            item.put("bankerSeats", asLong(rm.get("banker_seats")));
            item.put("minCapital", asLong(rm.get("min_capital")));
            item.put("areaLimit", asLong(rm.get("area_limit")));
            item.put("betSeconds", asLong(rm.get("bet_seconds")));
            item.put("bankers", bankers);
            item.put("bankerQueue", bankerQueue);
            item.put("liveBettors", liveBettors);
            item.put("liveOrders", liveOrders);
            item.put("liveBetChips", liveChips);
            item.put("holdCount", holds == null ? 0L : asLong(holds.get("hold_count")));
            item.put("holdChips", holds == null ? 0L : asLong(holds.get("hold_chips")));
            item.put("areas", areas);
            item.put("realRounds24h", c24 == null ? 0L : asLong(c24.get("real_rounds_24h")));
            item.put("totalClosed24h", c24 == null ? 0L : asLong(c24.get("total_closed_24h")));
            item.put("bettors24h", o24 == null ? 0L : asLong(o24.get("bettors_24h")));
            item.put("betChips24h", o24 == null ? 0L : asLong(o24.get("bet_chips_24h")));
            item.put("lastClosedAt", formatEpochMs(lastClosedMs));
            hundredRooms.add(item);
        }

        // 组装好友桌实时列表
        long friendActiveTotal = 0L;
        long friendVotingTotal = 0L;
        Map<String, Long> friendByPhase = new LinkedHashMap<>();
        friendByPhase.put("WAITING", 0L);
        friendByPhase.put("ACTIVE", 0L);
        friendByPhase.put("INTERMISSION", 0L);
        for (var p : friendPhases) {
            String ph = Objects.toString(p.get("phase"), "");
            long cnt = asLong(p.get("table_count"));
            friendByPhase.put(ph, cnt);
            friendActiveTotal += cnt;
            friendVotingTotal += asLong(p.get("voting_count"));
        }

        List<Map<String, Object>> friendTables = new ArrayList<>();
        for (var f : friendRows) {
            long code = asLong(f.get("code"));
            int lvl = (int) asLong(f.get("level"));
            long ownerUid = asLong(f.get("owner_uid"));
            var seats = seatsByCode.get(code);
            LocalDateTime voteUntilUtc = toLocalDateTime(f.get("vote_until"));
            LocalDateTime changedUtc = toLocalDateTime(f.get("changed_utc"));
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("code", String.valueOf(code));
            item.put("level", lvl);
            item.put("gameName", levelLabel(lvl));
            item.put("ownerUid", ownerUid);
            item.put("ownerNick", nickByUid.getOrDefault(ownerUid, ""));
            item.put("phase", Objects.toString(f.get("phase"), ""));
            item.put("roundNo", asLong(f.get("round_no")));
            item.put("roundLimit", asLong(f.get("round_limit")));
            item.put("seatCount", seats == null ? 0L : asLong(seats.get("seat_count")));
            item.put("activeSeats", seats == null ? 0L : asLong(seats.get("active_seat_count")));
            item.put("dissolveYes", seats == null ? 0L : asLong(seats.get("dissolve_yes_count")));
            item.put("voting", voteUntilUtc != null);
            item.put("voteUntilAt", formatUtcAsBeijing(voteUntilUtc));
            item.put("changedAt", formatUtcAsBeijing(changedUtc));
            item.put("createdAt", formatEpochMs(asNullableLong(f.get("created_ms"))));
            friendTables.add(item);
        }

        // 组装牛牛活跃房列表
        long douniuPlayingCount = 0L;
        List<Map<String, Object>> douniuTables = new ArrayList<>();
        for (var d : douniuRows) {
            long aid = asLong(d.get("activity_id"));
            long ownerId = asLong(d.get("owner_id"));
            int st = (int) asLong(d.get("status"));
            if (st == 1) douniuPlayingCount++;
            var meta = freeMetaByAid.get(aid);
            var rnds = douniuRoundsByAid.get(aid);
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("activityId", String.valueOf(aid));
            item.put("inviteCode", Objects.toString(d.get("invite_code"), ""));
            item.put("ownerUid", ownerId);
            item.put("ownerNick", nickByUid.getOrDefault(ownerId, ""));
            item.put("groupId", asLong(d.get("group_id")));
            item.put("status", st);
            item.put("statusLabel", st == 1 ? "对局中" : "等待入座");
            item.put("cards", asLong(d.get("cards")));
            item.put("coins", meta == null ? 0L : asLong(meta.get("coins")));
            item.put("minutes", meta == null ? 0L : asLong(meta.get("minutes")));
            item.put("settledRounds", rnds == null ? 0L : asLong(rnds.get("settled_rounds")));
            item.put("lastRoundAt", formatLocal(rnds == null ? null : rnds.get("last_round_at")));
            item.put("createdAt", formatLocal(d.get("create_date")));
            item.put("startedAt", formatLocal(d.get("start_date")));
            douniuTables.add(item);
        }

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("hundredTotalRooms", rooms.size());
        summary.put("hundredActiveRooms", activeHundredCount);
        summary.put("hundredStuckRooms", stuckHundredCount);
        summary.put("hundredLiveBettors", totalLiveBettors);
        summary.put("hundredLiveBetChips", totalLiveBetChips);
        summary.put("friendActiveTables", friendActiveTotal);
        summary.put("friendVotingTables", friendVotingTotal);
        summary.put("douniuActiveTables", douniuTables.size());
        summary.put("douniuPlayingTables", douniuPlayingCount);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("generatedAt", TS_FMT.format(nowBj));
        out.put("summary", summary);
        out.put("hundredRooms", hundredRooms);
        out.put("friendPhaseSummary", friendByPhase);
        out.put("friendTables", friendTables);
        out.put("douniuTables", douniuTables);
        return out;
    }

    @SuppressWarnings("unchecked")
    void writeCsv(OutputStream out, String section, Map<String, Object> data) throws IOException {
        validateCsvSection(section);
        switch (section) {
            case "hundred" -> {
                CsvExport.writeRow(out, "桌号TID", "玩法", "当前状态", "卡局预警", "当期局号",
                        "当期下注人数", "当期总下注筹码", "排队上庄人数", "24h真实对局", "24h总下注筹码", "最近结算时间");
                for (var r : (List<Map<String, Object>>) data.getOrDefault("hundredRooms", List.of())) {
                    List<?> queue = (List<?>) r.getOrDefault("bankerQueue", List.of());
                    CsvExport.writeRow(out, r.get("tid"), r.get("gameName"), r.get("phase"),
                            Boolean.TRUE.equals(r.get("roundStuck")) ? "是" : "否",
                            r.get("roundId"), r.get("liveBettors"), r.get("liveBetChips"),
                            queue.size(), r.get("realRounds24h"), r.get("betChips24h"), r.get("lastClosedAt"));
                }
            }
            case "friend" -> {
                CsvExport.writeRow(out, "房号", "玩法", "阶段", "房主UID", "房主昵称",
                        "当前局数", "总局数", "已入座人数", "在线活跃人数", "投票解散中", "最近变更时间");
                for (var r : (List<Map<String, Object>>) data.getOrDefault("friendTables", List.of())) {
                    CsvExport.writeRow(out, r.get("code"), r.get("gameName"), r.get("phase"),
                            r.get("ownerUid"), r.get("ownerNick"), r.get("roundNo"), r.get("roundLimit"),
                            r.get("seatCount"), r.get("activeSeats"),
                            Boolean.TRUE.equals(r.get("voting")) ? "是" : "否", r.get("changedAt"));
                }
            }
            default -> {
                CsvExport.writeRow(out, "活动号", "邀请码", "状态", "房主UID", "房主昵称",
                        "俱乐部ID", "已完局数", "创建时间", "最近结算时间");
                for (var r : (List<Map<String, Object>>) data.getOrDefault("douniuTables", List.of())) {
                    CsvExport.writeRow(out, r.get("activityId"), r.get("inviteCode"), r.get("statusLabel"),
                            r.get("ownerUid"), r.get("ownerNick"), r.get("groupId"),
                            r.get("settledRounds"), r.get("createdAt"), r.get("lastRoundAt"));
                }
            }
        }
    }

    private List<Map<String, Object>> parseBankers(Object raw) {
        if (raw == null) return List.of();
        try {
            JsonNode arr = json.readTree(raw.toString());
            if (!arr.isArray()) return List.of();
            List<Map<String, Object>> out = new ArrayList<>();
            for (JsonNode n : arr) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("uid", n.path("uid").asLong(0));
                m.put("capital", n.has("capital") ? n.path("capital").asLong(0) : n.path("chips").asLong(0));
                out.add(m);
            }
            return out;
        } catch (Exception ignored) {
            return List.of();
        }
    }

    private List<Long> parseBankerUids(Object raw) {
        List<Long> ids = new ArrayList<>();
        for (var m : parseBankers(raw)) {
            ids.add(asLong(m.get("uid")));
        }
        return ids;
    }

    private static List<Map<String, Object>> safeList(List<Map<String, Object>> list) {
        return list == null ? List.of() : list;
    }

    private static long asLong(Object v) {
        if (v instanceof Number n) return n.longValue();
        if (v == null) return 0L;
        try { return Long.parseLong(v.toString().strip()); } catch (NumberFormatException ignored) { return 0L; }
    }

    private static Long asNullableLong(Object v) {
        if (v == null) return null;
        if (v instanceof Number n) return n.longValue();
        try { return Long.parseLong(v.toString().strip()); } catch (NumberFormatException ignored) { return null; }
    }

    private static boolean asBool(Object v) {
        if (v instanceof Boolean b) return b;
        if (v instanceof Number n) return n.intValue() != 0;
        return "true".equalsIgnoreCase(Objects.toString(v, ""));
    }

    private static LocalDateTime toLocalDateTime(Object v) {
        if (v instanceof LocalDateTime ldt) return ldt;
        if (v instanceof Timestamp ts) return ts.toLocalDateTime();
        return null;
    }

    private static String formatLocal(Object v) {
        LocalDateTime ldt = toLocalDateTime(v);
        return ldt == null ? "" : TS_FMT.format(ldt);
    }

    private static String formatUtcAsBeijing(LocalDateTime utc) {
        if (utc == null) return "";
        return TS_FMT.format(utc.toInstant(ZoneOffset.UTC).atZone(BUSINESS_ZONE));
    }

    private static String formatEpochMs(Long ms) {
        if (ms == null || ms <= 0L) return "";
        return TS_FMT.format(Instant.ofEpochMilli(ms).atZone(BUSINESS_ZONE));
    }
}
