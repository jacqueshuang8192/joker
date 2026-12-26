package com.j.joker.operations;

import static com.j.joker.operations.AgentDailyReports.BUSINESS_ZONE;
import static org.springframework.http.HttpStatus.BAD_REQUEST;

import com.j.joker.mapper.CrashDiagnosticsMapper;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * 客户端异常与 Lua 崩溃签名聚类诊断服务（纯零新表，仅限 system 权限调用，绝不触碰财务表）。
 */
@Component
class CrashDiagnosticsService {
    private static final Set<Integer> ALLOWED_HOURS = Set.of(24, 72, 168);
    private static final int SCAN_CAP = 10_000;
    private static final long CACHE_TTL_MS = 60_000L;
    private static final DateTimeFormatter TS_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final Map<Integer, String> LEVEL_NAMES = buildLevelNames();

    private static final Pattern LUA_PTR = Pattern.compile("\\b(table|userdata|function|thread):\\s*0x[0-9a-fA-F]+");
    private static final Pattern HEX_ADDR = Pattern.compile("0x[0-9a-fA-F]{4,}");
    private static final Pattern ISO_TS = Pattern.compile("\\d{4}[-/]\\d{1,2}[-/]\\d{1,2}[ T]\\d{1,2}:\\d{2}:\\d{2}(?:\\.\\d+)?");
    private static final Pattern IPV4 = Pattern.compile("\\b(?:\\d{1,3}\\.){3}\\d{1,3}(?::\\d{1,5})?\\b");
    private static final Pattern NAMED_ID = Pattern.compile("(?i)\\b(uid|userid|user_id|player|playerid|player_id|room|roomid|code|table|tid|activity|activityid|round|seq)\\s*([:=#])\\s*-?\\d+");
    private static final Pattern LONG_NUM = Pattern.compile("\\b\\d{5,}\\b");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    private record BaseCluster(
            String signatureHash,
            String signatureText,
            String sampleMsg,
            int type,
            int level,
            String gameName,
            long occurrences,
            long prevOccurrences,
            Double spikePct,
            String spikeBadge,
            int uniqueUids,
            List<Long> sampleUids,
            long latestId,
            Long latestValidUidId,
            String latestAt,
            String firstSeenAt) {}

    private record BaseSnapshot(
            long expiresAtMs,
            int windowHours,
            boolean truncated,
            String coverageSince,
            long totalEvents,
            int uniqueAffectedUids,
            long luaCrashCount,
            int spikingClusters,
            List<BaseCluster> clusters,
            List<Map<String, Object>> byLevel,
            List<Map<String, Object>> hourly24) {}

    private static final class ClusterAcc {
        final int type;
        final int level;
        final String signatureText;
        final String signatureHash;
        String sampleMsg = "";
        long occurrences;
        long prevOccurrences;
        final LinkedHashSet<Long> uniqueUids = new LinkedHashSet<>();
        long latestId;
        Long latestValidUidId;
        LocalDateTime latestAt;
        LocalDateTime firstSeenAt;

        ClusterAcc(int type, int level, String signatureText, String signatureHash) {
            this.type = type;
            this.level = level;
            this.signatureText = signatureText;
            this.signatureHash = signatureHash;
        }
    }

    private final CrashDiagnosticsMapper mapper;
    private final Map<String, BaseSnapshot> cache = new ConcurrentHashMap<>();

    CrashDiagnosticsService(CrashDiagnosticsMapper mapper) {
        this.mapper = mapper;
    }

    private static Map<Integer, String> buildLevelNames() {
        Map<Integer, String> m = new LinkedHashMap<>();
        m.put(0, "大厅/通用");
        for (var g : OperationsGameCatalog.definitions(Map.of())) {
            m.put(g.level(), g.name());
        }
        return Collections.unmodifiableMap(m);
    }

