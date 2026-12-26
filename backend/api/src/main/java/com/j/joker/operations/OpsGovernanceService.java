package com.j.joker.operations;

import com.j.joker.mapper.OpsGovernanceMapper;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import static org.springframework.http.HttpStatus.BAD_REQUEST;

/**
 * 运营安全治理、角色权限矩阵与职责分离（SoD）审计、账号卫生及大额派卡复核 SLA 态势服务。
 * <p>严格限定在 {@code access | audit} 权限内，{@code support} 与 {@code finance} 均无法访问（403）。</p>
 */
@Service
public class OpsGovernanceService {
    private static final ZoneId BUSINESS_ZONE = AgentDailyReports.BUSINESS_ZONE;
    private static final DateTimeFormatter TS_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final Set<Integer> ALLOWED_DAYS = Set.of(7, 30, 90);
    private static final Set<String> ALLOWED_SECTIONS = Set.of("matrix", "accounts", "cardSla", "operators");
    private static final int META_LIMIT = 500;
    private static final int CARD_SAMPLE_LIMIT = 5_000;
    private static final long DORMANT_14D_SEC = 14L * 86400L;
    private static final long DORMANT_30D_SEC = 30L * 86400L;

    /** 固定顺序的 18 个运营权限模块定义，用于渲染 Role × Module 权限矩阵。 */
    static final List<Map<String, String>> MODULE_CATALOG = List.of(
            Map.of("key", "players", "label", "玩家管理", "group", "客服与玩家"),
            Map.of("key", "rooms", "label", "牌桌查询", "group", "客服与玩家"),
            Map.of("key", "tickets", "label", "工单客服", "group", "客服与玩家"),
            Map.of("key", "clubs", "label", "俱乐部", "group", "客服与玩家"),
            Map.of("key", "promotion", "label", "推广与渠道", "group", "客服与玩家"),
            Map.of("key", "orders", "label", "订单查询", "group", "资金与代理"),
            Map.of("key", "orderWrite", "label", "订单更正", "group", "资金与代理"),
            Map.of("key", "ledger", "label", "账务报表", "group", "资金与代理"),
            Map.of("key", "financeWrite", "label", "财务审批", "group", "资金与代理"),
            Map.of("key", "agents", "label", "代理管理", "group", "资金与代理"),
            Map.of("key", "issue", "label", "房卡派发", "group", "派卡与履约"),
            Map.of("key", "issueReview", "label", "大额复核", "group", "派卡与履约"),
            Map.of("key", "fulfill", "label", "兑换核销", "group", "派卡与履约"),
            Map.of("key", "content", "label", "商城与内容", "group", "内容与系统"),
            Map.of("key", "settings", "label", "业务配置", "group", "内容与系统"),
            Map.of("key", "system", "label", "系统运维", "group", "内容与系统"),
            Map.of("key", "audit", "label", "审计日志", "group", "安全治理"),
            Map.of("key", "access", "label", "权限管理", "group", "安全治理")
    );

    private record SodRule(String code, String title, String severity, String leftPerm, String rightPerm, String reason) {}

    private static final List<SodRule> SOD_RULES = List.of(
            new SodRule("MAKER_CHECKER_ISSUE", "派卡发起与复核同岗", "high", "issue", "issueReview",
                    "同一岗位同时持有房卡派发与大额复核权限，存在自批或团队内合谋绕过双人复核风险"),
            new SodRule("ORDER_FINANCE_WRITE", "改单与财务审批同岗", "high", "orderWrite", "financeWrite",
                    "同一岗位同时具备更正/删除订单与财务结算审批权限，存在账实联动篡改风险"),
            new SodRule("ACCESS_AUDIT_COUPLED", "权限管理与审计监管同岗", "medium", "access", "audit",
                    "权限分配者与审计监督者未分离，建议独立只读审计岗"),
            new SodRule("ACCESS_SYSTEM_COUPLED", "权限管理与底层运维同岗", "medium", "access", "system",
                    "同时持有账号权限分配与数据库备份还原/系统测试配置权限，暴露面过大")
    );

    private final OpsGovernanceMapper mapper;

    public OpsGovernanceService(OpsGovernanceMapper mapper) {
        this.mapper = mapper;
    }

