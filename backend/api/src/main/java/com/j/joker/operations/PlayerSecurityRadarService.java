package com.j.joker.operations;

import com.j.joker.mapper.PlayerSecurityRadarMapper;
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
 * 玩家账号安全卫生、认证通道故障（微信中转/短信验证码锁定）与多端登录异常雷达服务。
 * 严格零新表、零财务表、零敏感哈希或明文手机号输出，100% support 安全。
 */
@Service
public class PlayerSecurityRadarService {
    private static final ZoneId BUSINESS_ZONE = AgentDailyReports.BUSINESS_ZONE;
    private static final DateTimeFormatter TS_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final Set<Integer> ALLOWED_DAYS = Set.of(7, 14, 30);
    private static final Set<String> ALLOWED_SECTIONS = Set.of("hygiene", "authFailures", "loginAnomalies", "interventions");
    private static final int LOGIN_SCAN_LIMIT = 20_000;
    private static final int REG_UID_LIMIT = 5_000;
    private static final int RELAY_LIMIT = 2_000;
    private static final int PHONE_CHALLENGE_LIMIT = 500;
    private static final int AUDIT_LIMIT = 5_000;
    private static final long CACHE_TTL_MS = 60_000L;

    private final PlayerSecurityRadarMapper mapper;
    private final ConcurrentHashMap<String, CacheEntry> cache = new ConcurrentHashMap<>();

    private record CacheEntry(long expiresAtMs, Map<String, Object> data) {}

    public PlayerSecurityRadarService(PlayerSecurityRadarMapper mapper) {
        this.mapper = mapper;
    }

    public static void validateCsvSection(String section) {
        if (section == null || !ALLOWED_SECTIONS.contains(section.strip())) {
            throw new ResponseStatusException(BAD_REQUEST, "导出维度仅支持 hygiene、authFailures、loginAnomalies 或 interventions");
        }
    }