    static void validateParams(int windowHours, Integer msgType, Integer level) {
        if (!ALLOWED_HOURS.contains(windowHours)) {
            throw new ResponseStatusException(BAD_REQUEST, "异常聚类窗口仅支持 24、72 或 168 小时");
        }
        if (msgType != null && (msgType < 0 || msgType > 100)) {
            throw new ResponseStatusException(BAD_REQUEST, "异常分类参数无效");
        }
        if (level != null && (level < 0 || level > 999_999)) {
            throw new ResponseStatusException(BAD_REQUEST, "游戏 Level 参数无效");
        }
    }

    /** 将动态堆栈/异常日志归一化为确定性签名（剔除 UID、房号、内存地址、时间戳、IP 与长数字噪声）。 */
    static String normalizeSignature(String rawMsg) {
        if (rawMsg == null || rawMsg.isBlank()) return "(空日志内容)";
        String[] lines = rawMsg.replace('\r', '\n').split("\n");
        String picked = "";
        for (String line : lines) {
            String t = line.strip();
            if (!t.isEmpty() && !t.equals("stack traceback:")) {
                picked = t;
                break;
            }
        }
        if (picked.isEmpty()) picked = rawMsg.strip();
        String s = LUA_PTR.matcher(picked).replaceAll("$1:<PTR>");
        s = ISO_TS.matcher(s).replaceAll("<TS>");
        s = HEX_ADDR.matcher(s).replaceAll("<HEX>");
        s = IPV4.matcher(s).replaceAll("<IP>");
        s = NAMED_ID.matcher(s).replaceAll("$1$2<ID>");
        s = LONG_NUM.matcher(s).replaceAll("<NUM>");
        s = WHITESPACE.matcher(s).replaceAll(" ").strip();
        if (s.length() > 140) s = s.substring(0, 140) + "…";
        return s.isEmpty() ? "(空日志内容)" : s;
    }

