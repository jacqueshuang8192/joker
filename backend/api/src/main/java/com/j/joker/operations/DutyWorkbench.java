package com.j.joker.operations;

import static com.j.joker.datasource.FlexStore.field;
import static com.j.joker.datasource.FlexStore.select;
import static com.mybatisflex.core.query.QueryMethods.now;
import static org.springframework.http.HttpStatus.*;

import com.j.joker.datasource.FlexStore;
import com.j.joker.mapper.DutyMapper;
import com.mybatisflex.core.row.Row;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.core.env.Environment;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/ops/workbench/duty")
@RequiredArgsConstructor
public class DutyWorkbench {
    private static final String FOLLOW="joker_ops_duty_follow";
    private final FlexStore db;
    private final DutyMapper mapper;
    private final OperationsController access;
    private final Environment env;

    @ModelAttribute void noCache(HttpServletResponse res) { res.setHeader("Cache-Control","no-store"); }

    private record Queue(String read,String write) {}
    private static final Map<String,Queue> QUEUES=Map.of(
            "cases",new Queue("tickets","tickets"),"unassigned",new Queue("ledger","financeWrite"),
            "recon",new Queue("ledger","financeWrite"),"redemptions",new Queue("content","fulfill"));

    private DutyMapper.Filter filter(HttpServletRequest req,String kind,String scope,Long before,Long id,
                                     String q,int limit,boolean write) {
        var user=access.session(req);
        var queue=QUEUES.get(kind);
        if(queue==null) throw new ResponseStatusException(NOT_FOUND);
        if(write ? !user.permissions().contains(queue.write):
                (!user.permissions().contains(queue.read) && !user.permissions().contains(queue.write))) throw new ResponseStatusException(FORBIDDEN);
        String trimmed = q == null ? "" : q.strip();
        if(!Set.of("all","mine","unclaimed","stale").contains(scope) || (before!=null&&before<=0)
                || (id!=null&&id<=0) || trimmed.length() > 64)
            throw new ResponseStatusException(BAD_REQUEST);
        String safeKeyword = trimmed.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        return new DutyMapper.Filter(kind,scope,user.username(),queue.write,
                env.getProperty("JOKER_OPS_ADMIN_PASSWORD","").length()>=12,
                env.getProperty("JOKER_OPS_FINANCE_PASSWORD","").length()>=12,before,id,safeKeyword,limit);
    }

    /** 返回当前登录人员各可见值班队列的实时待办总数。 */
    @GetMapping("/counts")
    public Map<String, Long> counts(HttpServletRequest req) {
        var user = access.session(req);
        var perms = user.permissions();
        Map<String, Long> out = new java.util.LinkedHashMap<>();
        for (String kind : List.of("cases", "unassigned", "recon", "redemptions")) {
            Queue q = QUEUES.get(kind);
            if (perms.contains(q.read) || perms.contains(q.write)) {
                out.put(kind, mapper.countPending(new DutyMapper.Filter(kind, "all", user.username(), q.write, false, false, null, null, "", 1)));
            }
        }
        return out;
    }

    /** 客服与值班 SLA 效能指标（零新表）：近 7/30 日队列积压、分类/来源拆解、账龄分桶、经办人工作量与 24h 波峰。 */
    @GetMapping("/sla")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String, Object> slaMetrics(HttpServletRequest req, @RequestParam(defaultValue = "7") int days) {
        return buildSlaSnapshot(req, days);
    }

