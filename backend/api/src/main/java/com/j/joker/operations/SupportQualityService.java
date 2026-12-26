package com.j.joker.operations;

import com.j.joker.mapper.SupportQualityMapper;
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
 * 客服服务质量、重开/乒乓转派、快捷话术采纳与历史反馈/投诉转化漏斗分析服务。
 * 严格零新表、零财务表，100% support 安全。
 */
@Service
public class SupportQualityService {
    private static final ZoneId BUSINESS_ZONE = AgentDailyReports.BUSINESS_ZONE;
    private static final DateTimeFormatter TS_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final Set<Integer> ALLOWED_DAYS = Set.of(7, 14, 30);
    private static final Set<String> ALLOWED_SECTIONS = Set.of("rework", "repeatPlayers", "intake", "quickReplies");
    private static final int CASE_LIMIT = 20_000;
    private static final int EVENT_LIMIT = 30_000;
    private static final int CHAT_SESSION_LIMIT = 10_000;
    private static final int CHAT_MSG_LIMIT = 20_000;
    private static final int QUICK_REPLY_LIMIT = 200;
    private static final int INTAKE_LIMIT = 5_000;
    private static final long CACHE_TTL_MS = 60_000L;

    private final SupportQualityMapper mapper;
    private final ConcurrentHashMap<String, CacheEntry> cache = new ConcurrentHashMap<>();

    private record CacheEntry(long expiresAtMs, Map<String, Object> data) {}

    public SupportQualityService(SupportQualityMapper mapper) {
        this.mapper = mapper;
    }