    static String signatureHash(int type, int level, String signatureText) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] dig = md.digest((type + "|" + level + "|" + signatureText).getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(12);
            for (int i = 0; i < 6; i++) {
                sb.append(String.format(Locale.ROOT, "%02x", dig[i] & 0xFF));
            }
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString((type + "|" + level + "|" + signatureText).hashCode());
        }
    }

    static String classifySpikeBadge(long current, long previous, Double spikePct) {
        if (previous <= 0L) {
            return current >= 3L ? "NEW" : "STABLE";
        }
        if (spikePct != null && spikePct >= 100.0 && current >= 3L) return "SPIKE";
        if (spikePct != null && spikePct >= 50.0) return "RISING";
        return "STABLE";
    }

    Map<String, Object> diagnose(int windowHours, Integer msgType, Integer level, boolean refresh,
                                 boolean canTickets, boolean canPlayers, int topLimit) {
        validateParams(windowHours, msgType, level);
        BaseSnapshot base = loadOrBuildBase(windowHours, msgType, level, refresh);

        int cap = Math.max(1, Math.min(topLimit, 100));
        List<BaseCluster> slice = base.clusters().size() > cap
                ? base.clusters().subList(0, cap)
                : base.clusters();

        // 按调用方权限动态补充工单联动与样本玩家昵称，绝不在缓存中跨权限泄露
        Map<Long, Map<String, Object>> caseBySourceId = new HashMap<>();
        if (canTickets && !slice.isEmpty()) {
            Set<Long> sourceIds = new LinkedHashSet<>();
            for (var c : slice) {
                if (c.latestId() > 0L) sourceIds.add(c.latestId());
                if (c.latestValidUidId() != null && c.latestValidUidId() > 0L) sourceIds.add(c.latestValidUidId());
            }
            if (!sourceIds.isEmpty()) {
                for (var r : safeList(mapper.lookupCasesByGameMessageIds(sourceIds))) {
                    long sid = asLong(r.get("source_id"));
                    if (sid > 0L) caseBySourceId.put(sid, r);
                }
            }
        }

        Map<Long, Map<String, Object>> userByUid = new HashMap<>();
        if (canPlayers && !slice.isEmpty()) {
            Set<Long> sampleUids = new LinkedHashSet<>();
            for (var c : slice) {
                for (long uid : c.sampleUids()) {
                    if (sampleUids.size() >= 100) break;
                    sampleUids.add(uid);
                }
            }
            if (!sampleUids.isEmpty()) {
                for (var u : safeList(mapper.lookupUsersByIds(sampleUids))) {
                    long uid = asLong(u.get("uid"));
                    if (uid > 0L) userByUid.put(uid, u);
                }
            }
        }

        List<Map<String, Object>> clustersOut = new ArrayList<>(slice.size());
        for (var c : slice) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("signatureHash", c.signatureHash());
            m.put("signatureText", c.signatureText());
            m.put("sampleMsg", c.sampleMsg());
            m.put("type", c.type());
            m.put("typeLabel", typeLabel(c.type()));
            m.put("level", c.level());
            m.put("gameName", c.gameName());
            m.put("occurrences", c.occurrences());
            m.put("prevOccurrences", c.prevOccurrences());
            m.put("spikePct", c.spikePct());
            m.put("spikeBadge", c.spikeBadge());
            m.put("uniqueUids", c.uniqueUids());
            m.put("latestId", c.latestId());
            m.put("latestValidUidId", c.latestValidUidId());
            m.put("latestAt", c.latestAt());
            m.put("firstSeenAt", c.firstSeenAt());
            if (canPlayers) {
                List<Map<String, Object>> players = new ArrayList<>(c.sampleUids().size());
                for (long uid : c.sampleUids()) {
                    var u = userByUid.get(uid);
                    Map<String, Object> pm = new LinkedHashMap<>();
                    pm.put("uid", uid);
                    pm.put("nickName", u == null ? "" : Objects.toString(u.get("nick_name"), ""));
                    pm.put("state", u == null ? "1" : Objects.toString(u.get("state"), "1"));
                    players.add(pm);
                }
                m.put("samplePlayers", players);
            } else {
                m.put("sampleUids", c.sampleUids());
            }
            if (canTickets) {
                Map<String, Object> linked = c.latestValidUidId() != null ? caseBySourceId.get(c.latestValidUidId()) : null;
                if (linked == null) linked = caseBySourceId.get(c.latestId());
                m.put("linkedCaseId", linked == null ? null : asLong(linked.get("id")));
                m.put("linkedCaseState", linked == null ? null : Objects.toString(linked.get("state"), ""));
            }
            clustersOut.add(m);
        }

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("totalEvents", base.totalEvents());
        summary.put("uniqueAffectedUids", base.uniqueAffectedUids());
        summary.put("signatureCount", base.clusters().size());
        summary.put("luaCrashCount", base.luaCrashCount());
        summary.put("spikingClusters", base.spikingClusters());
        summary.put("truncated", base.truncated());
        summary.put("coverageSince", base.coverageSince());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("windowHours", windowHours);
        out.put("msgType", msgType);
        out.put("level", level);
        out.put("canTickets", canTickets);
        out.put("canPlayers", canPlayers);
        out.put("summary", summary);
        out.put("clusters", clustersOut);
        out.put("byLevel", base.byLevel());
        out.put("hourly24", base.hourly24());
        return out;
    }

    private BaseSnapshot loadOrBuildBase(int windowHours, Integer msgType, Integer level, boolean refresh) {
        String key = windowHours + ":" + Objects.toString(msgType, "*") + ":" + Objects.toString(level, "*");
        long nowMs = System.currentTimeMillis();
        if (!refresh) {
            BaseSnapshot hit = cache.get(key);
            if (hit != null && hit.expiresAtMs() > nowMs) return hit;
        }

        LocalDateTime nowLocal = LocalDateTime.ofInstant(Instant.ofEpochMilli(nowMs), BUSINESS_ZONE);
        LocalDateTime curStart = nowLocal.minusHours(windowHours);
        LocalDateTime prevStart = nowLocal.minusHours(windowHours * 2L);
        LocalDateTime hourlyStart = nowLocal.minusHours(24);

        List<Map<String, Object>> raw = safeList(mapper.listRecentMessages(SCAN_CAP));
        LocalDateTime oldestScanned = null;
        for (var r : raw) {
            LocalDateTime dt = toLocalDateTime(r.get("date"));
            if (dt != null && (oldestScanned == null || dt.isBefore(oldestScanned))) {
                oldestScanned = dt;
            }
        }
        boolean truncated = raw.size() >= SCAN_CAP && oldestScanned != null && oldestScanned.isAfter(prevStart);

        Map<String, ClusterAcc> bySig = new HashMap<>();
        Set<Long> globalUids = new HashSet<>();
        Map<Integer, long[]> levelCounts = new HashMap<>(); // [events, luaCrashes]
        long[] hourlyCounts = new long[24];
        long totalEvents = 0L;
        long luaCrashCount = 0L;

        for (var r : raw) {
            int t = (int) asLong(r.get("type"));
            int lvl = (int) asLong(r.get("level"));
            if (msgType != null && t != msgType) continue;
            if (level != null && lvl != level) continue;
            LocalDateTime dt = toLocalDateTime(r.get("date"));
            if (dt == null || dt.isBefore(prevStart)) continue;

            boolean inCurrent = !dt.isBefore(curStart);
            String msg = Objects.toString(r.get("msg"), "");
            String sig = normalizeSignature(msg);
            String hash = signatureHash(t, lvl, sig);
            String clusterKey = t + "|" + lvl + "|" + hash;

            ClusterAcc acc = bySig.computeIfAbsent(clusterKey, k -> new ClusterAcc(t, lvl, sig, hash));
            long id = asLong(r.get("id"));
            long uid = asLong(r.get("uid"));

            if (inCurrent) {
                acc.occurrences++;
                totalEvents++;
                if (t == 2) luaCrashCount++;
                if (uid > 0L) {
                    globalUids.add(uid);
                    acc.uniqueUids.add(uid);
                    if (acc.latestValidUidId == null || id > acc.latestValidUidId) {
                        acc.latestValidUidId = id;
                    }
                }
                if (id > acc.latestId) {
                    acc.latestId = id;
                    acc.sampleMsg = msg.length() > 1200 ? msg.substring(0, 1200) + "…" : msg;
                }
                if (acc.latestAt == null || dt.isAfter(acc.latestAt)) acc.latestAt = dt;
                if (acc.firstSeenAt == null || dt.isBefore(acc.firstSeenAt)) acc.firstSeenAt = dt;

                long[] lc = levelCounts.computeIfAbsent(lvl, k -> new long[2]);
                lc[0]++;
                if (t == 2) lc[1]++;

                if (!dt.isBefore(hourlyStart)) {
                    int h = dt.getHour();
                    if (h >= 0 && h < 24) hourlyCounts[h]++;
                }
            } else {
                acc.prevOccurrences++;
            }
        }

        List<BaseCluster> clusters = new ArrayList<>();
        int spiking = 0;
        for (var acc : bySig.values()) {
            if (acc.occurrences <= 0L) continue;
            Double spikePct = acc.prevOccurrences > 0L
                    ? BigDecimal.valueOf((acc.occurrences - acc.prevOccurrences) * 100.0 / acc.prevOccurrences)
                            .setScale(1, RoundingMode.HALF_UP).doubleValue()
                    : (acc.occurrences > 0L ? null : 0.0);
            String badge = classifySpikeBadge(acc.occurrences, acc.prevOccurrences, spikePct);
            if ("NEW".equals(badge) || "SPIKE".equals(badge)) spiking++;
            List<Long> samples = new ArrayList<>(5);
            for (long u : acc.uniqueUids) {
                samples.add(u);
                if (samples.size() >= 5) break;
            }
            clusters.add(new BaseCluster(
                    acc.signatureHash,
                    acc.signatureText,
                    acc.sampleMsg,
                    acc.type,
                    acc.level,
                    LEVEL_NAMES.getOrDefault(acc.level, "玩法 " + acc.level),
                    acc.occurrences,
                    acc.prevOccurrences,
                    spikePct,
                    badge,
                    acc.uniqueUids.size(),
                    List.copyOf(samples),
                    acc.latestId,
                    acc.latestValidUidId,
                    acc.latestAt == null ? "" : TS_FMT.format(acc.latestAt),
                    acc.firstSeenAt == null ? "" : TS_FMT.format(acc.firstSeenAt)));
        }
        clusters.sort(Comparator.comparingInt(BaseCluster::uniqueUids).reversed()
                .thenComparing(Comparator.comparingLong(BaseCluster::occurrences).reversed())
                .thenComparing(Comparator.comparingLong(BaseCluster::latestId).reversed()));

        List<Map<String, Object>> byLevel = new ArrayList<>();
        levelCounts.entrySet().stream()
                .sorted((a, b) -> Long.compare(b.getValue()[0], a.getValue()[0]))
                .limit(15)
                .forEach(e -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("level", e.getKey());
                    m.put("gameName", LEVEL_NAMES.getOrDefault(e.getKey(), "玩法 " + e.getKey()));
                    m.put("events", e.getValue()[0]);
                    m.put("luaCrashes", e.getValue()[1]);
                    byLevel.add(m);
                });

        List<Map<String, Object>> hourly24 = new ArrayList<>(24);
        for (int h = 0; h < 24; h++) {
            hourly24.add(Map.of(
                    "hour", h,
                    "label", String.format(Locale.ROOT, "%02d:00", h),
                    "events", hourlyCounts[h]));
        }

        BaseSnapshot snap = new BaseSnapshot(
                nowMs + CACHE_TTL_MS,
                windowHours,
                truncated,
                oldestScanned == null ? "" : TS_FMT.format(oldestScanned),
                totalEvents,
                globalUids.size(),
                luaCrashCount,
                spiking,
                List.copyOf(clusters),
                List.copyOf(byLevel),
                List.copyOf(hourly24));
        cache.entrySet().removeIf(e -> e.getValue().expiresAtMs() <= nowMs);
        if (cache.size() >= 64) cache.clear();
        cache.put(key, snap);
        return snap;
    }

    @SuppressWarnings("unchecked")
    void writeCsv(OutputStream out, Map<String, Object> data) throws IOException {
        CsvExport.writeRow(out, "签名摘要", "异常分类", "场次Level", "玩法", "当前次数", "上期次数",
                "环比涨幅(%)", "趋势标记", "影响UID数", "代表日志ID", "最近上报时间", "示例堆栈");
        for (var r : (List<Map<String, Object>>) data.getOrDefault("clusters", List.of())) {
            String sample = Objects.toString(r.get("sampleMsg"), "").replace('\r', ' ').replace('\n', ' ');
            if (sample.length() > 300) sample = sample.substring(0, 300) + "…";
            CsvExport.writeRow(out,
                    r.get("signatureText"),
                    r.get("typeLabel"),
                    r.get("level"),
                    r.get("gameName"),
                    r.get("occurrences"),
                    r.get("prevOccurrences"),
                    r.get("spikePct"),
                    r.get("spikeBadge"),
                    r.get("uniqueUids"),
                    r.get("latestId"),
                    r.get("latestAt"),
                    sample);
        }
    }

    private static String typeLabel(int t) {
        return switch (t) {
            case 1 -> "协议/业务异常";
            case 2 -> "Lua脚本崩溃";
            default -> "类型 " + t;
        };
    }

    private static LocalDateTime toLocalDateTime(Object v) {
        if (v instanceof LocalDateTime ldt) return ldt;
        if (v instanceof Timestamp ts) return ts.toLocalDateTime();
        if (v instanceof java.util.Date d) return LocalDateTime.ofInstant(d.toInstant(), BUSINESS_ZONE);
        return null;
    }

    private static long asLong(Object v) { return v instanceof Number n ? n.longValue() : 0L; }
    private static <T> List<T> safeList(List<T> l) { return l == null ? List.of() : l; }
}