    /** 导出客服与值班 SLA 效能报表 CSV（按权限严格隔离）。 */
    @GetMapping("/sla.csv")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public void exportSlaCsv(HttpServletRequest req, HttpServletResponse res,
                             @RequestParam(defaultValue = "7") int days,
                             @RequestParam(defaultValue = "operators") String section) throws java.io.IOException {
        if (!Set.of("operators", "categories", "aging", "hourly").contains(section)) {
            throw new ResponseStatusException(BAD_REQUEST, "导出分区仅支持 operators/categories/aging/hourly");
        }
        var user = access.session(req);
        if (!user.permissions().contains("tickets")) {
            throw new ResponseStatusException(FORBIDDEN, "需要客服工单权限方可导出客服 SLA 报表");
        }
        Map<String, Object> data = buildSlaSnapshot(req, days);
        var out = CsvExport.begin(res, "support-sla-" + section + "-" + days + "d.csv");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> byOp = (List<Map<String, Object>>) data.getOrDefault("byOperator", List.of());
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> byCat = (List<Map<String, Object>>) data.getOrDefault("caseByCategory", List.of());
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> urgent = (List<Map<String, Object>>) data.getOrDefault("urgentOpenCases", List.of());
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> hourly = (List<Map<String, Object>>) data.getOrDefault("hourlyArrivals", List.of());
        switch (section) {
            case "hourly" -> {
                CsvExport.writeRow(out, "时段(北京时间)", "新增工单数", "玩家在线咨询消息数", "总来量");
                for (var r : hourly) {
                    long c = asLong(r.get("cases"));
                    long m = asLong(r.get("chatMessages"));
                    CsvExport.writeRow(out, r.get("label"), c, m, c + m);
                }
            }
            case "categories" -> {
                CsvExport.writeRow(out, "工单分类", "总工单", "已结单", "未结单", "超24h超时",
                        "结单率(%)", "24h达标率(%)", "平均首响(分)", "平均结单(分)");
                for (var r : byCat) {
                    CsvExport.writeRow(out, r.get("category"), r.get("totalCases"), r.get("resolvedCases"),
                            r.get("openCases"), r.get("overdueCases"), r.get("resolutionRatePct"),
                            r.get("within24hRatePct"), r.get("avgFirstRespMin"), r.get("avgCloseMin"));
                }
            }
            case "aging" -> {
                CsvExport.writeRow(out, "工单号", "玩家UID", "分类", "标题", "来源", "经办人", "未读数", "滞留小时", "创建时间");
                for (var r : urgent) {
                    CsvExport.writeRow(out, r.get("id"), r.get("uid"), r.get("category"), r.get("title"),
                            r.get("sourceKind"), r.get("assignee"), r.get("staffUnread"), r.get("ageHours"), r.get("createdAt"));
                }
            }
            default -> {
                CsvExport.writeRow(out, "经办人", "工单总数", "已结工单", "结单率(%)", "工单首响(分)", "工单结单(分)",
                        "工单公开回复", "内部跟进", "在线会话", "已回复会话", "会话首响(分)", "在线回复消息", "触达会话数");
                for (var r : byOp) {
                    CsvExport.writeRow(out, r.get("operator"), r.get("totalCases"), r.get("resolvedCases"),
                            r.get("resolutionRatePct"), r.get("caseAvgFirstRespMin"), r.get("caseAvgCloseMin"),
                            r.get("caseReplies"), r.get("caseInternalNotes"), r.get("chatSessions"),
                            r.get("chatReplied"), r.get("chatAvgFirstRespMin"), r.get("chatStaffMessages"), r.get("chatTouchedSessions"));
                }
            }
        }
        access.auditNewTx(user.username(), "导出客服SLA效能报表", section + "/" + days + "d",
                "经办人数=" + byOp.size() + " · 分类数=" + byCat.size());
    }

    static Double weightedAverage(double weightedSum, long denominator) {
        return denominator > 0L ? Math.round(weightedSum * 10.0 / denominator) / 10.0 : null;
    }