    public static void validateCsvSection(String section) {
        if (section == null || !ALLOWED_SECTIONS.contains(section.strip())) {
            throw new ResponseStatusException(BAD_REQUEST, "导出维度仅支持 matrix、accounts、cardSla 或 operators");
        }
    }

    public Map<String, Object> posture(int days, Set<String> callerPermissions) {
        if (!ALLOWED_DAYS.contains(days)) {
            throw new ResponseStatusException(BAD_REQUEST, "态势窗口仅支持 7、30 或 90 天");
        }
        Set<String> perms = callerPermissions == null ? Set.of() : callerPermissions;
        boolean canCardSla = perms.contains("access") || perms.contains("audit") || perms.contains("issueReview");

        LocalDate today = LocalDate.now(BUSINESS_ZONE);
        LocalDate fromDay = today.minusDays(days - 1L);
        LocalDate untilDay = today.plusDays(1L);
        long fromSec = AgentDailyReports.start(fromDay);
        long untilSec = AgentDailyReports.start(untilDay);
        long nowSec = Instant.now().getEpochSecond();

        // 1. 岗位矩阵与 SoD 冲突检测
        List<Map<String, Object>> rolesRaw = safeList(mapper.listRoles(META_LIMIT));
        List<Map<String, Object>> accountsRaw = safeList(mapper.listAccounts(META_LIMIT));
        Map<Long, Integer> enabledCountByRole = new HashMap<>();
        Map<Long, Integer> totalCountByRole = new HashMap<>();
        for (var a : accountsRaw) {
            long rid = asLong(a.get("role_id"));
            totalCountByRole.merge(rid, 1, Integer::sum);
            if (asBool(a.get("enabled"))) enabledCountByRole.merge(rid, 1, Integer::sum);
        }

        List<Map<String, Object>> roleMatrix = new ArrayList<>(rolesRaw.size());
        List<Map<String, Object>> sodConflicts = new ArrayList<>();
        int rolesWithConflicts = 0;
        for (var r : rolesRaw) {
            long rid = asLong(r.get("id"));
            String title = Objects.toString(r.get("title"), "岗位#" + rid);
            Set<String> rp = parsePermSet(r.get("permissions"));
            List<Map<String, Object>> roleConflicts = new ArrayList<>();
            for (SodRule rule : SOD_RULES) {
                if (rp.contains(rule.leftPerm()) && rp.contains(rule.rightPerm())) {
                    Map<String, Object> c = new LinkedHashMap<>();
                    c.put("roleId", rid);
                    c.put("roleTitle", title);
                    c.put("enabledAccounts", enabledCountByRole.getOrDefault(rid, 0));
                    c.put("code", rule.code());
                    c.put("title", rule.title());
                    c.put("severity", rule.severity());
                    c.put("pair", rule.leftPerm() + " + " + rule.rightPerm());
                    c.put("reason", rule.reason());
                    roleConflicts.add(c);
                    sodConflicts.add(c);
                }
            }
            if (!roleConflicts.isEmpty()) rolesWithConflicts++;
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("roleId", rid);
            row.put("title", title);
            row.put("permissionCount", rp.size());
            row.put("permissions", new ArrayList<>(rp));
            row.put("totalAccounts", totalCountByRole.getOrDefault(rid, 0));
            row.put("enabledAccounts", enabledCountByRole.getOrDefault(rid, 0));
            row.put("sodConflictCount", roleConflicts.size());
            row.put("sodCodes", roleConflicts.stream().map(x -> Objects.toString(x.get("code"), "")).toList());
            roleMatrix.add(row);
        }

        // 2. 账号卫生巡检（借助 idx_audit_operator_id 批量回查最后活跃时间）
        List<String> logins = new ArrayList<>(accountsRaw.size());
        for (var a : accountsRaw) {
            String login = Objects.toString(a.get("login"), "").strip();
            if (!login.isEmpty()) logins.add(login);
        }
        Map<String, Long> lastAuditSecByOp = new HashMap<>();
        Map<String, String> lastAuditActionByOp = new HashMap<>();
        if (!logins.isEmpty()) {
            List<Long> maxIds = new ArrayList<>();
            for (var m : safeList(mapper.findLatestAuditIdsByOperators(logins))) {
                long mid = asLong(m.get("max_id"));
                if (mid > 0L) maxIds.add(mid);
            }
            if (!maxIds.isEmpty()) {
                for (var t : safeList(mapper.lookupAuditTimesByIds(maxIds))) {
                    String op = Objects.toString(t.get("operator_name"), "");
                    long sec = asLong(t.get("created_sec"));
                    if (!op.isEmpty() && sec > 0L) {
                        lastAuditSecByOp.put(op, sec);
                        lastAuditActionByOp.put(op, Objects.toString(t.get("action"), ""));
                    }
                }
            }
        }

        int enabledAccounts = 0, disabledAccounts = 0, dormant14d = 0, dormant30d = 0;
        int neverActive = 0, missingOperatorKey = 0, highChurnAccounts = 0;
        List<Map<String, Object>> accountHygiene = new ArrayList<>(accountsRaw.size());
        for (var a : accountsRaw) {
            long aid = asLong(a.get("id"));
            String login = Objects.toString(a.get("login"), "");
            boolean enabled = asBool(a.get("enabled"));
            long revision = asLong(a.get("revision"));
            boolean hasOpKey = asBool(a.get("has_operator_key"));
            Set<String> rp = parsePermSet(a.get("role_permissions"));
            int acctSodCount = 0;
            for (SodRule rule : SOD_RULES) {
                if (rp.contains(rule.leftPerm()) && rp.contains(rule.rightPerm())) acctSodCount++;
            }
            if (enabled) enabledAccounts++; else disabledAccounts++;
            if (!hasOpKey) missingOperatorKey++;
            if (revision >= 5L) highChurnAccounts++;

            Long lastSec = lastAuditSecByOp.get(login);
            long inactiveDays = lastSec == null ? -1L : Math.max(0L, (nowSec - lastSec) / 86400L);
            String hygieneState = "healthy";
            List<String> flags = new ArrayList<>();
            if (!enabled) {
                hygieneState = "disabled";
                flags.add("已停用");
            } else if (lastSec == null) {
                neverActive++;
                hygieneState = "never_active";
                flags.add("从未产生审计活跃");
            } else if (nowSec - lastSec >= DORMANT_30D_SEC) {
                dormant30d++;
                dormant14d++;
                hygieneState = "dormant_30d";
                flags.add("休眠≥30天");
            } else if (nowSec - lastSec >= DORMANT_14D_SEC) {
                dormant14d++;
                hygieneState = "dormant_14d";
                flags.add("休眠14-29天");
            }
            if (!hasOpKey) flags.add("缺少操作人稳定Key");
            if (revision >= 5L) flags.add("高变更频次(rev=" + revision + ")");
            if (enabled && acctSodCount > 0) flags.add("含" + acctSodCount + "项SoD冲突");

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("accountId", aid);
            row.put("login", login);
            row.put("roleId", asLong(a.get("role_id")));
            row.put("roleTitle", Objects.toString(a.get("role_title"), ""));
            row.put("enabled", enabled);
            row.put("revision", revision);
            row.put("hasOperatorKey", hasOpKey);
            row.put("sodConflictCount", acctSodCount);
            row.put("lastActionAt", lastSec == null ? "" : formatSec(lastSec));
            row.put("lastAction", lastAuditActionByOp.getOrDefault(login, ""));
            row.put("inactiveDays", inactiveDays);
            row.put("hygieneState", hygieneState);
            row.put("flags", flags);
            accountHygiene.add(row);
        }

        // 3. 窗口内按操作人审计态势（含北京时间凌晨 00:00-05:59 高危操作）
        Set<String> highRisk = AuditHistory.HIGH_RISK_ACTIONS;
        Set<String> exports = AuditHistory.ACTION_CATEGORIES.getOrDefault("data_exports", Set.of());
        List<Map<String, Object>> opRowsRaw = safeList(
                mapper.aggregateOperatorAuditPosture(fromSec, untilSec, highRisk, exports));
        long totalAuditActions = 0L, totalHighRisk = 0L, totalExports = 0L, totalOffHoursHighRisk = 0L;
        List<Map<String, Object>> operatorPosture = new ArrayList<>(opRowsRaw.size());
        for (var o : opRowsRaw) {
            long ta = asLong(o.get("total_actions"));
            long lc = asLong(o.get("login_count"));
            long hr = asLong(o.get("high_risk_count"));
            long ex = asLong(o.get("export_count"));
            long oh = asLong(o.get("off_hours_high_risk"));
            long lastSec = asLong(o.get("last_action_sec"));
            totalAuditActions += ta;
            totalHighRisk += hr;
            totalExports += ex;
            totalOffHoursHighRisk += oh;
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("operatorName", Objects.toString(o.get("operator_name"), ""));
            row.put("totalActions", ta);
            row.put("loginCount", lc);
            row.put("highRiskCount", hr);
            row.put("exportCount", ex);
            row.put("offHoursHighRisk", oh);
            row.put("lastActionAt", lastSec > 0L ? formatSec(lastSec) : "");
            row.put("riskFlag", oh > 0L ? "凌晨高危操作" : (hr >= 20L ? "高频高危操作" : ""));
            operatorPosture.add(row);
        }

        // 4. 大额派卡复核 SLA 与快速橡皮图章审批对检测
        Map<String, Object> cardSla = new LinkedHashMap<>();
        List<Map<String, Object>> approvalPairs = new ArrayList<>();
        if (canCardSla) {
            Integer rawThreshold = mapper.readCardReviewThreshold();
            int thresholdCards = rawThreshold == null ? 0 : Math.max(0, rawThreshold);
            Map<String, Object> pendingAgg = mapper.summarizePendingCardReviews(
                    nowSec - 86400L, nowSec - 3L * 86400L);
            long pendingCount = pendingAgg == null ? 0L : asLong(pendingAgg.get("pending_count"));
            long pendingCards = pendingAgg == null ? 0L : asLong(pendingAgg.get("pending_cards"));
            long pendingOver24h = pendingAgg == null ? 0L : asLong(pendingAgg.get("pending_over_24h"));
            long pendingOver72h = pendingAgg == null ? 0L : asLong(pendingAgg.get("pending_over_72h"));
            long oldestPendingSec = pendingAgg == null ? 0L : asLong(pendingAgg.get("oldest_pending_sec"));

            List<Map<String, Object>> samples = safeList(
                    mapper.listWindowCardIssues(fromSec, untilSec, CARD_SAMPLE_LIMIT));
            boolean cardSampleTruncated = samples.size() >= CARD_SAMPLE_LIMIT;

            long issuedDirect = 0L, pendingWindow = 0L, approvedCount = 0L, rejectedCount = 0L;
            long approvedCards = 0L, rejectedCards = 0L;
            List<Long> latenciesSec = new ArrayList<>();
            Map<String, Long> pairApprovals = new LinkedHashMap<>();
            Map<String, List<Long>> pairLatencies = new LinkedHashMap<>();
            Map<String, Long> pairCards = new HashMap<>();
            Map<String, Long> applicantReviewedTotals = new HashMap<>();

            for (var s : samples) {
                String st = Objects.toString(s.get("review_state"), "issued");
                long cards = Math.max(0L, asLong(s.get("cards")));
                switch (st) {
                    case "issued" -> issuedDirect++;
                    case "pending" -> pendingWindow++;
                    case "approved" -> { approvedCount++; approvedCards += cards; }
                    case "rejected" -> { rejectedCount++; rejectedCards += cards; }
                    default -> { }
                }
                if ("approved".equals(st) || "rejected".equals(st)) {
                    String app = Objects.toString(s.get("operator_name"), "").strip();
                    String rev = Objects.toString(s.get("reviewer_name"), "").strip();
                    long lat = computeReviewLatencySec(s);
                    if (lat >= 0L) latenciesSec.add(lat);
                    if (!app.isEmpty() && !rev.isEmpty()) {
                        applicantReviewedTotals.merge(app, 1L, Long::sum);
                        if ("approved".equals(st)) {
                            String pk = app + "\u0000" + rev;
                            pairApprovals.merge(pk, 1L, Long::sum);
                            if (lat >= 0L) {
                                pairLatencies.computeIfAbsent(pk, k -> new ArrayList<>()).add(lat);
                            }
                            pairCards.merge(pk, cards, Long::sum);
                        }
                    }
                }
            }
            Collections.sort(latenciesSec);
            double avgLatencyMin = latenciesSec.isEmpty() ? 0.0
                    : round1(latenciesSec.stream().mapToLong(Long::longValue).average().orElse(0.0) / 60.0);
            double p95LatencyMin = latenciesSec.isEmpty() ? 0.0
                    : round1(percentile(latenciesSec, 0.95) / 60.0);

            int rubberStampAlerts = 0;
            for (var pe : pairApprovals.entrySet()) {
                String[] parts = pe.getKey().split("\u0000", 2);
                String applicant = parts[0];
                String reviewer = parts[1];
                long approvals = pe.getValue();
                List<Long> lats = pairLatencies.getOrDefault(pe.getKey(), List.of());
                List<Long> sortedLats = lats.isEmpty() ? List.of() : new ArrayList<>(lats);
                if (!sortedLats.isEmpty()) Collections.sort(sortedLats);
                long appTotal = applicantReviewedTotals.getOrDefault(applicant, approvals);
                double concentrationPct = pct(approvals, appTotal);
                Long medianSec = sortedLats.isEmpty() ? null : sortedLats.get(sortedLats.size() / 2);
                boolean rubberStamp = approvals >= 3L && concentrationPct >= 80.0
                        && medianSec != null && medianSec < 120L;
                if (rubberStamp) rubberStampAlerts++;
                Map<String, Object> pairRow = new LinkedHashMap<>();
                pairRow.put("applicant", applicant);
                pairRow.put("reviewer", reviewer);
                pairRow.put("approvals", approvals);
                pairRow.put("applicantTotalReviewed", appTotal);
                pairRow.put("concentrationPct", concentrationPct);
                pairRow.put("approvedCards", pairCards.getOrDefault(pe.getKey(), 0L));
                pairRow.put("medianLatencySec", medianSec);
                pairRow.put("rubberStampAlert", rubberStamp);
                approvalPairs.add(pairRow);
            }
            approvalPairs.sort((a, b) -> {
                boolean ra = Boolean.TRUE.equals(a.get("rubberStampAlert"));
                boolean rb = Boolean.TRUE.equals(b.get("rubberStampAlert"));
                if (ra != rb) return ra ? -1 : 1;
                return Long.compare(asLong(b.get("approvals")), asLong(a.get("approvals")));
            });

            long totalDecided = approvedCount + rejectedCount;
            cardSla.put("thresholdCards", thresholdCards);
            cardSla.put("dualReviewEnabled", thresholdCards > 0);
            cardSla.put("pendingCount", pendingCount);
            cardSla.put("pendingCards", pendingCards);
            cardSla.put("pendingOver24h", pendingOver24h);
            cardSla.put("pendingOver72h", pendingOver72h);
            cardSla.put("oldestPendingAt", oldestPendingSec > 0L ? formatSec(oldestPendingSec) : "");
            cardSla.put("windowIssuedDirect", issuedDirect);
            cardSla.put("windowPending", pendingWindow);
            cardSla.put("windowApproved", approvedCount);
            cardSla.put("windowRejected", rejectedCount);
            cardSla.put("windowApprovedCards", approvedCards);
            cardSla.put("windowRejectedCards", rejectedCards);
            cardSla.put("approvalRatePct", pct(approvedCount, totalDecided));
            cardSla.put("rejectionRatePct", pct(rejectedCount, totalDecided));
            cardSla.put("avgReviewMinutes", avgLatencyMin);
            cardSla.put("p95ReviewMinutes", p95LatencyMin);
            cardSla.put("rubberStampAlerts", rubberStampAlerts);
            cardSla.put("sampleTruncated", cardSampleTruncated);
        }

        // 5. 综合治理健康评分（100 分起扣）
        int score = 100;
        score -= Math.min(30, sodConflicts.size() * 8);
        score -= Math.min(20, dormant30d * 4 + neverActive * 3);
        score -= Math.min(15, missingOperatorKey * 5);
        score -= Math.min(15, (int) Math.min(15L, totalOffHoursHighRisk * 3L));
        if (canCardSla) {
            if (!Boolean.TRUE.equals(cardSla.get("dualReviewEnabled"))) score -= 12;
            score -= Math.min(15, (int) (asLong(cardSla.get("pendingOver24h")) * 4L));
            score -= Math.min(12, (int) (asLong(cardSla.get("rubberStampAlerts")) * 6L));
        }
        score = Math.max(0, score);

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("days", days);
        summary.put("postureScore", score);
        summary.put("postureLevel", score >= 85 ? "healthy" : (score >= 60 ? "warn" : "risk"));
        summary.put("roleCount", rolesRaw.size());
        summary.put("rolesWithSodConflicts", rolesWithConflicts);
        summary.put("sodConflictCount", sodConflicts.size());
        summary.put("accountCount", accountsRaw.size());
        summary.put("enabledAccounts", enabledAccounts);
        summary.put("disabledAccounts", disabledAccounts);
        summary.put("dormant14d", dormant14d);
        summary.put("dormant30d", dormant30d);
        summary.put("neverActive", neverActive);
        summary.put("missingOperatorKey", missingOperatorKey);
        summary.put("highChurnAccounts", highChurnAccounts);
        summary.put("totalAuditActions", totalAuditActions);
        summary.put("totalHighRiskActions", totalHighRisk);
        summary.put("totalExportActions", totalExports);
        summary.put("offHoursHighRiskActions", totalOffHoursHighRisk);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("from", fromDay.toString());
        out.put("to", today.toString());
        out.put("days", days);
        out.put("summary", summary);
        out.put("modules", MODULE_CATALOG);
        out.put("roleMatrix", roleMatrix);
        out.put("sodConflicts", sodConflicts);
        out.put("accounts", accountHygiene);
        out.put("operatorPosture", operatorPosture);
        out.put("canCardSla", canCardSla);
        if (canCardSla) {
            out.put("cardSla", cardSla);
            out.put("approvalPairs", approvalPairs);
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    public void writeCsv(OutputStream out, String section, Map<String, Object> data) throws IOException {
        switch (section.strip()) {
            case "matrix" -> {
                CsvExport.writeRow(out, "岗位ID", "岗位名称", "权限数", "启用账号数", "总账号数", "SoD冲突数", "冲突项", "权限列表");
                for (var r : (List<Map<String, Object>>) data.getOrDefault("roleMatrix", List.of())) {
                    CsvExport.writeRow(out, r.get("roleId"), r.get("title"), r.get("permissionCount"),
                            r.get("enabledAccounts"), r.get("totalAccounts"), r.get("sodConflictCount"),
                            String.join(";", (List<String>) r.getOrDefault("sodCodes", List.of())),
                            String.join(",", (List<String>) r.getOrDefault("permissions", List.of())));
                }
            }
            case "accounts" -> {
                CsvExport.writeRow(out, "账号ID", "登录名", "所属岗位", "状态", "版本号", "稳定Key",
                        "SoD冲突数", "最近审计时间", "最近动作", "静默天数", "卫生状态", "告警标记");
                for (var r : (List<Map<String, Object>>) data.getOrDefault("accounts", List.of())) {
                    CsvExport.writeRow(out, r.get("accountId"), r.get("login"), r.get("roleTitle"),
                            Boolean.TRUE.equals(r.get("enabled")) ? "启用" : "停用", r.get("revision"),
                            Boolean.TRUE.equals(r.get("hasOperatorKey")) ? "已补齐" : "缺失",
                            r.get("sodConflictCount"), r.get("lastActionAt"), r.get("lastAction"),
                            r.get("inactiveDays"), r.get("hygieneState"),
                            String.join(";", (List<String>) r.getOrDefault("flags", List.of())));
                }
            }
            case "cardSla" -> {
                CsvExport.writeRow(out, "申请人", "复核人", "同意次数", "申请人已审总数", "集中度(%)",
                        "同意总房卡", "中位审批秒数", "快速橡皮图章预警");
                for (var r : (List<Map<String, Object>>) data.getOrDefault("approvalPairs", List.of())) {
                    CsvExport.writeRow(out, r.get("applicant"), r.get("reviewer"), r.get("approvals"),
                            r.get("applicantTotalReviewed"), r.get("concentrationPct"), r.get("approvedCards"),
                            r.get("medianLatencySec") == null ? "" : r.get("medianLatencySec"),
                            Boolean.TRUE.equals(r.get("rubberStampAlert")) ? "是" : "否");
                }
            }
            default -> {
                CsvExport.writeRow(out, "操作人", "窗口审计总数", "登录次数", "高危动作数", "数据导出数",
                        "凌晨高危数(00-06点)", "最近操作时间", "风险标记");
                for (var r : (List<Map<String, Object>>) data.getOrDefault("operatorPosture", List.of())) {
                    CsvExport.writeRow(out, r.get("operatorName"), r.get("totalActions"), r.get("loginCount"),
                            r.get("highRiskCount"), r.get("exportCount"), r.get("offHoursHighRisk"),
                            r.get("lastActionAt"), r.get("riskFlag"));
                }
            }
        }
    }

    /**
     * 按北京时间计算大额派卡复核耗时（秒）：优先使用 {@code reviewed_at}（北京 DATETIME）减去 {@code created_sec}
     * （TIMESTAMP epoch 秒），避免 MySQL 会话时区不同导致的 8 小时偏差；若样本未含 {@code reviewed_at} 则回退 {@code review_latency_sec}。
     */
    static long computeReviewLatencySec(Map<String, Object> s) {
        Object revRaw = s.get("reviewed_at");
        long createdSec = asLong(s.get("created_sec"));
        if (revRaw != null && createdSec > 0L) {
            LocalDateTime revLocal = null;
            if (revRaw instanceof LocalDateTime ldt) {
                revLocal = ldt;
            } else if (revRaw instanceof java.sql.Timestamp ts) {
                revLocal = ts.toLocalDateTime();
            } else if (revRaw instanceof String str && !str.isBlank()) {
                try {
                    revLocal = LocalDateTime.parse(str.strip().replace(' ', 'T'));
                } catch (Exception ignored) { }
            }
            if (revLocal != null) {
                long revSec = revLocal.atZone(BUSINESS_ZONE).toEpochSecond();
                return Math.max(0L, revSec - createdSec);
            }
        }
        return s.get("review_latency_sec") instanceof Number n ? Math.max(0L, n.longValue()) : -1L;
    }

    private static Set<String> parsePermSet(Object raw) {
        String s = Objects.toString(raw, "").strip();
        if (s.isEmpty()) return Set.of();
        Set<String> out = new LinkedHashSet<>();
        for (String p : s.split(",")) {
            String t = p.strip();
            if (!t.isEmpty()) out.add(t);
        }
        return out;
    }

    private static long percentile(List<Long> sorted, double q) {
        if (sorted.isEmpty()) return 0L;
        int idx = (int) Math.ceil(q * sorted.size()) - 1;
        idx = Math.max(0, Math.min(sorted.size() - 1, idx));
        return sorted.get(idx);
    }

    private static double round1(double v) {
        return BigDecimal.valueOf(v).setScale(1, RoundingMode.HALF_UP).doubleValue();
    }

    private static double pct(long num, long denom) {
        if (denom <= 0L || num <= 0L) return 0.0;
        return BigDecimal.valueOf(num * 100.0 / denom).setScale(1, RoundingMode.HALF_UP).doubleValue();
    }

    private static String formatSec(long epochSec) {
        return TS_FMT.format(Instant.ofEpochSecond(epochSec).atZone(BUSINESS_ZONE).toLocalDateTime());
    }

    private static boolean asBool(Object v) {
        if (v instanceof Boolean b) return b;
        if (v instanceof Number n) return n.intValue() != 0;
        String s = Objects.toString(v, "").strip().toLowerCase(Locale.ROOT);
        return "1".equals(s) || "true".equals(s);
    }

    private static long asLong(Object v) {
        if (v instanceof Number n) return n.longValue();
        if (v == null) return 0L;
        try { return Long.parseLong(v.toString().strip()); } catch (NumberFormatException e) { return 0L; }
    }

    private static <T> List<T> safeList(List<T> in) {
        return in == null ? List.of() : in;
    }
}