    public Map<String, Object> analyze(int days, boolean refresh) {
        if (!ALLOWED_DAYS.contains(days)) {
            throw new ResponseStatusException(BAD_REQUEST, "统计窗口仅支持 7、14 或 30 天");
        }
        String cacheKey = String.valueOf(days);
        long nowMs = System.currentTimeMillis();
        if (!refresh) {
            CacheEntry hit = cache.get(cacheKey);
            if (hit != null && hit.expiresAtMs() > nowMs) return hit.data();
        }

        LocalDate today = LocalDate.now(BUSINESS_ZONE);
        LocalDate fromDay = today.minusDays(days - 1L);
        long fromSec = AgentDailyReports.start(fromDay);
        LocalDateTime sinceLocal = fromDay.atStartOfDay();
        LocalDateTime nowBj = LocalDateTime.now(BUSINESS_ZONE);
        LocalDateTime last24h = nowBj.minusHours(24);

        // 1. 登录流水与新注册样本汇聚（PK 尾窗封顶）
        List<Map<String, Object>> loginRows = safeList(mapper.listRecentLoginHistory(sinceLocal, LOGIN_SCAN_LIMIT));
        boolean loginSampleTruncated = loginRows.size() >= LOGIN_SCAN_LIMIT;
        List<Long> regUids = mapper.listRecentRegisteredUids(sinceLocal, REG_UID_LIMIT);
        if (regUids == null) regUids = List.of();

        Map<Long, Integer> totalLoginsByUid = new HashMap<>();
        Map<Long, Integer> logins24hByUid = new HashMap<>();
        Map<Long, Set<Integer>> devicesByUid = new HashMap<>();
        Map<Long, LocalDateTime> lastLoginEventByUid = new HashMap<>();

        for (var lr : loginRows) {
            long uid = asLong(lr.get("uid"));
            if (uid <= 0L) continue;
            totalLoginsByUid.merge(uid, 1, Integer::sum);
            int dev = (int) asLong(lr.get("device"));
            if (dev > 0) devicesByUid.computeIfAbsent(uid, k -> new LinkedHashSet<>()).add(dev);
            LocalDateTime lt = toLocalDateTime(lr.get("login_time"));
            if (lt != null) {
                if (!lt.isBefore(last24h)) logins24hByUid.merge(uid, 1, Integer::sum);
                lastLoginEventByUid.merge(uid, lt, (a, b) -> a.isAfter(b) ? a : b);
            }
        }

        // 2. 玩家安全处置审计（仅 6 类玩家账号动作）
        List<Map<String, Object>> auditEvents = safeList(mapper.listPlayerSecurityAuditEvents(fromSec, AUDIT_LIMIT));
        Map<Long, Integer> interventionCountByUid = new HashMap<>();
        Map<Long, Set<String>> interventionActionsByUid = new HashMap<>();
        Map<Long, Long> latestInterventionSecByUid = new HashMap<>();
        Map<Long, String> latestOperatorByUid = new HashMap<>();
        Map<String, Long> auditActionCounts = new LinkedHashMap<>();

        for (var ev : auditEvents) {
            String action = Objects.toString(ev.get("action"), "").strip();
            auditActionCounts.merge(action, 1L, Long::sum);
            Long uid = extractUid(Objects.toString(ev.get("subject"), ""));
            if (uid == null) continue;
            interventionCountByUid.merge(uid, 1, Integer::sum);
            interventionActionsByUid.computeIfAbsent(uid, k -> new LinkedHashSet<>()).add(action);
            long sec = asLong(ev.get("created_sec"));
            Long prevSec = latestInterventionSecByUid.get(uid);
            if (prevSec == null || sec > prevSec) {
                latestInterventionSecByUid.put(uid, sec);
                latestOperatorByUid.put(uid, Objects.toString(ev.get("operator_name"), ""));
            }
        }

        // 3. 活跃手机短信挑战与微信中转通道故障
        List<Map<String, Object>> phoneChallenges = safeList(mapper.listActivePhoneChallenges(PHONE_CHALLENGE_LIMIT));
        List<Map<String, Object>> relayFlows = safeList(mapper.listWechatRelayFlows(fromSec, RELAY_LIMIT));
        Map<String, Object> wechatSummary = safeMap(mapper.summarizeWechatAccounts());

        long phoneLockedCount = 0L;
        long phoneHighFailCount = 0L;
        List<Map<String, Object>> phoneFailRows = new ArrayList<>();
        for (var pc : phoneChallenges) {
            long uid = asLong(pc.get("uid"));
            int fails = (int) asLong(pc.get("failures"));
            if (fails >= 5) phoneLockedCount++;
            if (fails >= 3) {
                phoneHighFailCount++;
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("channel", "短信验证码");
                row.put("uid", uid);
                row.put("failures", fails);
                row.put("status", fails >= 5 ? "locked" : "warning");
                row.put("statusLabel", fails >= 5 ? "已锁定(≥5次)" : "高失败(≥3次)");
                row.put("detail", "短信验证连续失败 " + fails + " 次");
                row.put("occurredAt", formatTime(pc.get("issued_at")));
                phoneFailRows.add(row);
            }
        }

        long relayTotal = relayFlows.size();
        long relayCompleted = 0L;
        long relayFailed = 0L;
        long relayPending = 0L;
        long relayExpired = 0L;
        Map<String, long[]> relayErrorClusters = new LinkedHashMap<>(); // errMsg -> [count, latestSec]
        for (var rf : relayFlows) {
            String st = Objects.toString(rf.get("status"), "pending").strip().toLowerCase(Locale.ROOT);
            switch (st) {
                case "completed", "done", "bound", "success" -> relayCompleted++;
                case "failed", "error", "rejected" -> relayFailed++;
                case "expired" -> relayExpired++;
                default -> {
                    LocalDateTime exp = toLocalDateTime(rf.get("expires_at"));
                    if (exp != null && !exp.isAfter(nowBj)) {
                        relayExpired++;
                    } else {
                        relayPending++;
                    }
                }
            }
            String err = Objects.toString(rf.get("error_message"), "").strip();
            if (!err.isEmpty() || "failed".equals(st) || "error".equals(st)) {
                String key = err.isEmpty() ? ("状态:" + st) : (err.length() > 96 ? err.substring(0, 96) : err);
                long sec = asLong(rf.get("created_sec"));
                long[] stat = relayErrorClusters.computeIfAbsent(key, k -> new long[]{0L, 0L});
                stat[0]++;
                if (sec > stat[1]) stat[1] = sec;
            }
        }

        List<Map<String, Object>> authFailureRows = new ArrayList<>(phoneFailRows);
        for (var e : relayErrorClusters.entrySet()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("channel", "微信中转登录/绑定");
            row.put("uid", null);
            row.put("failures", e.getValue()[0]);
            row.put("status", e.getValue()[0] >= 5L ? "locked" : "warning");
            row.put("statusLabel", "中转报错聚类");
            row.put("detail", e.getKey());
            row.put("occurredAt", formatEpoch(e.getValue()[1]));
            authFailureRows.add(row);
        }
        authFailureRows.sort(Comparator.comparingLong((Map<String, Object> r) -> asLong(r.get("failures"))).reversed());

        // 4. 聚合 UID 集合并批量查主档（O(N) 主键分块）
        Set<Long> sampleUids = new LinkedHashSet<>();
        sampleUids.addAll(totalLoginsByUid.keySet());
        sampleUids.addAll(regUids);
        sampleUids.addAll(interventionCountByUid.keySet());
        for (var pc : phoneChallenges) {
            long uid = asLong(pc.get("uid"));
            if (uid > 0L) sampleUids.add(uid);
        }

        Map<Long, Map<String, Object>> profiles = new HashMap<>();
        if (!sampleUids.isEmpty()) {
            List<Long> idList = new ArrayList<>(sampleUids);
            for (int i = 0; i < idList.size(); i += 500) {
                for (var p : safeList(mapper.lookupPlayerSecurityProfiles(idList.subList(i, Math.min(i + 500, idList.size()))))) {
                    profiles.put(asLong(p.get("uid")), p);
                }
            }
        }

        // 5. 账号认证因子卫生统计 + 无保护单因子高危清单
        long sampledRealPlayers = 0L;
        long multiFactorPlayers = 0L;
        long usernameOnlyProtected = 0L;
        long wechatOnlyCount = 0L;
        long phoneOnlyCount = 0L;
        long unprotectedSingleFactor = 0L;
        long withRecoveryCode = 0L;
        long withPhoneBound = 0L;
        long withWechatBound = 0L;

        List<Map<String, Object>> loginAnomalyRows = new ArrayList<>();
        for (var entry : profiles.entrySet()) {
            long uid = entry.getKey();
            var p = entry.getValue();
            if (asLong(p.get("is_robot")) != 0L || asLong(p.get("deprecated")) != 0L) continue;
            sampledRealPlayers++;
            boolean hasUser = asLong(p.get("has_username")) > 0L;
            boolean hasRec = asLong(p.get("has_recovery_code")) > 0L;
            boolean hasPhone = asLong(p.get("phone_bound")) > 0L;
            boolean hasWx = asLong(p.get("wechat_bound")) > 0L;
            int factors = (hasUser ? 1 : 0) + (hasPhone ? 1 : 0) + (hasWx ? 1 : 0);

            if (hasRec) withRecoveryCode++;
            if (hasPhone) withPhoneBound++;
            if (hasWx) withWechatBound++;
            if (factors >= 2) {
                multiFactorPlayers++;
            } else if (hasUser) {
                if (hasRec) {
                    usernameOnlyProtected++;
                } else {
                    unprotectedSingleFactor++;
                }
            } else if (hasWx) {
                wechatOnlyCount++;
            } else if (hasPhone) {
                phoneOnlyCount++;
            } else {
                unprotectedSingleFactor++;
            }

            // 登录脉冲 / 多端跳变 / 注册与最近登录 IP 漂移叠加处置
            int totalLogins = totalLoginsByUid.getOrDefault(uid, 0);
            int logins24h = logins24hByUid.getOrDefault(uid, 0);
            int devCount = devicesByUid.getOrDefault(uid, Set.of()).size();
            String regIp = Objects.toString(p.get("register_ip"), "").strip();
            String lastIp = Objects.toString(p.get("last_logon_ip"), "").strip();
            boolean ipDrift = !regIp.isEmpty() && !lastIp.isEmpty() && !regIp.equals(lastIp);
            int interventions = interventionCountByUid.getOrDefault(uid, 0);

            boolean multiDevice = devCount >= 2;
            boolean burst24h = logins24h >= 20 || totalLogins >= 60;
            boolean highRiskDrift = ipDrift && interventions > 0;
            if (!multiDevice && !burst24h && !highRiskDrift) continue;

            List<String> flags = new ArrayList<>();
            if (multiDevice) flags.add("多端设备(" + devCount + "类)");
            if (burst24h) flags.add("高频登录(24h:" + logins24h + "/窗口:" + totalLogins + ")");
            if (highRiskDrift) flags.add("IP漂移+安全处置");
            if (hasUser && !hasRec && !hasPhone && !hasWx) flags.add("无恢复因子");

            String risk = (burst24h || (multiDevice && interventions > 0)) ? "high" : "medium";
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("uid", uid);
            row.put("nickName", Objects.toString(p.get("nick_name"), ""));
            row.put("banned", !"1".equals(Objects.toString(p.get("state"), "1")));
            row.put("windowLogins", totalLogins);
            row.put("logins24h", logins24h);
            row.put("distinctDevices", devCount);
            row.put("registerIp", regIp);
            row.put("lastLogonIp", lastIp);
            row.put("ipDrift", ipDrift);
            row.put("interventionCount", interventions);
            row.put("flags", String.join(" · ", flags));
            row.put("risk", risk);
            row.put("riskLabel", "high".equals(risk) ? "高风险" : "关注");
            row.put("lastLoginAt", formatTime(lastLoginEventByUid.getOrDefault(uid, toLocalDateTime(p.get("last_login")))));
            loginAnomalyRows.add(row);
        }
        loginAnomalyRows.sort(Comparator.comparingInt((Map<String, Object> r) -> "high".equals(r.get("risk")) ? 0 : 1)
                .thenComparing(Comparator.comparingInt((Map<String, Object> r) -> (int) asLong(r.get("logins24h"))).reversed())
                .thenComparing(Comparator.comparingInt((Map<String, Object> r) -> (int) asLong(r.get("distinctDevices"))).reversed()));
        if (loginAnomalyRows.size() > 150) loginAnomalyRows = new ArrayList<>(loginAnomalyRows.subList(0, 150));

        // 6. 账号认证因子分层汇总表
        List<Map<String, Object>> hygieneRows = List.of(
                hygieneRow("multi_factor", "多因子保护（≥2种认证方式）", multiFactorPlayers, sampledRealPlayers, "healthy", "良好"),
                hygieneRow("username_only_protected", "仅用户名（已设恢复码）", usernameOnlyProtected, sampledRealPlayers, "info", "基础受保护"),
                hygieneRow("unprotected_single", "单因子无恢复保护（高找回风险）", unprotectedSingleFactor, sampledRealPlayers, unprotectedSingleFactor > 0L ? "warn" : "healthy", "需引导绑定"),
                hygieneRow("wechat_only", "仅微信登录（未绑手机/用户名）", wechatOnlyCount, sampledRealPlayers, "info", "单通道"),
                hygieneRow("phone_only", "仅手机登录", phoneOnlyCount, sampledRealPlayers, "info", "单通道")
        );

        // 7. 账号安全处置复盘清单（按处置频次降序，突出反复重置/解绑/踢线账号）
        List<Map<String, Object>> interventionRows = new ArrayList<>();
        for (var e : interventionCountByUid.entrySet()) {
            long uid = e.getKey();
            int cnt = e.getValue();
            var p = profiles.get(uid);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("uid", uid);
            row.put("nickName", p == null ? "" : Objects.toString(p.get("nick_name"), ""));
            row.put("banned", p != null && !"1".equals(Objects.toString(p.get("state"), "1")));
            row.put("interventionCount", cnt);
            row.put("actions", String.join(" / ", interventionActionsByUid.getOrDefault(uid, Set.of())));
            row.put("lastOperator", latestOperatorByUid.getOrDefault(uid, ""));
            row.put("lastActionAt", formatEpoch(latestInterventionSecByUid.getOrDefault(uid, 0L)));
            row.put("repeatAlert", cnt >= 2);
            interventionRows.add(row);
        }
        interventionRows.sort(Comparator.comparingInt((Map<String, Object> r) -> (int) asLong(r.get("interventionCount"))).reversed()
                .thenComparing(Comparator.comparing((Map<String, Object> r) -> Objects.toString(r.get("lastActionAt"), "")).reversed()));
        if (interventionRows.size() > 150) interventionRows = new ArrayList<>(interventionRows.subList(0, 150));

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("days", days);
        summary.put("fromDay", fromDay.toString());
        summary.put("untilDay", today.toString());
        summary.put("sampledRealPlayers", sampledRealPlayers);
        summary.put("loginSampleSize", loginRows.size());
        summary.put("loginSampleTruncated", loginSampleTruncated);
        summary.put("multiFactorPct", pct(multiFactorPlayers, sampledRealPlayers));
        summary.put("unprotectedSingleFactor", unprotectedSingleFactor);
        summary.put("recoveryCodePct", pct(withRecoveryCode, sampledRealPlayers));
        summary.put("phoneBoundPct", pct(withPhoneBound, sampledRealPlayers));
        summary.put("wechatBoundPct", pct(withWechatBound, sampledRealPlayers));
        summary.put("wechatBoundAccounts", asLong(wechatSummary.get("bound_accounts")));
        summary.put("wechatOrphanReservations", asLong(wechatSummary.get("orphan_reservations")));
        summary.put("relayTotal", relayTotal);
        summary.put("relayCompleted", relayCompleted);
        summary.put("relayFailed", relayFailed);
        summary.put("relayPending", relayPending);
        summary.put("relayExpired", relayExpired);
        summary.put("relayFailRatePct", pct(relayFailed, relayTotal));
        summary.put("phoneLockedCount", phoneLockedCount);
        summary.put("phoneHighFailCount", phoneHighFailCount);
        summary.put("loginAnomalyCount", loginAnomalyRows.size());
        summary.put("highRiskLoginAnomalies", loginAnomalyRows.stream().filter(r -> "high".equals(r.get("risk"))).count());
        summary.put("interventionEvents", auditEvents.size());
        summary.put("repeatInterventionPlayers", interventionRows.stream().filter(r -> Boolean.TRUE.equals(r.get("repeatAlert"))).count());

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("generatedAt", TS_FMT.format(nowBj));
        result.put("summary", summary);
        result.put("hygiene", hygieneRows);
        result.put("authFailures", authFailureRows);
        result.put("loginAnomalies", loginAnomalyRows);
        result.put("interventions", interventionRows);

        if (cache.size() >= 32) cache.clear();
        cache.put(cacheKey, new CacheEntry(nowMs + CACHE_TTL_MS, result));
        return result;
    }

