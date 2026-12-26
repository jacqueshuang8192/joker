package com.j.joker.operations;

import com.j.joker.mapper.AgentMemberCardBurnMapper;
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
 * 双门户：代理直属会员房卡耗损、活跃补卡商机与派卡动销诊断服务（严格零新表、MySQL 5.7 兼容）。
 * <ul>
 *   <li>运营模式（{@code analyzeOps}）：支持按单代理或全服在业代理透视，含 {@code topAgents} 动销效率榜。</li>
 *   <li>代理门户模式（{@code analyzeAgency}）：严格锁定 {@code selfAgentId}，严禁返回任何其他代理或平台全局字段。</li>
 * </ul>
 */
@Service
public class AgentMemberCardBurnService {
    private static final ZoneId BUSINESS_ZONE = AgentDailyReports.BUSINESS_ZONE;
    private static final DateTimeFormatter TS_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final Set<Integer> ALLOWED_DAYS = Set.of(7, 14, 30);
    private static final Set<String> OPS_SECTIONS = Set.of("topAgents", "replenishLeads", "dispatchAudit", "heavyBurners");
    private static final Set<String> AGENCY_SECTIONS = Set.of("replenishLeads", "dispatchAudit", "heavyBurners");
    private static final int OPS_AGENT_LIMIT = 200;
    private static final int MEMBER_LIMIT = 2_000;
    private static final int DISPATCH_LIMIT = 2_000;
    private static final long CACHE_TTL_MS = 60_000L;

    private final AgentMemberCardBurnMapper mapper;
    private final ConcurrentHashMap<String, CacheEntry> cache = new ConcurrentHashMap<>();

    private record CacheEntry(long expiresAtMs, Map<String, Object> data) {}

    private static final class AgentScoreAcc {
        final long agentId;
        final String username;
        final long cardStock;
        long boundMembers;
        long activeMembers;
        long lowCardLeads;
        long dispatchedCards;
        long dispatchedMembers;
        long activatedDispatchMembers;
        long hoardingMembers;
        BigDecimal memberPaidYuan = BigDecimal.ZERO;

        AgentScoreAcc(long agentId, String username, long cardStock) {
            this.agentId = agentId;
            this.username = username;
            this.cardStock = cardStock;
        }
    }

    public AgentMemberCardBurnService(AgentMemberCardBurnMapper mapper) {
        this.mapper = mapper;
    }

    public static void validateCsvSection(String section, boolean opsMode) {
        Set<String> allowed = opsMode ? OPS_SECTIONS : AGENCY_SECTIONS;
        if (section == null || !allowed.contains(section.strip())) {
            throw new ResponseStatusException(BAD_REQUEST,
                    opsMode ? "导出维度仅支持 topAgents、replenishLeads、dispatchAudit 或 heavyBurners"
                            : "导出维度仅支持 replenishLeads、dispatchAudit 或 heavyBurners");
        }
    }

    public Map<String, Object> analyzeOps(int days, Long agentId, boolean refresh) {
        if (!ALLOWED_DAYS.contains(days)) {
            throw new ResponseStatusException(BAD_REQUEST, "统计窗口仅支持 7、14 或 30 天");
        }
        if (agentId != null && agentId <= 1L) {
            throw new ResponseStatusException(BAD_REQUEST, "代理 ID 无效");
        }
        String cacheKey = "ops:" + days + ":" + (agentId == null ? "all" : agentId);
        long nowMs = System.currentTimeMillis();
        if (!refresh) {
            CacheEntry hit = cache.get(cacheKey);
            if (hit != null && hit.expiresAtMs() > nowMs) return hit.data();
        }
        Map<String, Object> data = compute(days, agentId, true);
        cache.entrySet().removeIf(e -> e.getValue().expiresAtMs() <= nowMs);
        if (cache.size() >= 32) cache.clear();
        cache.put(cacheKey, new CacheEntry(nowMs + CACHE_TTL_MS, data));
        return data;
    }