    private Map<String, Object> buildSlaSnapshot(HttpServletRequest req, int days) {
        if (days != 7 && days != 30) {
            throw new ResponseStatusException(BAD_REQUEST, "仅支持 7 日或 30 日 SLA 统计窗口");
        }
        var user = access.session(req);
        var perms = user.permissions();
        boolean adminEnabled = env.getProperty("JOKER_OPS_ADMIN_PASSWORD", "").length() >= 12;
        boolean financeEnabled = env.getProperty("JOKER_OPS_FINANCE_PASSWORD", "").length() >= 12;

        java.time.Instant now = java.time.Instant.now();
        java.time.Instant since = now.minusSeconds(days * 86400L);
        long fromSec = since.getEpochSecond();
        long untilSec = now.getEpochSecond();
        java.time.LocalDateTime nowLocal = java.time.LocalDateTime.ofInstant(now, AgentDailyReports.BUSINESS_ZONE);
        java.time.LocalDateTime sinceLocal = java.time.LocalDateTime.ofInstant(since, AgentDailyReports.BUSINESS_ZONE);
        java.time.LocalDateTime cutoff30m = nowLocal.minusMinutes(30);
        java.time.LocalDateTime cutoff24h = nowLocal.minusHours(24);

        List<Map<String, Object>> queues = new java.util.ArrayList<>();
        Map<String, String> queueLabels = Map.of(
                "cases", "客服工单",
                "unassigned", "未归属渠道订单",
                "recon", "对账差异核查",
                "redemptions", "积分兑换核销");
        for (String kind : List.of("cases", "unassigned", "recon", "redemptions")) {
            Queue q = QUEUES.get(kind);
            if (!perms.contains(q.read) && !perms.contains(q.write)) continue;
            var f = new DutyMapper.Filter(kind, "all", user.username(), q.write, adminEnabled, financeEnabled, null, null, "", 1, nowLocal, cutoff24h);
            Map<String, Object> summary = mapper.queueBacklogSummary(f);
            Map<String, Object> item = new java.util.LinkedHashMap<>();
            item.put("kind", kind);
            item.put("label", queueLabels.get(kind));
            item.put("openCount", asLong(summary == null ? null : summary.get("open_count")));
            item.put("unclaimedCount", asLong(summary == null ? null : summary.get("unclaimed_count")));
            item.put("stale24h", asLong(summary == null ? null : summary.get("stale_24h")));
            item.put("completedWindow", mapper.countCompletedInWindow(kind, fromSec, sinceLocal));
            queues.add(item);
        }
        if (queues.isEmpty()) {
            throw new ResponseStatusException(FORBIDDEN, "当前账号无可见值班或客服队列权限");
        }

        Map<String, Object> out = new java.util.LinkedHashMap<>();
        out.put("windowDays", days);
        out.put("dutyBacklog", queues);

        if (perms.contains("tickets")) {
            List<Map<String, Object>> caseRows = mapper.caseSlaByOperator(fromSec, untilSec);
            List<Map<String, Object>> chatRows = mapper.chatSlaByOperator(sinceLocal, cutoff30m);
            Map<String, Object> chatBacklog = mapper.chatBacklogSummary(cutoff30m, cutoff24h);
            List<Map<String, Object>> eventWorkRows = mapper.caseEventWorkloadByOperator(sinceLocal);
            List<Map<String, Object>> msgWorkRows = mapper.chatMessageWorkloadByOperator(sinceLocal);

            long totalCases = 0, resolvedCases = 0, openCases = 0, overdueCases = 0;
            long firstRespWithin2h = 0, resolvedWithin24h = 0;
            double firstRespWeighted = 0, closeWeighted = 0;
            long firstRespDenom = 0, closeDenom = 0;
            Map<String, Map<String, Object>> merged = new java.util.LinkedHashMap<>();

            for (var r : caseRows) {
                String op = java.util.Objects.toString(r.get("operator_name"), "未分配");
                long tc = asLong(r.get("total_cases"));
                long rc = asLong(r.get("resolved_cases"));
                long oc = asLong(r.get("open_cases"));
                long ov = asLong(r.get("overdue_cases"));
                long frCnt = asLong(r.get("first_resp_count"));
                long fr2h = asLong(r.get("first_resp_within_2h"));
                long res24h = asLong(r.get("resolved_within_24h"));
                Double fr = asDouble(r.get("avg_first_response_min"));
                Double cl = asDouble(r.get("avg_close_min"));
                totalCases += tc;
                resolvedCases += rc;
                openCases += oc;
                overdueCases += ov;
                firstRespWithin2h += fr2h;
                resolvedWithin24h += res24h;
                if (fr != null && frCnt > 0) { firstRespWeighted += fr * frCnt; firstRespDenom += frCnt; }
                if (cl != null && rc > 0) { closeWeighted += cl * rc; closeDenom += rc; }

                Map<String, Object> m = merged.computeIfAbsent(op, DutyWorkbench::newOperatorRow);
                m.put("totalCases", tc);
                m.put("resolvedCases", rc);
                m.put("openCases", oc);
                m.put("overdueCases", ov);
                m.put("resolutionRatePct", tc > 0 ? Math.round(rc * 1000.0 / tc) / 10.0 : 0.0);
                m.put("caseAvgFirstRespMin", fr);
                m.put("caseAvgCloseMin", cl);
            }

            long totalChats = 0, repliedChats = 0, closedChats = 0;
            double chatRespWeighted = 0;
            long chatRespDenom = 0;
            for (var r : chatRows) {
                String op = java.util.Objects.toString(r.get("operator_name"), "未分配");
                long ts = asLong(r.get("total_sessions"));
                long rep = asLong(r.get("replied_sessions"));
                long cl = asLong(r.get("closed_sessions"));
                long ov30 = asLong(r.get("overdue_30m"));
                Double fr = asDouble(r.get("avg_first_response_min"));
                totalChats += ts;
                repliedChats += rep;
                closedChats += cl;
                if (fr != null && rep > 0) { chatRespWeighted += fr * rep; chatRespDenom += rep; }

                Map<String, Object> m = merged.computeIfAbsent(op, DutyWorkbench::newOperatorRow);
                m.put("chatSessions", ts);
                m.put("chatReplied", rep);
                m.put("chatClosed", cl);
                m.put("chatOverdue30m", ov30);
                m.put("chatAvgFirstRespMin", fr);
            }

            for (var ev : eventWorkRows) {
                String op = java.util.Objects.toString(ev.get("operator_name"), "");
                if (op.isEmpty()) continue;
                Map<String, Object> m = merged.computeIfAbsent(op, DutyWorkbench::newOperatorRow);
                m.put("caseReplies", asLong(ev.get("public_replies")));
                m.put("caseInternalNotes", asLong(ev.get("internal_notes")));
                m.put("caseClosures", asLong(ev.get("closures")));
            }
            for (var mw : msgWorkRows) {
                String op = java.util.Objects.toString(mw.get("operator_name"), "");
                if (op.isEmpty()) continue;
                Map<String, Object> m = merged.computeIfAbsent(op, DutyWorkbench::newOperatorRow);
                m.put("chatStaffMessages", asLong(mw.get("staff_messages")));
                m.put("chatTouchedSessions", asLong(mw.get("touched_sessions")));
            }

            Map<String, Object> caseSummary = new java.util.LinkedHashMap<>();
            caseSummary.put("totalCases", totalCases);
            caseSummary.put("resolvedCases", resolvedCases);
            caseSummary.put("openCases", openCases);
            caseSummary.put("overdueCases", overdueCases);
            caseSummary.put("resolutionRatePct", totalCases > 0 ? Math.round(resolvedCases * 1000.0 / totalCases) / 10.0 : 0.0);
            caseSummary.put("within2hFirstRespPct", firstRespDenom > 0 ? Math.round(firstRespWithin2h * 1000.0 / firstRespDenom) / 10.0 : null);
            caseSummary.put("within24hResolvePct", resolvedCases > 0 ? Math.round(resolvedWithin24h * 1000.0 / resolvedCases) / 10.0 : null);
            caseSummary.put("avgFirstResponseMin", weightedAverage(firstRespWeighted, firstRespDenom));
            caseSummary.put("avgCloseMin", weightedAverage(closeWeighted, closeDenom));

            Map<String, Object> chatSummary = new java.util.LinkedHashMap<>();
            chatSummary.put("activeWindowSessions", totalChats);
            chatSummary.put("repliedSessions", repliedChats);
            chatSummary.put("closedSessions", closedChats);
            chatSummary.put("avgFirstResponseMin", weightedAverage(chatRespWeighted, chatRespDenom));
            chatSummary.put("openSessions", asLong(chatBacklog == null ? null : chatBacklog.get("open_sessions")));
            chatSummary.put("waitingPlayer", asLong(chatBacklog == null ? null : chatBacklog.get("waiting_player")));
            chatSummary.put("overdue30m", asLong(chatBacklog == null ? null : chatBacklog.get("overdue_30m")));
            chatSummary.put("overdue24h", asLong(chatBacklog == null ? null : chatBacklog.get("overdue_24h")));

            // 分类拆解与来源拆解
            List<Map<String, Object>> byCategory = new java.util.ArrayList<>();
            for (var r : mapper.caseSlaByCategory(fromSec, untilSec)) {
                long tc = asLong(r.get("total_cases"));
                long rc = asLong(r.get("resolved_cases"));
                long res24 = asLong(r.get("resolved_within_24h"));
                Map<String, Object> m = new java.util.LinkedHashMap<>();
                m.put("category", java.util.Objects.toString(r.get("category"), "未分类"));
                m.put("totalCases", tc);
                m.put("resolvedCases", rc);
                m.put("openCases", asLong(r.get("open_cases")));
                m.put("overdueCases", asLong(r.get("overdue_cases")));
                m.put("resolutionRatePct", tc > 0 ? Math.round(rc * 1000.0 / tc) / 10.0 : 0.0);
                m.put("within24hRatePct", rc > 0 ? Math.round(res24 * 1000.0 / rc) / 10.0 : null);
                m.put("avgFirstRespMin", asDouble(r.get("avg_first_response_min")));
                m.put("avgCloseMin", asDouble(r.get("avg_close_min")));
                byCategory.add(m);
            }

            List<Map<String, Object>> bySource = new java.util.ArrayList<>();
            for (var r : mapper.caseSlaBySource(fromSec, untilSec)) {
                long tc = asLong(r.get("total_cases"));
                long rc = asLong(r.get("resolved_cases"));
                Map<String, Object> m = new java.util.LinkedHashMap<>();
                m.put("sourceKind", java.util.Objects.toString(r.get("source_kind"), "manual"));
                m.put("totalCases", tc);
                m.put("resolvedCases", rc);
                m.put("openCases", asLong(r.get("open_cases")));
                m.put("resolutionRatePct", tc > 0 ? Math.round(rc * 1000.0 / tc) / 10.0 : 0.0);
                m.put("avgFirstRespMin", asDouble(r.get("avg_first_response_min")));
                m.put("avgCloseMin", asDouble(r.get("avg_close_min")));
                bySource.add(m);
            }

            // 积压账龄分桶（零填充固定顺序）
            Map<String, Map<String, Object>> caseBucketMap = new java.util.HashMap<>();
            for (var r : mapper.caseAgingBuckets()) caseBucketMap.put(java.util.Objects.toString(r.get("bucket"), ""), r);
            List<Map<String, Object>> caseAging = new java.util.ArrayList<>();
            for (String[] spec : new String[][]{
                    {"lt_2h", "2小时内"}, {"2h_12h", "2-12小时"}, {"12h_24h", "12-24小时"},
                    {"24h_72h", "24-72小时"}, {"gt_72h", "超72小时"}}) {
                var r = caseBucketMap.get(spec[0]);
                caseAging.add(Map.of(
                        "bucket", spec[0],
                        "label", spec[1],
                        "count", r == null ? 0L : asLong(r.get("case_count")),
                        "unclaimed", r == null ? 0L : asLong(r.get("unclaimed_count")),
                        "unread", r == null ? 0L : asLong(r.get("unread_count"))));
            }

            Map<String, Map<String, Object>> chatBucketMap = new java.util.HashMap<>();
            for (var r : mapper.chatAgingBuckets(nowLocal)) chatBucketMap.put(java.util.Objects.toString(r.get("bucket"), ""), r);
            List<Map<String, Object>> chatAging = new java.util.ArrayList<>();
            for (String[] spec : new String[][]{
                    {"lt_15m", "15分钟内"}, {"15m_30m", "15-30分钟"}, {"30m_2h", "30分-2小时"},
                    {"2h_24h", "2-24小时"}, {"gt_24h", "超24小时"}}) {
                var r = chatBucketMap.get(spec[0]);
                chatAging.add(Map.of(
                        "bucket", spec[0],
                        "label", spec[1],
                        "count", r == null ? 0L : asLong(r.get("session_count")),
                        "unclaimed", r == null ? 0L : asLong(r.get("unclaimed_count"))));
            }

            List<Map<String, Object>> urgentOpen = new java.util.ArrayList<>();
            for (var r : mapper.urgentOpenCases()) {
                Map<String, Object> m = new java.util.LinkedHashMap<>();
                m.put("id", asLong(r.get("id")));
                m.put("uid", asLong(r.get("uid")));
                m.put("category", java.util.Objects.toString(r.get("category"), "未分类"));
                m.put("title", java.util.Objects.toString(r.get("title"), ""));
                m.put("assignee", java.util.Objects.toString(r.get("assignee"), ""));
                m.put("sourceKind", java.util.Objects.toString(r.get("source_kind"), "manual"));
                m.put("staffUnread", asLong(r.get("staff_unread")));
                m.put("ageHours", asLong(r.get("age_hours")));
                m.put("createdAt", r.get("created_at") == null ? "" : r.get("created_at").toString().replace('T', ' '));
                urgentOpen.add(m);
            }

            Map<Integer, Long> caseByHr = new java.util.HashMap<>();
            for (var r : mapper.hourlyCaseArrivals(fromSec, untilSec)) caseByHr.put((int) asLong(r.get("hour_bj")), asLong(r.get("case_count")));
            Map<Integer, Long> chatByHr = new java.util.HashMap<>();
            for (var r : mapper.hourlyChatPlayerMessages(sinceLocal)) chatByHr.put((int) asLong(r.get("hour_bj")), asLong(r.get("message_count")));
            List<Map<String, Object>> hourlyArrivals = new java.util.ArrayList<>(24);
            for (int h = 0; h < 24; h++) {
                hourlyArrivals.add(Map.of(
                        "hour", h,
                        "label", String.format(java.util.Locale.ROOT, "%02d:00", h),
                        "cases", caseByHr.getOrDefault(h, 0L),
                        "chatMessages", chatByHr.getOrDefault(h, 0L)));
            }

            out.put("caseSla", caseSummary);
            out.put("chatSla", chatSummary);
            out.put("byOperator", new java.util.ArrayList<>(merged.values()));
            out.put("caseByCategory", byCategory);
            out.put("caseBySource", bySource);
            out.put("caseAging", caseAging);
            out.put("chatAging", chatAging);
            out.put("urgentOpenCases", urgentOpen);
            out.put("hourlyArrivals", hourlyArrivals);
        }
        return out;
    }