    @SuppressWarnings("unchecked")
    public void writeCsv(OutputStream out, String section, Map<String, Object> data) throws IOException {
        validateCsvSection(section);
        switch (section.strip()) {
            case "hygiene" -> {
                CsvExport.writeRow(out, "认证卫生分类", "玩家数", "占抽样活跃真人(%)", "状态判定");
                for (var r : (List<Map<String, Object>>) data.getOrDefault("hygiene", List.of())) {
                    CsvExport.writeRow(out, r.get("label"), r.get("playerCount"), r.get("sharePct"), r.get("statusLabel"));
                }
            }
            case "authFailures" -> {
                CsvExport.writeRow(out, "认证通道", "玩家UID", "失败/触发次数", "告警状态", "错误详情", "发生时间");
                for (var r : (List<Map<String, Object>>) data.getOrDefault("authFailures", List.of())) {
                    CsvExport.writeRow(out, r.get("channel"), r.get("uid") == null ? "" : r.get("uid"),
                            r.get("failures"), r.get("statusLabel"), r.get("detail"), r.get("occurredAt"));
                }
            }
            case "loginAnomalies" -> {
                CsvExport.writeRow(out, "玩家UID", "昵称", "账号状态", "窗口登录数", "24h登录数",
                        "设备类型数", "注册IP", "最近登录IP", "安全处置次数", "异常标签", "风险级别", "最近登录时间");
                for (var r : (List<Map<String, Object>>) data.getOrDefault("loginAnomalies", List.of())) {
                    CsvExport.writeRow(out, r.get("uid"), r.get("nickName"),
                            Boolean.TRUE.equals(r.get("banned")) ? "封禁" : "正常",
                            r.get("windowLogins"), r.get("logins24h"), r.get("distinctDevices"),
                            r.get("registerIp"), r.get("lastLogonIp"), r.get("interventionCount"),
                            r.get("flags"), r.get("riskLabel"), r.get("lastLoginAt"));
                }
            }
            default -> {
                CsvExport.writeRow(out, "玩家UID", "昵称", "账号状态", "窗口处置次数", "涉及动作",
                        "最近经办人", "最近处置时间", "重复处置预警");
                for (var r : (List<Map<String, Object>>) data.getOrDefault("interventions", List.of())) {
                    CsvExport.writeRow(out, r.get("uid"), r.get("nickName"),
                            Boolean.TRUE.equals(r.get("banned")) ? "封禁" : "正常",
                            r.get("interventionCount"), r.get("actions"), r.get("lastOperator"),
                            r.get("lastActionAt"), Boolean.TRUE.equals(r.get("repeatAlert")) ? "是" : "否");
                }
            }
        }
    }