    public static void validateCsvSection(String section) {
        if (section == null || !ALLOWED_SECTIONS.contains(section.strip())) {
            throw new ResponseStatusException(BAD_REQUEST, "导出维度仅支持 rework、repeatPlayers、intake 或 quickReplies");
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

        List<Map<String, Object>> cases = safeList(mapper.listWindowCases(fromSec, CASE_LIMIT));
        List<Map<String, Object>> events = safeList(mapper.listWindowCaseEvents(sinceLocal, EVENT_LIMIT));
        List<Map<String, Object>> sessions = safeList(mapper.listRecentChatSessions(sinceLocal, CHAT_SESSION_LIMIT));
        List<Map<String, Object>> staffMsgs = safeList(mapper.listRecentStaffChatMessages(sinceLocal, CHAT_MSG_LIMIT));
        List<Map<String, Object>> quickReplies = safeList(mapper.listQuickReplies(QUICK_REPLY_LIMIT));
        List<Map<String, Object>> feedbacks = safeList(mapper.listRecentFeedbackWithCases(sinceLocal, INTAKE_LIMIT));
        List<Map<String, Object>> complaints = safeList(mapper.listRecentComplaintsWithCases(sinceLocal, INTAKE_LIMIT));

        // 1. 统计每个工单的重开次数、转派/释放乒乓次数以及客服公开回复内容
        Map<Long, Integer> reopenCountByCase = new HashMap<>();
        Map<Long, Integer> bounceCountByCase = new HashMap<>();
        Map<Long, Set<String>> operatorsByCase = new HashMap<>();
        List<String[]> staffReplyTexts = new ArrayList<>(); // [operatorName, normalizedContent]

        for (var ev : events) {
            long cid = asLong(ev.get("case_id"));
            String act = Objects.toString(ev.get("action"), "").strip();
            String op = Objects.toString(ev.get("operator_name"), "").strip();
            String detail = Objects.toString(ev.get("detail"), "").strip();
            if (cid > 0L) {
                if ("重开工单".equals(act)) {
                    reopenCountByCase.merge(cid, 1, Integer::sum);
                }
                if ("指派".equals(act) || "释放工单".equals(act)) {
                    bounceCountByCase.merge(cid, 1, Integer::sum);
                }
                if (!op.isEmpty()) {
                    operatorsByCase.computeIfAbsent(cid, k -> new LinkedHashSet<>()).add(op);
                }
            }
            if ("客服回复".equals(act) && !detail.isEmpty()) {
                staffReplyTexts.add(new String[]{op, detail});
            }
        }
        for (var m : staffMsgs) {
            String op = Objects.toString(m.get("sender_name"), "").strip();
            String text = Objects.toString(m.get("content"), "").strip();
            if (!text.isEmpty()) {
                staffReplyTexts.add(new String[]{op, text});
            }
        }

        // 2. 工单一次性解决率 (FCR)、返工工单清单与分类统计
        long resolvedTotal = 0L;
        long fcrCount = 0L;
        long reopenedCaseCount = 0L;
        long pingPongCaseCount = 0L;
        Map<String, long[]> catStats = new LinkedHashMap<>(); // [total, resolved, reopened, pingPong]
        Map<Long, List<Map<String, Object>>> casesByUid = new HashMap<>();
        List<Map<String, Object>> reworkRows = new ArrayList<>();
        Set<Long> uidsToLookup = new LinkedHashSet<>();

        for (var c : cases) {
            long cid = asLong(c.get("id"));
            long uid = asLong(c.get("uid"));
            String cat = Objects.toString(c.get("category"), "其他").strip();
            if (cat.isEmpty()) cat = "其他";
            String state = Objects.toString(c.get("state"), "open").strip();
            int reopens = reopenCountByCase.getOrDefault(cid, 0);
            int bounces = bounceCountByCase.getOrDefault(cid, 0);
            boolean resolved = "resolved".equals(state);
            boolean isReopened = reopens > 0;
            boolean isPingPong = bounces >= 2;

            long[] cs = catStats.computeIfAbsent(cat, k -> new long[4]);
            cs[0]++;
            if (resolved) {
                resolvedTotal++;
                cs[1]++;
                if (!isReopened) fcrCount++;
            }
            if (isReopened) {
                reopenedCaseCount++;
                cs[2]++;
            }
            if (isPingPong) {
                pingPongCaseCount++;
                cs[3]++;
            }

            if (uid > 0L) {
                casesByUid.computeIfAbsent(uid, k -> new ArrayList<>()).add(c);
            }
            if (isReopened || isPingPong) {
                if (uid > 0L) uidsToLookup.add(uid);
                List<String> flags = new ArrayList<>();
                if (isReopened) flags.add("重开 " + reopens + " 次");
                if (isPingPong) flags.add("乒乓转派 " + bounces + " 次");
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("caseId", cid);
                row.put("uid", uid > 0L ? uid : null);
                row.put("category", cat);
                row.put("title", Objects.toString(c.get("title"), ""));
                row.put("state", state);
                row.put("stateLabel", resolved ? "已结单" : "处理中");
                row.put("assignee", Objects.toString(c.get("assignee"), ""));
                row.put("resolvedBy", Objects.toString(c.get("resolved_by"), ""));
                row.put("reopenCount", reopens);
                row.put("bounceCount", bounces);
                row.put("operatorTouchCount", operatorsByCase.getOrDefault(cid, Set.of()).size());
                row.put("flags", String.join(" · ", flags));
                row.put("severity", (isReopened && isPingPong) || reopens >= 2 || bounces >= 3 ? "high" : "medium");
                row.put("createdAt", formatEpoch(asLong(c.get("created_sec"))));
                row.put("lastActivityAt", formatTime(c.get("last_activity_at")));
                reworkRows.add(row);
            }
        }
        reworkRows.sort(Comparator.comparingInt((Map<String, Object> r) -> asInt(r.get("reopenCount")) * 3 + asInt(r.get("bounceCount"))).reversed()
                .thenComparing(Comparator.comparingLong((Map<String, Object> r) -> asLong(r.get("caseId"))).reversed()));
        if (reworkRows.size() > 150) reworkRows = new ArrayList<>(reworkRows.subList(0, 150));

        // 3. 重复进线高摩擦玩家识别（>= 2 工单，或在线客服会话 + >= 1 工单）
        Map<Long, Map<String, Object>> sessionByUid = new HashMap<>();
        for (var s : sessions) {
            long uid = asLong(s.get("uid"));
            if (uid > 0L) sessionByUid.putIfAbsent(uid, s);
        }
        List<Map<String, Object>> repeatPlayers = new ArrayList<>();
        for (var entry : casesByUid.entrySet()) {
            long uid = entry.getKey();
            var list = entry.getValue();
            boolean hasChat = sessionByUid.containsKey(uid);
            if (list.size() < 2 && !(hasChat && !list.isEmpty())) continue;
            uidsToLookup.add(uid);
            long openCnt = 0L;
            long reopenedCnt = 0L;
            Set<String> cats = new LinkedHashSet<>();
            long latestCaseId = 0L;
            for (var c : list) {
                long cid = asLong(c.get("id"));
                if (cid > latestCaseId) latestCaseId = cid;
                if (!"resolved".equals(Objects.toString(c.get("state"), ""))) openCnt++;
                if (reopenCountByCase.getOrDefault(cid, 0) > 0) reopenedCnt++;
                String cat = Objects.toString(c.get("category"), "").strip();
                if (!cat.isEmpty()) cats.add(cat);
            }
            String pattern = list.size() >= 3
                    ? "高频反复进线"
                    : (hasChat ? "在线聊天升级工单" : "重复提交工单");
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("uid", uid);
            row.put("caseCount", list.size());
            row.put("openCaseCount", openCnt);
            row.put("reopenedCaseCount", reopenedCnt);
            row.put("hasChatSession", hasChat);
            row.put("latestCaseId", latestCaseId);
            row.put("categories", String.join(" / ", cats));
            row.put("pattern", pattern);
            row.put("severity", (list.size() >= 3 || reopenedCnt > 0L) ? "high" : "medium");
            repeatPlayers.add(row);
        }
        repeatPlayers.sort(Comparator.comparingInt((Map<String, Object> r) -> asInt(r.get("caseCount"))).reversed()
                .thenComparing(Comparator.comparingInt((Map<String, Object> r) -> asInt(r.get("reopenedCaseCount"))).reversed()));
        if (repeatPlayers.size() > 120) repeatPlayers = new ArrayList<>(repeatPlayers.subList(0, 120));

        // 4. 历史反馈 & 投诉转单漏斗与漏处理明细
        long feedbackTotal = feedbacks.size();
        long feedbackConverted = 0L;
        long complaintTotal = complaints.size();
        long complaintConverted = 0L;
        List<Map<String, Object>> intakeRows = new ArrayList<>();

        for (var fb : feedbacks) {
            long caseId = asLong(fb.get("case_id"));
            boolean converted = caseId > 0L;
            if (converted) feedbackConverted++;
            long uid = asLong(fb.get("uid"));
            if (uid > 0L && intakeRows.size() < 200) uidsToLookup.add(uid);
            intakeRows.add(buildIntakeRow("feedback", "玩家反馈", asLong(fb.get("id")), uid,
                    "", Objects.toString(fb.get("content"), ""), fb.get("created_at"),
                    caseId, Objects.toString(fb.get("case_state"), "")));
        }
        for (var cp : complaints) {
            long caseId = asLong(cp.get("case_id"));
            boolean converted = caseId > 0L;
            if (converted) complaintConverted++;
            long uid = asLong(cp.get("uid"));
            if (uid > 0L && intakeRows.size() < 200) uidsToLookup.add(uid);
            intakeRows.add(buildIntakeRow("complaints", "玩家投诉", asLong(cp.get("id")), uid,
                    Objects.toString(cp.get("complaint_type"), ""), Objects.toString(cp.get("content"), ""),
                    cp.get("created_at"), caseId, Objects.toString(cp.get("case_state"), "")));
        }
        // 未转单的优先置顶，再按时间倒序
        intakeRows.sort(Comparator.comparing((Map<String, Object> r) -> Boolean.TRUE.equals(r.get("converted")) ? 1 : 0)
                .thenComparing(Comparator.comparing((Map<String, Object> r) -> Objects.toString(r.get("createdAt"), "")).reversed()));
        if (intakeRows.size() > 150) intakeRows = new ArrayList<>(intakeRows.subList(0, 150));

        // 5. 快捷回复话术库采纳率与沉睡模板审计
        long totalStaffReplies = staffReplyTexts.size();
        long matchedStaffReplies = 0L;
        Map<Long, Long> hitsByTemplate = new HashMap<>();
        Map<Long, Set<String>> staffByTemplate = new HashMap<>();

        List<String> normalizedTemplates = new ArrayList<>(quickReplies.size());
        for (var qr : quickReplies) {
            normalizedTemplates.add(normalizeMacro(Objects.toString(qr.get("content"), "")));
        }
        for (var reply : staffReplyTexts) {
            String op = reply[0];
            String normReply = normalizeMacro(reply[1]);
            if (normReply.length() < 4) continue;
            boolean anyHit = false;
            for (int i = 0; i < quickReplies.size(); i++) {
                String tpl = normalizedTemplates.get(i);
                if (tpl.length() < 4) continue;
                String probe = tpl.length() > 32 ? tpl.substring(0, 32) : tpl;
                if (normReply.contains(probe) || (normReply.length() >= 8 && tpl.contains(normReply))) {
                    long tid = asLong(quickReplies.get(i).get("id"));
                    hitsByTemplate.merge(tid, 1L, Long::sum);
                    if (!op.isEmpty()) staffByTemplate.computeIfAbsent(tid, k -> new HashSet<>()).add(op);
                    anyHit = true;
                }
            }
            if (anyHit) matchedStaffReplies++;
        }

        int zeroUseTemplates = 0;
        List<Map<String, Object>> quickReplyRows = new ArrayList<>(quickReplies.size());
        for (var qr : quickReplies) {
            long tid = asLong(qr.get("id"));
            long hits = hitsByTemplate.getOrDefault(tid, 0L);
            int users = staffByTemplate.getOrDefault(tid, Set.of()).size();
            if (hits == 0L) zeroUseTemplates++;
            String scope = Objects.toString(qr.get("scope"), "both");
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("templateId", tid);
            row.put("scope", scope);
            row.put("scopeLabel", switch (scope) {
                case "chat" -> "在线聊天";
                case "case" -> "工单处理";
                default -> "聊天与工单通用";
            });
            row.put("category", Objects.toString(qr.get("category"), "通用"));
            row.put("title", Objects.toString(qr.get("title"), ""));
            row.put("usageCount", hits);
            row.put("staffUsers", users);
            row.put("adoptionSharePct", pct(hits, totalStaffReplies));
            row.put("zeroUseAlert", hits == 0L);
            row.put("updatedBy", Objects.toString(qr.get("updated_by"), ""));
            quickReplyRows.add(row);
        }
        quickReplyRows.sort(Comparator.comparingLong((Map<String, Object> r) -> asLong(r.get("usageCount"))).reversed()
                .thenComparingLong(r -> asLong(r.get("templateId"))));

        // 回填玩家昵称与封禁状态
        Map<Long, Map<String, Object>> userMap = new HashMap<>();
        if (!uidsToLookup.isEmpty()) {
            List<Long> idList = new ArrayList<>(uidsToLookup);
            for (int i = 0; i < idList.size(); i += 500) {
                for (var u : safeList(mapper.lookupUserIdentities(idList.subList(i, Math.min(i + 500, idList.size()))))) {
                    userMap.put(asLong(u.get("uid")), u);
                }
            }
        }
        enrichNick(reworkRows, "uid", userMap);
        enrichNick(repeatPlayers, "uid", userMap);
        enrichNick(intakeRows, "uid", userMap);

        long intakeTotal = feedbackTotal + complaintTotal;
        long intakeConverted = feedbackConverted + complaintConverted;
        long intakeUnconverted = Math.max(0L, intakeTotal - intakeConverted);

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("days", days);
        summary.put("fromDay", fromDay.toString());
        summary.put("untilDay", today.toString());
        summary.put("windowCases", cases.size());
        summary.put("resolvedCases", resolvedTotal);
        summary.put("fcrRatePct", resolvedTotal > 0L ? pct(fcrCount, resolvedTotal) : 100.0);
        summary.put("reopenedCases", reopenedCaseCount);
        summary.put("reopenRatePct", pct(reopenedCaseCount, cases.size()));
        summary.put("pingPongCases", pingPongCaseCount);
        summary.put("repeatPlayerCount", repeatPlayers.size());
        summary.put("feedbackTotal", feedbackTotal);
        summary.put("feedbackConverted", feedbackConverted);
        summary.put("complaintTotal", complaintTotal);
        summary.put("complaintConverted", complaintConverted);
        summary.put("intakeConversionPct", intakeTotal > 0L ? pct(intakeConverted, intakeTotal) : 100.0);
        summary.put("intakeUnconverted", intakeUnconverted);
        summary.put("quickReplyCount", quickReplies.size());
        summary.put("zeroUseQuickReplies", zeroUseTemplates);
        summary.put("totalStaffReplies", totalStaffReplies);
        summary.put("macroAdoptionPct", pct(matchedStaffReplies, totalStaffReplies));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("generatedAt", TS_FMT.format(nowBj));
        result.put("summary", summary);
        result.put("reworkCases", reworkRows);
        result.put("repeatPlayers", repeatPlayers);
        result.put("intakeItems", intakeRows);
        result.put("quickReplies", quickReplyRows);

        if (cache.size() >= 32) cache.clear();
        cache.put(cacheKey, new CacheEntry(nowMs + CACHE_TTL_MS, result));
        return result;
    }

    @SuppressWarnings("unchecked")
    public void writeCsv(OutputStream out, String section, Map<String, Object> data) throws IOException {
        validateCsvSection(section);
        switch (section.strip()) {
            case "rework" -> {
                CsvExport.writeRow(out, "工单ID", "玩家UID", "昵称", "工单分类", "标题", "状态",
                        "负责人", "结单人", "重开次数", "转派/释放次数", "经手人数", "质量标签", "创建时间", "最近动态");
                for (var r : (List<Map<String, Object>>) data.getOrDefault("reworkCases", List.of())) {
                    CsvExport.writeRow(out, r.get("caseId"), r.get("uid") == null ? "" : r.get("uid"),
                            r.get("nickName"), r.get("category"), r.get("title"), r.get("stateLabel"),
                            r.get("assignee"), r.get("resolvedBy"), r.get("reopenCount"), r.get("bounceCount"),
                            r.get("operatorTouchCount"), r.get("flags"), r.get("createdAt"), r.get("lastActivityAt"));
                }
            }
            case "repeatPlayers" -> {
                CsvExport.writeRow(out, "玩家UID", "昵称", "窗口工单数", "待处理工单", "重开工单数",
                        "含在线聊天", "涉及分类", "接触模式", "最近工单ID");
                for (var r : (List<Map<String, Object>>) data.getOrDefault("repeatPlayers", List.of())) {
                    CsvExport.writeRow(out, r.get("uid"), r.get("nickName"), r.get("caseCount"),
                            r.get("openCaseCount"), r.get("reopenedCaseCount"),
                            Boolean.TRUE.equals(r.get("hasChatSession")) ? "是" : "否",
                            r.get("categories"), r.get("pattern"), r.get("latestCaseId"));
                }
            }
            case "intake" -> {
                CsvExport.writeRow(out, "来源渠道", "源记录ID", "玩家UID", "昵称", "类型", "内容摘要",
                        "提交时间", "已转工单", "关联工单ID", "工单状态");
                for (var r : (List<Map<String, Object>>) data.getOrDefault("intakeItems", List.of())) {
                    CsvExport.writeRow(out, r.get("sourceLabel"), r.get("sourceId"),
                            r.get("uid") == null ? "" : r.get("uid"), r.get("nickName"),
                            r.get("subType"), r.get("snippet"), r.get("createdAt"),
                            Boolean.TRUE.equals(r.get("converted")) ? "是" : "否",
                            r.get("caseId") == null ? "" : r.get("caseId"), r.get("caseStateLabel"));
                }
            }
            default -> {
                CsvExport.writeRow(out, "模板ID", "适用范围", "分类", "模板标题", "窗口命中次数",
                        "使用客服人数", "占回复比例(%)", "零使用预警", "最后维护人");
                for (var r : (List<Map<String, Object>>) data.getOrDefault("quickReplies", List.of())) {
                    CsvExport.writeRow(out, r.get("templateId"), r.get("scopeLabel"), r.get("category"),
                            r.get("title"), r.get("usageCount"), r.get("staffUsers"), r.get("adoptionSharePct"),
                            Boolean.TRUE.equals(r.get("zeroUseAlert")) ? "是" : "否", r.get("updatedBy"));
                }
            }
        }
    }

    private static Map<String, Object> buildIntakeRow(String sourceKind, String sourceLabel, long sourceId, long uid,
                                                      String subType, String content, Object createdAt,
                                                      long caseId, String caseState) {
        String clean = content == null ? "" : content.replaceAll("\\s+", " ").strip();
        String snippet = clean.length() > 80 ? clean.substring(0, 80) + "…" : clean;
        boolean converted = caseId > 0L;
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("sourceKind", sourceKind);
        row.put("sourceLabel", sourceLabel);
        row.put("sourceId", sourceId);
        row.put("uid", uid > 0L ? uid : null);
        row.put("subType", subType == null ? "" : subType);
        row.put("snippet", snippet);
        row.put("createdAt", formatTime(createdAt));
        row.put("converted", converted);
        row.put("caseId", converted ? caseId : null);
        row.put("caseStateLabel", !converted ? "未转工单" : ("resolved".equals(caseState) ? "已结单" : "工单处理中"));
        return row;
    }

    private static void enrichNick(List<Map<String, Object>> rows, String uidKey, Map<Long, Map<String, Object>> userMap) {
        for (var r : rows) {
            long uid = asLong(r.get(uidKey));
            var u = userMap.get(uid);
            r.put("nickName", u == null ? "" : Objects.toString(u.get("nick_name"), ""));
        }
    }

    private static String normalizeMacro(String text) {
        if (text == null) return "";
        return text.replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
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

    private static double pct(long num, long denom) {
        if (denom <= 0L || num <= 0L) return 0.0;
        return BigDecimal.valueOf(num * 100.0 / denom).setScale(1, RoundingMode.HALF_UP).doubleValue();
    }

    private static long asLong(Object v) {
        if (v instanceof Number n) return n.longValue();
        if (v == null) return 0L;
        try { return Long.parseLong(v.toString().strip()); } catch (NumberFormatException e) { return 0L; }
    }

    private static int asInt(Object v) {
        return (int) asLong(v);
    }

    private static List<Map<String, Object>> safeList(List<Map<String, Object>> list) {
        return list == null ? List.of() : list;
    }
}