    private static Map<String, Object> newOperatorRow(String operator) {
        Map<String, Object> row = new java.util.LinkedHashMap<>();
        row.put("operator", operator);
        row.put("totalCases", 0L);
        row.put("resolvedCases", 0L);
        row.put("openCases", 0L);
        row.put("overdueCases", 0L);
        row.put("resolutionRatePct", 0.0);
        row.put("caseAvgFirstRespMin", null);
        row.put("caseAvgCloseMin", null);
        row.put("caseReplies", 0L);
        row.put("caseInternalNotes", 0L);
        row.put("caseClosures", 0L);
        row.put("chatSessions", 0L);
        row.put("chatReplied", 0L);
        row.put("chatClosed", 0L);
        row.put("chatOverdue30m", 0L);
        row.put("chatAvgFirstRespMin", null);
        row.put("chatStaffMessages", 0L);
        row.put("chatTouchedSessions", 0L);
        return row;
    }

    private static long asLong(Object val) {
        return val instanceof Number n ? n.longValue() : 0L;
    }

    private static Double asDouble(Object val) {
        return val instanceof Number n ? n.doubleValue() : null;
    }

    @GetMapping("/{kind}")
    public List<Map<String,Object>> pending(HttpServletRequest req,@PathVariable String kind,
            @RequestParam(defaultValue="all") String scope,@RequestParam(required=false) Long before,
            @RequestParam(defaultValue="") String q) {
        return mapper.pending(filter(req,kind,scope,before,null,q,26,false));
    }