    private static Map<String, Object> hygieneRow(String key, String label, long cnt, long total, String status, String statusLabel) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("key", key);
        m.put("label", label);
        m.put("playerCount", cnt);
        m.put("sharePct", pct(cnt, total));
        m.put("status", status);
        m.put("statusLabel", statusLabel);
        return m;
    }

    static Long extractUid(String subject) {
        if (subject == null || subject.isBlank()) return null;
        String s = subject.strip();
        if (s.matches("[1-9][0-9]{0,17}")) return Long.parseLong(s);
        var matcher = java.util.regex.Pattern.compile("(?:UID|玩家)\\s*[:#]?\\s*([1-9][0-9]{0,17})", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(s);
        return matcher.find() ? Long.parseLong(matcher.group(1)) : null;
    }

    private static String formatEpoch(long sec) {
        if (sec <= 0L) return "";
        return TS_FMT.format(LocalDateTime.ofInstant(Instant.ofEpochSecond(sec), BUSINESS_ZONE));
    }

    private static String formatTime(Object v) {
        if (v == null) return "";
        if (v instanceof LocalDateTime ldt) return TS_FMT.format(ldt);
        if (v instanceof Timestamp ts) return TS_FMT.format(ts.toLocalDateTime());
        if (v instanceof Instant ins) return TS_FMT.format(LocalDateTime.ofInstant(ins, BUSINESS_ZONE));
        return v.toString();
    }

    private static LocalDateTime toLocalDateTime(Object v) {
        if (v == null) return null;
        if (v instanceof LocalDateTime ldt) return ldt;
        if (v instanceof Timestamp ts) return ts.toLocalDateTime();
        if (v instanceof Instant ins) return LocalDateTime.ofInstant(ins, BUSINESS_ZONE);
        return null;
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

    private static List<Map<String, Object>> safeList(List<Map<String, Object>> list) {
        return list == null ? List.of() : list;
    }

    private static Map<String, Object> safeMap(Map<String, Object> map) {
        return map == null ? Map.of() : map;
    }
}