    public Map<String, Object> analyzeAgency(long selfAgentId, int days) {
        if (selfAgentId <= 1L) {
            throw new ResponseStatusException(BAD_REQUEST, "代理会话无效");
        }
        if (!ALLOWED_DAYS.contains(days)) {
            throw new ResponseStatusException(BAD_REQUEST, "统计窗口仅支持 7、14 或 30 天");
        }
        return compute(days, selfAgentId, false);
    }

    private Map<String, Object> compute(int days, Long scopedAgentId, boolean opsMode) {
        LocalDate today = LocalDate.now(BUSINESS_ZONE);
        LocalDate fromDay = today.minusDays(days - 1L);
        long fromSec = AgentDailyReports.start(fromDay);
        long untilSec = AgentDailyReports.start(today.plusDays(1L));
        LocalDateTime sinceLocal = fromDay.atStartOfDay();
        LocalDateTime nowBj = LocalDateTime.now(BUSINESS_ZONE);

        List<Map<String, Object>> agentsRaw = safeList(mapper.listActiveAgents(scopedAgentId, opsMode ? OPS_AGENT_LIMIT : 1));
        Map<Long, AgentScoreAcc> agentAccs = new LinkedHashMap<>();
        List<Long> agentIds = new ArrayList<>(agentsRaw.size());
        for (var a : agentsRaw) {
            long aid = asLong(a.get("id"));
            if (aid <= 1L) continue;
            agentIds.add(aid);
            agentAccs.put(aid, new AgentScoreAcc(
                    aid,
                    Objects.toString(a.get("username"), ""),
                    Math.max(0L, asLong(a.get("cardcount")))));
        }

        List<Map<String, Object>> membersRaw = agentIds.isEmpty()
                ? List.of()
                : safeList(mapper.listBoundMembersByAgents(agentIds, MEMBER_LIMIT));
        List<Map<String, Object>> dispatchesRaw = agentIds.isEmpty()
                ? List.of()
                : safeList(mapper.listWindowCardDispatches(agentIds, fromSec, untilSec, DISPATCH_LIMIT));

        // 汇总成员档案与派卡记录（以 memberUid 为主键）
        Map<Long, Map<String, Object>> memberByUid = new LinkedHashMap<>();
        for (var m : membersRaw) {
            long uid = asLong(m.get("uid"));
            if (uid <= 0L) continue;
            memberByUid.putIfAbsent(uid, m);
        }
        Map<Long, Map<String, Object>> dispatchByUid = new HashMap<>();
        for (var d : dispatchesRaw) {
            long uid = asLong(d.get("uid"));
            if (uid <= 0L) continue;
            // 若同玩家在多代理间存在记录，仅归属给已加载范围内最大派发条
            dispatchByUid.merge(uid, d, (a, b) -> asLong(a.get("dispatched_cards")) >= asLong(b.get("dispatched_cards")) ? a : b);
        }

        Set<Long> uidPool = new LinkedHashSet<>(memberByUid.keySet());
        uidPool.addAll(dispatchByUid.keySet());

        Map<Long, Map<String, Object>> friendByUid = new HashMap<>();
        Map<Long, Map<String, Object>> douniuByUid = new HashMap<>();
        Map<Long, Map<String, Object>> ordersByUid = new HashMap<>();
        if (!uidPool.isEmpty()) {
            List<Long> idList = new ArrayList<>(uidPool);
            for (int i = 0; i < idList.size(); i += 500) {
                List<Long> chunk = idList.subList(i, Math.min(i + 500, idList.size()));
                for (var fr : safeList(mapper.aggregateMemberFriendTables(chunk, sinceLocal))) {
                    friendByUid.put(asLong(fr.get("uid")), fr);
                }
                for (var dn : safeList(mapper.aggregateMemberDouniuActivities(chunk, sinceLocal))) {
                    douniuByUid.put(asLong(dn.get("uid")), dn);
                }
            }
            for (int i = 0; i < idList.size(); i += 300) {
                List<Long> chunk = idList.subList(i, Math.min(i + 300, idList.size()));
                for (var ord : safeList(mapper.aggregateMemberWindowOrders(chunk, fromSec, untilSec))) {
                    ordersByUid.put(asLong(ord.get("uid")), ord);
                }
            }
        }

        List<Map<String, Object>> replenishLeads = new ArrayList<>();
        List<Map<String, Object>> dispatchAudit = new ArrayList<>();
        List<Map<String, Object>> heavyBurners = new ArrayList<>();

        long totalActiveMembers = 0L;
        long totalDispatchedCards = 0L;
        long totalDispatchedMembers = 0L;
        long activatedDispatchMembers = 0L;
        long hoardingCount = 0L;
        long urgentLeadsCount = 0L;
        long totalHostedRooms = 0L;
        BigDecimal totalMemberPaidYuan = BigDecimal.ZERO;

        for (long uid : uidPool) {
            var m = memberByUid.get(uid);
            var d = dispatchByUid.get(uid);
            long aid = m != null ? asLong(m.get("agent_id")) : (d != null ? asLong(d.get("agent_id")) : 0L);
            AgentScoreAcc aAcc = agentAccs.get(aid);
            if (aAcc == null) continue;

            String nickName = m == null ? "" : Objects.toString(m.get("nick_name"), "");
            boolean banned = m != null && !"1".equals(Objects.toString(m.get("state"), "1"));
            long cardBalance = m == null ? 0L : Math.max(0L, asLong(m.get("card_count")));
            LocalDateTime lastLogin = m == null ? null : toLocalDateTime(m.get("last_login"));
            boolean loggedInWindow = lastLogin != null && !lastLogin.isBefore(sinceLocal);

            var fr = friendByUid.get(uid);
            var dn = douniuByUid.get(uid);
            var ord = ordersByUid.get(uid);

            long friendTables = fr == null ? 0L : asLong(fr.get("friend_tables"));
            long friendHosted = fr == null ? 0L : asLong(fr.get("friend_hosted"));
            long douniuHosted = dn == null ? 0L : asLong(dn.get("douniu_hosted"));
            long douniuCards = dn == null ? 0L : asLong(dn.get("douniu_cards"));
            long hostedRooms = friendHosted + douniuHosted;
            long activityCount = friendTables + douniuHosted;
            long estCardBurn = friendHosted * 2L + (douniuCards > 0L ? douniuCards : douniuHosted * 4L)
                    + Math.max(0L, friendTables - friendHosted);

            long dispatchCount = d == null ? 0L : asLong(d.get("dispatch_count"));
            long dispatchedCards = d == null ? 0L : asLong(d.get("dispatched_cards"));
            long lastDispatchSec = d == null ? 0L : asLong(d.get("last_dispatch_sec"));

            long paidOrders = ord == null ? 0L : asLong(ord.get("paid_orders"));
            BigDecimal paidYuan = ord == null ? BigDecimal.ZERO : asDecimal(ord.get("paid_yuan"));

            if (m != null) aAcc.boundMembers++;
            boolean active = activityCount > 0L || loggedInWindow;
            if (active) {
                totalActiveMembers++;
                aAcc.activeMembers++;
            }
            totalHostedRooms += hostedRooms;
            totalMemberPaidYuan = totalMemberPaidYuan.add(paidYuan);
            aAcc.memberPaidYuan = aAcc.memberPaidYuan.add(paidYuan);

            // 1. 活跃低卡补卡商机（严禁向封禁账号推荐补卡）
            if (!banned && active && cardBalance <= 10L && (activityCount > 0L || paidOrders > 0L)) {
                String urgency;
                String urgencyLabel;
                int suggestedCards;
                if (cardBalance == 0L && (activityCount >= 2L || hostedRooms >= 1L)) {
                    urgency = "urgent";
                    urgencyLabel = "断卡急补";
                    urgentLeadsCount++;
                    suggestedCards = (int) Math.min(200L, Math.max(20L, estCardBurn * 2L));
                } else if (cardBalance <= 5L) {
                    urgency = "soon";
                    urgencyLabel = "低卡预警";
                    suggestedCards = (int) Math.min(100L, Math.max(10L, estCardBurn));
                } else {
                    urgency = "follow";
                    urgencyLabel = "活跃关注";
                    suggestedCards = 10;
                }
                aAcc.lowCardLeads++;
                Map<String, Object> lead = new LinkedHashMap<>();
                if (opsMode) {
                    lead.put("agentId", aid);
                    lead.put("agentUsername", aAcc.username);
                }
                lead.put("uid", uid);
                lead.put("nickName", nickName);
                lead.put("cardBalance", cardBalance);
                lead.put("friendTables", friendTables);
                lead.put("hostedRooms", hostedRooms);
                lead.put("estCardBurn", estCardBurn);
                lead.put("dispatchedCards", dispatchedCards);
                lead.put("paidYuan", yuan(paidYuan));
                lead.put("suggestedCards", suggestedCards);
                lead.put("urgency", urgency);
                lead.put("urgencyLabel", urgencyLabel);
                lead.put("lastLoginAt", lastLogin == null ? "" : TS_FMT.format(lastLogin));
                lead.put("_rank", "urgent".equals(urgency) ? 0 : ("soon".equals(urgency) ? 1 : 2));
                replenishLeads.add(lead);
            }

            // 2. 派卡动销与囤卡套利诊断
            if (dispatchedCards > 0L) {
                totalDispatchedCards += dispatchedCards;
                totalDispatchedMembers++;
                aAcc.dispatchedCards += dispatchedCards;
                aAcc.dispatchedMembers++;

                String status;
                String statusLabel;
                if (activityCount >= 2L || (activityCount >= 1L && cardBalance < dispatchedCards)) {
                    status = "active_burn";
                    statusLabel = "健康动销";
                    activatedDispatchMembers++;
                    aAcc.activatedDispatchMembers++;
                } else if (dispatchedCards >= 20L && activityCount == 0L && cardBalance >= dispatchedCards) {
                    status = "hoarding_risk";
                    statusLabel = "疑似囤卡/未耗";
                    hoardingCount++;
                    aAcc.hoardingMembers++;
                } else {
                    status = "low_activity";
                    statusLabel = "低活待跟进";
                }

                Map<String, Object> audit = new LinkedHashMap<>();
                if (opsMode) {
                    audit.put("agentId", aid);
                    audit.put("agentUsername", aAcc.username);
                }
                audit.put("uid", uid);
                audit.put("nickName", nickName);
                audit.put("banned", banned);
                audit.put("dispatchCount", dispatchCount);
                audit.put("dispatchedCards", dispatchedCards);
                audit.put("cardBalance", cardBalance);
                audit.put("activityCount", activityCount);
                audit.put("hostedRooms", hostedRooms);
                audit.put("paidYuan", yuan(paidYuan));
                audit.put("status", status);
                audit.put("statusLabel", statusLabel);
                audit.put("lastDispatchAt", formatEpoch(lastDispatchSec));
                audit.put("_rank", "hoarding_risk".equals(status) ? 0 : ("low_activity".equals(status) ? 1 : 2));
                dispatchAudit.add(audit);
            }

            // 3. 高频开房主力会员
            if (hostedRooms > 0L || activityCount >= 3L) {
                Map<String, Object> hb = new LinkedHashMap<>();
                if (opsMode) {
                    hb.put("agentId", aid);
                    hb.put("agentUsername", aAcc.username);
                }
                hb.put("uid", uid);
                hb.put("nickName", nickName);
                hb.put("banned", banned);
                hb.put("friendTables", friendTables);
                hb.put("friendHosted", friendHosted);
                hb.put("douniuHosted", douniuHosted);
                hb.put("hostedRooms", hostedRooms);
                hb.put("estCardBurn", estCardBurn);
                hb.put("cardBalance", cardBalance);
                hb.put("dispatchedCards", dispatchedCards);
                hb.put("paidOrders", paidOrders);
                hb.put("paidYuan", yuan(paidYuan));
                hb.put("lastLoginAt", lastLogin == null ? "" : TS_FMT.format(lastLogin));
                heavyBurners.add(hb);
            }
        }

        replenishLeads.sort(Comparator.comparingInt((Map<String, Object> r) -> (Integer) r.get("_rank"))
                .thenComparing(Comparator.comparingLong((Map<String, Object> r) -> asLong(r.get("estCardBurn"))).reversed())
                .thenComparingLong(r -> asLong(r.get("cardBalance"))));
        for (var r : replenishLeads) r.remove("_rank");
        if (replenishLeads.size() > 150) replenishLeads = new ArrayList<>(replenishLeads.subList(0, 150));

        dispatchAudit.sort(Comparator.comparingInt((Map<String, Object> r) -> (Integer) r.get("_rank"))
                .thenComparing(Comparator.comparingLong((Map<String, Object> r) -> asLong(r.get("dispatchedCards"))).reversed()));
        for (var r : dispatchAudit) r.remove("_rank");
        if (dispatchAudit.size() > 150) dispatchAudit = new ArrayList<>(dispatchAudit.subList(0, 150));

        heavyBurners.sort(Comparator.comparingLong((Map<String, Object> r) -> asLong(r.get("hostedRooms"))).reversed()
                .thenComparing(Comparator.comparingLong((Map<String, Object> r) -> asLong(r.get("estCardBurn"))).reversed()));
        if (heavyBurners.size() > 150) heavyBurners = new ArrayList<>(heavyBurners.subList(0, 150));

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("days", days);
        summary.put("fromDay", fromDay.toString());
        summary.put("untilDay", today.toString());
        summary.put("sampledMembers", memberByUid.size());
        summary.put("activeMembers", totalActiveMembers);
        summary.put("replenishLeadCount", replenishLeads.size());
        summary.put("urgentLeadCount", urgentLeadsCount);
        summary.put("windowDispatchedCards", totalDispatchedCards);
        summary.put("dispatchedMembers", totalDispatchedMembers);
        summary.put("dispatchActivationPct", pct(activatedDispatchMembers, totalDispatchedMembers));
        summary.put("hoardingRiskCount", hoardingCount);
        summary.put("totalHostedRooms", totalHostedRooms);
        summary.put("memberPaidYuan", yuan(totalMemberPaidYuan));
        if (!opsMode && !agentAccs.isEmpty()) {
            summary.put("selfCardStock", agentAccs.values().iterator().next().cardStock);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("generatedAt", TS_FMT.format(nowBj));
        result.put("mode", opsMode ? "ops" : "agency");
        result.put("summary", summary);
        result.put("replenishLeads", replenishLeads);
        result.put("dispatchAudit", dispatchAudit);
        result.put("heavyBurners", heavyBurners);

        if (opsMode) {
            List<Map<String, Object>> topAgents = new ArrayList<>(agentAccs.size());
            for (var a : agentAccs.values()) {
                if (a.boundMembers == 0L && a.dispatchedCards == 0L) continue;
                double actPct = pct(a.activatedDispatchMembers, a.dispatchedMembers);
                String eff = a.hoardingMembers > 0L
                        ? "存在囤卡风险"
                        : (a.lowCardLeads >= 3L ? "待补卡商机多" : (actPct >= 60.0 ? "动销良好" : "常规运营"));
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("agentId", a.agentId);
                row.put("username", a.username);
                row.put("cardStock", a.cardStock);
                row.put("boundMembers", a.boundMembers);
                row.put("activeMembers", a.activeMembers);
                row.put("lowCardLeads", a.lowCardLeads);
                row.put("windowDispatched", a.dispatchedCards);
                row.put("activatedDispatchPct", actPct);
                row.put("hoardingCount", a.hoardingMembers);
                row.put("memberPaidYuan", yuan(a.memberPaidYuan));
                row.put("efficiencyLabel", eff);
                topAgents.add(row);
            }
            topAgents.sort(Comparator.comparingLong((Map<String, Object> r) -> asLong(r.get("hoardingCount"))).reversed()
                    .thenComparing(Comparator.comparingLong((Map<String, Object> r) -> asLong(r.get("lowCardLeads"))).reversed())
                    .thenComparing(Comparator.comparingLong((Map<String, Object> r) -> asLong(r.get("windowDispatched"))).reversed()));
            result.put("topAgents", topAgents);
        }

        return result;
    }

    @SuppressWarnings("unchecked")
    public void writeCsv(OutputStream out, String section, Map<String, Object> data, boolean opsMode) throws IOException {
        validateCsvSection(section, opsMode);
        switch (section.strip()) {
            case "topAgents" -> {
                CsvExport.writeRow(out, "代理ID", "代理账号", "当前库存", "直属会员数", "窗口活跃会员",
                        "待补卡商机", "窗口派卡(张)", "派卡动销率(%)", "疑似囤卡人数", "会员充值(元)", "动销诊断");
                for (var r : (List<Map<String, Object>>) data.getOrDefault("topAgents", List.of())) {
                    CsvExport.writeRow(out, r.get("agentId"), r.get("username"), r.get("cardStock"),
                            r.get("boundMembers"), r.get("activeMembers"), r.get("lowCardLeads"),
                            r.get("windowDispatched"), r.get("activatedDispatchPct"), r.get("hoardingCount"),
                            r.get("memberPaidYuan"), r.get("efficiencyLabel"));
                }
            }
            case "replenishLeads" -> {
                if (opsMode) {
                    CsvExport.writeRow(out, "代理ID", "代理账号", "玩家UID", "昵称", "当前余卡", "好友桌场次",
                            "建房次数", "估算耗卡", "窗口获派(张)", "窗口自充(元)", "建议补卡", "紧迫级别", "最近登录");
                    for (var r : (List<Map<String, Object>>) data.getOrDefault("replenishLeads", List.of())) {
                        CsvExport.writeRow(out, r.get("agentId"), r.get("agentUsername"), r.get("uid"), r.get("nickName"),
                                r.get("cardBalance"), r.get("friendTables"), r.get("hostedRooms"), r.get("estCardBurn"),
                                r.get("dispatchedCards"), r.get("paidYuan"), r.get("suggestedCards"),
                                r.get("urgencyLabel"), r.get("lastLoginAt"));
                    }
                } else {
                    CsvExport.writeRow(out, "玩家UID", "昵称", "当前余卡", "好友桌场次", "建房次数",
                            "估算耗卡", "窗口获派(张)", "窗口自充(元)", "建议补卡", "紧迫级别", "最近登录");
                    for (var r : (List<Map<String, Object>>) data.getOrDefault("replenishLeads", List.of())) {
                        CsvExport.writeRow(out, r.get("uid"), r.get("nickName"), r.get("cardBalance"),
                                r.get("friendTables"), r.get("hostedRooms"), r.get("estCardBurn"),
                                r.get("dispatchedCards"), r.get("paidYuan"), r.get("suggestedCards"),
                                r.get("urgencyLabel"), r.get("lastLoginAt"));
                    }
                }
            }
            case "dispatchAudit" -> {
                if (opsMode) {
                    CsvExport.writeRow(out, "代理ID", "代理账号", "玩家UID", "昵称", "账号状态", "派卡次数",
                            "窗口获派(张)", "当前余卡", "窗口活跃局数", "建房次数", "窗口自充(元)", "动销诊断", "最近派卡时间");
                    for (var r : (List<Map<String, Object>>) data.getOrDefault("dispatchAudit", List.of())) {
                        CsvExport.writeRow(out, r.get("agentId"), r.get("agentUsername"), r.get("uid"), r.get("nickName"),
                                Boolean.TRUE.equals(r.get("banned")) ? "封禁" : "正常", r.get("dispatchCount"),
                                r.get("dispatchedCards"), r.get("cardBalance"), r.get("activityCount"),
                                r.get("hostedRooms"), r.get("paidYuan"), r.get("statusLabel"), r.get("lastDispatchAt"));
                    }
                } else {
                    CsvExport.writeRow(out, "玩家UID", "昵称", "账号状态", "派卡次数", "窗口获派(张)",
                            "当前余卡", "窗口活跃局数", "建房次数", "窗口自充(元)", "动销诊断", "最近派卡时间");
                    for (var r : (List<Map<String, Object>>) data.getOrDefault("dispatchAudit", List.of())) {
                        CsvExport.writeRow(out, r.get("uid"), r.get("nickName"),
                                Boolean.TRUE.equals(r.get("banned")) ? "封禁" : "正常", r.get("dispatchCount"),
                                r.get("dispatchedCards"), r.get("cardBalance"), r.get("activityCount"),
                                r.get("hostedRooms"), r.get("paidYuan"), r.get("statusLabel"), r.get("lastDispatchAt"));
                    }
                }
            }
            default -> {
                if (opsMode) {
                    CsvExport.writeRow(out, "代理ID", "代理账号", "玩家UID", "昵称", "好友桌参玩", "好友桌建房",
                            "斗牛302建房", "总建房", "估算耗卡", "当前余卡", "窗口获派(张)", "自充单数", "自充金额(元)", "最近登录");
                    for (var r : (List<Map<String, Object>>) data.getOrDefault("heavyBurners", List.of())) {
                        CsvExport.writeRow(out, r.get("agentId"), r.get("agentUsername"), r.get("uid"), r.get("nickName"),
                                r.get("friendTables"), r.get("friendHosted"), r.get("douniuHosted"),
                                r.get("hostedRooms"), r.get("estCardBurn"), r.get("cardBalance"),
                                r.get("dispatchedCards"), r.get("paidOrders"), r.get("paidYuan"), r.get("lastLoginAt"));
                    }
                } else {
                    CsvExport.writeRow(out, "玩家UID", "昵称", "好友桌参玩", "好友桌建房", "斗牛302建房",
                            "总建房", "估算耗卡", "当前余卡", "窗口获派(张)", "自充单数", "自充金额(元)", "最近登录");
                    for (var r : (List<Map<String, Object>>) data.getOrDefault("heavyBurners", List.of())) {
                        CsvExport.writeRow(out, r.get("uid"), r.get("nickName"), r.get("friendTables"),
                                r.get("friendHosted"), r.get("douniuHosted"), r.get("hostedRooms"),
                                r.get("estCardBurn"), r.get("cardBalance"), r.get("dispatchedCards"),
                                r.get("paidOrders"), r.get("paidYuan"), r.get("lastLoginAt"));
                    }
                }
            }
        }
    }

    private static String yuan(BigDecimal v) {
        return (v == null ? BigDecimal.ZERO : v).setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private static double pct(long num, long denom) {
        if (denom <= 0L || num <= 0L) return 0.0;
        return BigDecimal.valueOf(num * 100.0 / denom).setScale(1, RoundingMode.HALF_UP).doubleValue();
    }

    private static String formatEpoch(long sec) {
        if (sec <= 0L) return "";
        return TS_FMT.format(LocalDateTime.ofInstant(Instant.ofEpochSecond(sec), BUSINESS_ZONE));
    }

    private static LocalDateTime toLocalDateTime(Object v) {
        if (v == null) return null;
        if (v instanceof LocalDateTime ldt) return ldt;
        if (v instanceof Timestamp ts) return ts.toLocalDateTime();
        if (v instanceof Instant ins) return LocalDateTime.ofInstant(ins, BUSINESS_ZONE);
        return null;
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