    /** 导出当前值班待办队列交接单 CSV。 */
    @GetMapping("/{kind}.csv")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public void exportCsv(HttpServletRequest req, HttpServletResponse res, @PathVariable String kind,
                          @RequestParam(defaultValue = "all") String scope,
                          @RequestParam(defaultValue = "") String q) throws java.io.IOException {
        var f = filter(req, kind, scope, null, null, q, 2000, false);
        var rows = mapper.pending(f);
        var out = CsvExport.begin(res, "duty-" + kind + "-" + scope + ".csv");
        CsvExport.writeRow(out, "队列", "记录编号", "玩家UID", "业务摘要", "当前经办人", "等待小时", "进入队列时间", "最近交接说明", "交接人");
        for (var r : rows) {
            CsvExport.writeRow(out,
                    kind,
                    r.get("id"),
                    r.get("uid"),
                    r.get("reference"),
                    r.get("owner") == null ? "待认领" : r.get("owner"),
                    r.getOrDefault("pendingHours", r.get("pending_hours")),
                    r.getOrDefault("pendingSince", r.get("pending_since")),
                    r.get("handoff"),
                    r.getOrDefault("lastOperator", r.get("last_operator")));
        }
        access.auditNewTx(f.login(), "导出值班交接单", kind + "/" + scope, "条数=" + rows.size());
    }

    /** 撤销经办权限后永久释放对应待办，重新启用账号或恢复岗位不会使旧认领复活。 */
    static void releaseLostAccess(FlexStore db,long account,Set<String> permissions) {
        var kinds=QUEUES.entrySet().stream().filter(entry->!entry.getKey().equals("cases")
                && !permissions.contains(entry.getValue().write)).map(Map.Entry::getKey).toList();
        if(kinds.isEmpty()) return;
        var values=new Row().setRaw("owner_id","NULL").setRaw("revision",field("revision").add(1));
        db.update(FOLLOW,values,field("owner_id").eq(account).and(field("kind").in(kinds)));
    }

    /** 与账号管理使用相同锁序。撤权事务提交后，旧会话不能再为自己登记一笔新认领。 */
    private long lockOperator(HttpServletRequest req,DutyMapper.Filter filter) {
        if(filter.login().equals("admin")) return -1;
        if(filter.login().equals("finance")) return -3;
        var session=req.getSession(false);
        long id=((Number)session.getAttribute("joker.operatorId")).longValue();
        var account=field("id").eq(id);
        var roles=db.rows(select("joker_ops_account","role_id").where(account));
        if(roles.isEmpty()) throw new ResponseStatusException(UNAUTHORIZED);
        long role=roles.getFirst().getLong("role_id");
        var grants=db.rows(select("joker_ops_role","permissions").where(field("id").eq(role)).forUpdate());
        if(grants.isEmpty() || !List.of(grants.getFirst().getString("permissions").split(",")).contains(filter.writer()))
            throw new ResponseStatusException(FORBIDDEN);
        var current=db.rows(select("joker_ops_account","id").where(account).and(field("role_id").eq(role))
                .and(field("revision").eq(session.getAttribute("joker.revision"))).and(field("enabled").eq(true)).forUpdate());
        if(current.isEmpty()) throw new ResponseStatusException(UNAUTHORIZED);
        return id;
    }

    public record Handoff(String action,long revision,String note) {}

    @Transactional(isolation=Isolation.READ_COMMITTED)
    @PostMapping(value="/{kind}/{id}/handoff",headers="X-Joker-Ops=1",consumes="application/json")
    public void handoff(HttpServletRequest req, @PathVariable String kind,@PathVariable long id,@RequestBody Handoff input) {
        var filter=filter(req,kind,"all",null,id,"",1,true);
        if(kind.equals("cases")) throw new ResponseStatusException(BAD_REQUEST,"请通过原工单认领或填写跟进");
        if(input.action==null || !Set.of("claim","release","note").contains(input.action) || input.revision<0)
            throw new ResponseStatusException(BAD_REQUEST,"操作或版本无效");
        String note=input.note==null?"":input.note.strip();
        if(note.length()>500 || (!input.action.equals("claim") && note.isEmpty()))
            throw new ResponseStatusException(BAD_REQUEST,"请填写 1 至 500 字的交接说明");
        // 同源的财务或核销操作也锁原记录。先锁业务行，避免业务已经完成后又产生一条新交接。
        long operatorId=lockOperator(req,filter);
        if(mapper.lockPending(kind,id)==null) throw new ResponseStatusException(CONFLICT,"该记录已结束或不存在");
        var row=mapper.pending(filter).getFirst();
        long revision=((Number)row.get("revision")).longValue();
        if(revision!=input.revision) throw new ResponseStatusException(CONFLICT,"交接记录已有更新，请刷新后重试");
        String owner=(String)row.get("owner");
        String who=filter.login();
        // 后续认领不改写上一段交接文字的署名。
        var values=Row.of("revision",revision+1).setRaw("updated_at",now());
        if(!note.isEmpty()) values.set("note",note).set("operator_name",who);
        else if(revision==0) values.set("operator_name",who);
        String action=switch(input.action) {
            case "claim" -> {
                if(owner!=null) throw new ResponseStatusException(CONFLICT,"该记录已有人认领");
                values.set("owner_id",operatorId);
                yield "认领待办";
            }
            case "release" -> {
                if(!who.equals(owner)) throw new ResponseStatusException(CONFLICT,"仅当前经办人可以交回待办");
                values.setRaw("owner_id","NULL");
                yield "交回待办";
            }
            default -> "值班交接";
        };
        var key=field("kind").eq(kind).and(field("source_id").eq(id));
        if(revision==0) db.insert(FOLLOW,values.set("kind",kind).set("source_id",id));
        else db.update(FOLLOW,values,key);
        access.audit(who,action,kind+"/"+id,note);
    }
}
