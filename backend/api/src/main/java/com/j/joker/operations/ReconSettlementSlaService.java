package com.j.joker.operations;

import com.j.joker.mapper.ReconSettlementSlaMapper;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Duration;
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
 * 渠道对账覆盖率、差异核查 SLA、代理分佣结算积压与房卡库存周转监控服务（零新表、严格仅限 ledger 权限）。
 */
@Service
public class ReconSettlementSlaService {
    private static final ZoneId BUSINESS_ZONE = AgentDailyReports.BUSINESS_ZONE;
    private static final DateTimeFormatter TS_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final Set<Integer> ALLOWED_DAYS = Set.of(7, 14, 30);
    private static final Set<String> ALLOWED_SECTIONS = Set.of("coverage", "discrepancies", "settlements", "stockRunway");
    private static final int OPEN_DIFF_LIMIT = 200;
    private static final int PENDING_SETTLE_LIMIT = 200;
    private static final int ACTIVE_AGENT_LIMIT = 500;
    private static final long CACHE_TTL_MS = 60_000L;

    private final ReconSettlementSlaMapper mapper;
    private final ConcurrentHashMap<String, CacheEntry> cache = new ConcurrentHashMap<>();

    private record CacheEntry(long expiresAtMs, Map<String, Object> data) {}

    public ReconSettlementSlaService(ReconSettlementSlaMapper mapper) {
        this.mapper = mapper;
    }

    public static void validateCsvSection(String section) {
        if (section == null || !ALLOWED_SECTIONS.contains(section.strip())) {
            throw new ResponseStatusException(BAD_REQUEST, "导出维度仅支持 coverage、discrepancies、settlements 或 stockRunway");
        }
    }

    public Map<String, Object> analyze(int days, String channel, boolean refresh) {
        if (!ALLOWED_DAYS.contains(days)) {
            throw new ResponseStatusException(BAD_REQUEST, "统计窗口仅支持 7、14 或 30 天");
        }
        String normChannel = channel == null ? "" : channel.strip();
        if (!normChannel.isEmpty()
                && !"unassigned".equals(normChannel)
                && !com.j.joker.service.charge.PaymentChannels.supports(normChannel)) {
            throw new ResponseStatusException(BAD_REQUEST, "渠道参数无效");
        }
        String cacheKey = days + ":" + normChannel;
        long nowMs = System.currentTimeMillis();
        if (!refresh) {
            CacheEntry hit = cache.get(cacheKey);
            if (hit != null && hit.expiresAtMs() > nowMs) return hit.data();
        }

        LocalDate today = LocalDate.now(BUSINESS_ZONE);
        // 对账覆盖针对已结束营业日（T-days ~ T-1），同时纳入当日待审结算与库存周转
        LocalDate fromDay = today.minusDays(days);
        LocalDate untilDay = today; // exclusive for completed days
        long fromSec = AgentDailyReports.start(fromDay);
        long untilSec = AgentDailyReports.start(untilDay);
        LocalDateTime nowBj = LocalDateTime.now(BUSINESS_ZONE);
        LocalDateTime cutoff24h = nowBj.minusHours(24);
        LocalDateTime cutoff72h = nowBj.minusHours(72);
        long cutoff24hSec = cutoff24h.atZone(BUSINESS_ZONE).toEpochSecond();
        long cutoff72hSec = cutoff72h.atZone(BUSINESS_ZONE).toEpochSecond();
        LocalDateTime windowSince = today.minusDays(days - 1L).atStartOfDay();
        LocalDateTime windowUntil = today.plusDays(1L).atStartOfDay();
        long burnFromSec = AgentDailyReports.start(today.minusDays(days - 1L));
        long burnUntilSec = AgentDailyReports.start(today.plusDays(1L));

        // 1. 已结束营业日渠道收款 vs 对账批次覆盖率
        List<Map<String, Object>> orderGroups = safeList(mapper.listDailyChannelOrders(fromSec, untilSec, normChannel));
        List<Map<String, Object>> batches = safeList(mapper.listReconBatches(fromDay, untilDay, normChannel));

        Map<String, Map<String, Object>> batchByKey = new LinkedHashMap<>();
        for (var b : batches) {
            String bid = Objects.toString(b.get("id"), "").strip();
            LocalDate bd = toLocalDate(b.get("business_day"));
            String ch = Objects.toString(b.get("channel"), "").strip();
            if (bid.isEmpty() || bd == null) continue;
            // SQL 已按 business_day DESC, channel ASC, created_at DESC, id DESC 排序，putIfAbsent 锁定最新生效批次
            batchByKey.putIfAbsent(bd + "|" + ch, b);
        }
        List<String> winningBatchIds = new ArrayList<>(batchByKey.size());
        for (var b : batchByKey.values()) {
            String bid = Objects.toString(b.get("id"), "").strip();
            if (!bid.isEmpty()) winningBatchIds.add(bid);
        }

        Map<String, Map<String, Object>> itemStatsByBatch = new HashMap<>();
        if (!winningBatchIds.isEmpty()) {
            for (var st : safeList(mapper.summarizeReconItemsByBatches(winningBatchIds, cutoff24hSec, cutoff72hSec))) {
                String bid = Objects.toString(st.get("batch_id"), "").strip();
                if (!bid.isEmpty()) itemStatsByBatch.put(bid, st);
            }
        }

        Set<String> seenDayChannels = new LinkedHashSet<>();
        List<Map<String, Object>> coverageRows = new ArrayList<>();
        int expectedPairs = 0;
        int reconciledPairs = 0;
        int missingBatchPairs = 0;
        int unattributedPairs = 0;
        long totalPaidOrders = 0L;
        BigDecimal totalPaidYuan = BigDecimal.ZERO;
        BigDecimal reconciledPaidYuan = BigDecimal.ZERO;
        long totalOpenIssues = 0L;
        long totalResolvedIssues = 0L;
        long totalOpenOver24h = 0L;
        long totalOpenOver72h = 0L;
        boolean hasExactOpenSla = false;
        double resolveHoursSum = 0.0;
        long resolveWeightedCnt = 0L;

        for (var og : orderGroups) {
            int dayIdx = (int) asLong(og.get("day_idx"));
            if (dayIdx < 0 || dayIdx >= days) continue;
            LocalDate day = fromDay.plusDays(dayIdx);
            String ch = Objects.toString(og.get("channel"), "unassigned").strip();
            long paidOrders = asLong(og.get("paid_orders"));
            BigDecimal paidAmount = asDecimal(og.get("paid_amount"));
            String key = day + "|" + ch;
            seenDayChannels.add(key);

            totalPaidOrders += paidOrders;
            totalPaidYuan = totalPaidYuan.add(paidAmount);

            boolean unassigned = "unassigned".equals(ch);
            Map<String, Object> batch = unassigned ? null : batchByKey.get(key);
            boolean imported = batch != null && asBool(batch.get("imported"));
            if (unassigned) {
                unattributedPairs++;
            } else {
                expectedPairs++;
                if (imported) {
                    reconciledPairs++;
                    reconciledPaidYuan = reconciledPaidYuan.add(paidAmount);
                } else {
                    missingBatchPairs++;
                }
            }

            String bid = batch == null ? "" : Objects.toString(batch.get("id"), "");
            Map<String, Object> st = bid.isEmpty() ? null : itemStatsByBatch.get(bid);
            long openIssues = st == null ? 0L : asLong(st.get("open_issues"));
            long resolvedIssues = st == null ? 0L : asLong(st.get("resolved_issues"));
            if (st != null && (st.containsKey("open_over_24h") || st.containsKey("open_over_72h"))) {
                hasExactOpenSla = true;
                totalOpenOver24h += asLong(st.get("open_over_24h"));
                totalOpenOver72h += asLong(st.get("open_over_72h"));
            }
            Double avgResolveH = st == null ? null : toRoundedDouble(st.get("avg_resolve_hours"));
            totalOpenIssues += openIssues;
            totalResolvedIssues += resolvedIssues;
            if (avgResolveH != null && resolvedIssues > 0L) {
                resolveHoursSum += avgResolveH * resolvedIssues;
                resolveWeightedCnt += resolvedIssues;
            }

            String status;
            if (unassigned) {
                status = "unassigned";
            } else if (!imported) {
                status = "missing_batch";
            } else if (openIssues > 0L) {
                status = "open_issues";
            } else {
                status = "clean";
            }

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("businessDay", day.toString());
            row.put("channel", ch);
            row.put("paidOrders", paidOrders);
            row.put("paidAmount", paidAmount.setScale(2, RoundingMode.HALF_UP).toPlainString());
            row.put("batchId", bid);
            row.put("imported", imported);
            row.put("billCount", batch == null ? 0L : asLong(batch.get("bill_count")));
            row.put("openIssues", openIssues);
            row.put("resolvedIssues", resolvedIssues);
            row.put("avgResolveHours", avgResolveH);
            row.put("status", status);
            row.put("statusLabel", coverageStatusLabel(status));
            row.put("createdBy", batch == null ? "" : Objects.toString(batch.get("created_by"), ""));
            coverageRows.add(row);
        }

        // 补充：已导入批次但当日无系统已付单的孤立账单批次（例如全漏单场景）
        for (var entry : batchByKey.entrySet()) {
            if (seenDayChannels.contains(entry.getKey())) continue;
            var batch = entry.getValue();
            LocalDate day = toLocalDate(batch.get("business_day"));
            String ch = Objects.toString(batch.get("channel"), "").strip();
            String bid = Objects.toString(batch.get("id"), "");
            boolean imported = asBool(batch.get("imported"));
            Map<String, Object> st = itemStatsByBatch.get(bid);
            long openIssues = st == null ? 0L : asLong(st.get("open_issues"));
            long resolvedIssues = st == null ? 0L : asLong(st.get("resolved_issues"));
            if (st != null && (st.containsKey("open_over_24h") || st.containsKey("open_over_72h"))) {
                hasExactOpenSla = true;
                totalOpenOver24h += asLong(st.get("open_over_24h"));
                totalOpenOver72h += asLong(st.get("open_over_72h"));
            }
            Double avgResolveH = st == null ? null : toRoundedDouble(st.get("avg_resolve_hours"));
            totalOpenIssues += openIssues;
            totalResolvedIssues += resolvedIssues;
            if (avgResolveH != null && resolvedIssues > 0L) {
                resolveHoursSum += avgResolveH * resolvedIssues;
                resolveWeightedCnt += resolvedIssues;
            }
            String status = openIssues > 0L ? "open_issues" : (imported ? "clean" : "missing_batch");
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("businessDay", day == null ? "" : day.toString());
            row.put("channel", ch);
            row.put("paidOrders", 0L);
            row.put("paidAmount", "0.00");
            row.put("batchId", bid);
            row.put("imported", imported);
            row.put("billCount", asLong(batch.get("bill_count")));
            row.put("openIssues", openIssues);
            row.put("resolvedIssues", resolvedIssues);
            row.put("avgResolveHours", avgResolveH);
            row.put("status", status);
            row.put("statusLabel", coverageStatusLabel(status));
            row.put("createdBy", Objects.toString(batch.get("created_by"), ""));
            coverageRows.add(row);
        }
        coverageRows.sort(Comparator.comparing((Map<String, Object> r) -> Objects.toString(r.get("businessDay"), "")).reversed()
                .thenComparing(r -> Objects.toString(r.get("channel"), "")));

        // 2. 未闭环对账差异队列（仅限最新生效批次 winningBatchIds，排除历史复核已淘汰批次）
        List<Map<String, Object>> rawDiffs = winningBatchIds.isEmpty()
                ? List.of()
                : safeList(mapper.listOpenReconDiscrepancies(winningBatchIds, OPEN_DIFF_LIMIT));
        List<Map<String, Object>> openDiscrepancies = new ArrayList<>(rawDiffs.size());
        long sampledOver24h = 0L;
        long sampledOver72h = 0L;
        long nowSec = nowMs / 1000L;
        for (var d : rawDiffs) {
            long createdSec = asLong(d.get("batch_created_sec"));
            long ageHours = createdSec > 0L ? Math.max(0L, (nowSec - createdSec) / 3600L) : 0L;
            if (ageHours >= 24L) sampledOver24h++;
            if (ageHours >= 72L) sampledOver72h++;
            String res = Objects.toString(d.get("result"), "");
            BigDecimal billAmt = d.get("bill_amount") == null ? null : asDecimal(d.get("bill_amount"));
            BigDecimal localAmt = d.get("local_amount") == null ? null : asDecimal(d.get("local_amount"));
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("itemId", asLong(d.get("id")));
            row.put("batchId", Objects.toString(d.get("batch_id"), ""));
            row.put("businessDay", Objects.toString(toLocalDate(d.get("business_day")), ""));
            row.put("channel", Objects.toString(d.get("channel"), ""));
            row.put("orderNo", Objects.toString(d.get("order_no"), ""));
            row.put("result", res);
            row.put("resultLabel", reconResultLabel(res));
            row.put("billAmount", billAmt == null ? "" : billAmt.setScale(2, RoundingMode.HALF_UP).toPlainString());
            row.put("localAmount", localAmt == null ? "" : localAmt.setScale(2, RoundingMode.HALF_UP).toPlainString());
            row.put("localOrderId", d.get("local_id"));
            row.put("ageHours", ageHours);
            row.put("slaBreached", ageHours >= 24L);
            openDiscrepancies.add(row);
        }

        // 3. 代理结算待审 SLA 与大额派卡复核队列
        Map<String, Object> settlePend = safeMap(mapper.summarizeSettlementPending(cutoff24h, cutoff72h));
        long pendingSettleCnt = asLong(settlePend.get("pending_count"));
        long pendingSettleCents = asLong(settlePend.get("pending_cents"));
        long settleOver24h = asLong(settlePend.get("over_24h_count"));
        long settleOver72h = asLong(settlePend.get("over_72h_count"));
        LocalDateTime oldestSettle = toLocalDateTime(settlePend.get("oldest_created_at"));
        Long oldestSettleHours = oldestSettle == null ? null : Math.max(0L, Duration.between(oldestSettle, nowBj).toHours());

        long approvedSettleCnt = 0L;
        long rejectedSettleCnt = 0L;
        long approvedSettleCents = 0L;
        long within24hSettle = 0L;
        long reviewedWithTime = 0L;
        double reviewHoursWeighted = 0.0;
        for (var sw : safeList(mapper.summarizeSettlementWindow(windowSince, windowUntil))) {
            String st = Objects.toString(sw.get("state"), "");
            long cnt = asLong(sw.get("cnt"));
            long cents = asLong(sw.get("total_cents"));
            long w24 = asLong(sw.get("within_24h_cnt"));
            long rwt = asLong(sw.get("reviewed_with_time"));
            Double avgH = toRoundedDouble(sw.get("avg_review_hours"));
            if ("approved".equals(st)) {
                approvedSettleCnt += cnt;
                approvedSettleCents += cents;
            } else if ("rejected".equals(st)) {
                rejectedSettleCnt += cnt;
            }
            within24hSettle += w24;
            reviewedWithTime += rwt;
            if (avgH != null && rwt > 0L) reviewHoursWeighted += avgH * rwt;
        }
        Double avgSettleReviewHours = reviewedWithTime > 0L
                ? BigDecimal.valueOf(reviewHoursWeighted / reviewedWithTime).setScale(1, RoundingMode.HALF_UP).doubleValue()
                : null;
        Double settleWithin24hRate = reviewedWithTime > 0L ? pct(within24hSettle, reviewedWithTime) : null;

        List<Map<String, Object>> pendingSettlements = new ArrayList<>();
        for (var s : safeList(mapper.listPendingSettlements(PENDING_SETTLE_LIMIT))) {
            LocalDateTime ct = toLocalDateTime(s.get("created_at"));
            long waitH = ct == null ? 0L : Math.max(0L, Duration.between(ct, nowBj).toHours());
            String kind = Objects.toString(s.get("settle_kind"), "withdraw");
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", asLong(s.get("id")));
            row.put("agentId", asLong(s.get("agent_id")));
            row.put("agentUsername", Objects.toString(s.get("agent_username"), ""));
            row.put("agentUid", asLong(s.get("agent_uid")));
            row.put("requestId", Objects.toString(s.get("request_id"), ""));
            row.put("settleKind", kind);
            row.put("settleKindLabel", "stock_exchange".equals(kind) ? "分佣兑卡" : "现金提现");
            row.put("amountYuan", centsToYuan(asLong(s.get("amount_cents"))));
            row.put("cardsGranted", asLong(s.get("cards_granted")));
            row.put("payeeInfo", Objects.toString(s.get("payee_info"), ""));
            row.put("createdAt", ct == null ? "" : TS_FMT.format(ct));
            row.put("waitHours", waitH);
            row.put("slaBreached", waitH >= 24L);
            pendingSettlements.add(row);
        }

        Map<String, Object> cardReviewPend = safeMap(mapper.summarizePendingCardReviews(cutoff24hSec));

        // 4. 在业代理房卡库存周转天（Runway）预警
        List<Map<String, Object>> agents = safeList(mapper.listActiveAgents(ACTIVE_AGENT_LIMIT));
        List<Long> agentIds = new ArrayList<>(agents.size());
        for (var a : agents) {
            long aid = asLong(a.get("id"));
            if (aid > 0L) agentIds.add(aid);
        }
        Map<Long, Map<String, Object>> burnByAgent = new HashMap<>();
        Map<Long, Map<String, Object>> reportByAgent = new HashMap<>();
        if (!agentIds.isEmpty()) {
            for (var b : safeList(mapper.aggregateAgentCardBurns(agentIds, burnFromSec, burnUntilSec))) {
                burnByAgent.put(asLong(b.get("agent_id")), b);
            }
            for (var r : safeList(mapper.aggregateAgentReportTotals(agentIds, today.minusDays(days - 1L), today.plusDays(1L)))) {
                reportByAgent.put(asLong(r.get("agent_id")), r);
            }
        }

        List<Map<String, Object>> stockRunway = new ArrayList<>();
        int criticalStockAgents = 0;
        int lowStockAgents = 0;
        int dormantStockAgents = 0;
        long totalActiveStockCards = 0L;
        for (var a : agents) {
            long aid = asLong(a.get("id"));
            long stockCards = Math.max(0L, asLong(a.get("cardcount")));
            totalActiveStockCards += stockCards;
            var burn = burnByAgent.get(aid);
            var rep = reportByAgent.get(aid);
            long issuedFromStock = burn == null ? 0L : asLong(burn.get("issued_from_stock"));
            long restockedCards = burn == null ? 0L : asLong(burn.get("restocked_cards"));
            long windowOrders = rep == null ? 0L : asLong(rep.get("order_count"));
            BigDecimal windowPaid = rep == null ? BigDecimal.ZERO : asDecimal(rep.get("paid_amount"));
            long windowCommCents = rep == null ? 0L : asLong(rep.get("commission_cents"));

            double rawDailyBurn = issuedFromStock > 0L ? ((double) issuedFromStock / days) : 0.0;
            double dailyBurn = issuedFromStock > 0L
                    ? BigDecimal.valueOf(rawDailyBurn).setScale(1, RoundingMode.HALF_UP).doubleValue()
                    : 0.0;
            Double runwayDays = issuedFromStock > 0L
                    ? BigDecimal.valueOf(stockCards / rawDailyBurn).setScale(1, RoundingMode.HALF_UP).doubleValue()
                    : null;

            String risk;
            if (issuedFromStock > 0L && (stockCards == 0L || (runwayDays != null && runwayDays < 3.0))) {
                risk = "critical";
                criticalStockAgents++;
            } else if (issuedFromStock > 0L && runwayDays != null && runwayDays < 7.0) {
                risk = "low";
                lowStockAgents++;
            } else if (issuedFromStock == 0L && stockCards >= 500L) {
                risk = "dormant_heavy";
                dormantStockAgents++;
            } else {
                risk = "healthy";
            }

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("agentId", aid);
            row.put("username", Objects.toString(a.get("username"), ""));
            row.put("uid", asLong(a.get("userid")));
            row.put("cardStock", stockCards);
            row.put("windowIssuedFromStock", issuedFromStock);
            row.put("windowRestocked", restockedCards);
            row.put("dailyBurnCards", dailyBurn);
            row.put("runwayDays", runwayDays);
            row.put("windowOrders", windowOrders);
            row.put("windowPaidYuan", windowPaid.setScale(2, RoundingMode.HALF_UP).toPlainString());
            row.put("windowCommissionYuan", centsToYuan(windowCommCents));
            row.put("risk", risk);
            row.put("riskLabel", runwayRiskLabel(risk));
            row.put("_sortRank", switch (risk) {
                case "critical" -> 0;
                case "low" -> 1;
                case "dormant_heavy" -> 2;
                default -> 3;
            });
            stockRunway.add(row);
        }
        stockRunway.sort(Comparator.comparingInt((Map<String, Object> r) -> (Integer) r.get("_sortRank"))
                .thenComparing(r -> r.get("runwayDays") == null ? Double.MAX_VALUE : ((Number) r.get("runwayDays")).doubleValue())
                .thenComparing(Comparator.comparingLong((Map<String, Object> r) -> asLong(r.get("windowIssuedFromStock"))).reversed()));
        for (var r : stockRunway) r.remove("_sortRank");

        Double reconCoveragePct = expectedPairs > 0 ? pct(reconciledPairs, expectedPairs) : 100.0;
        Double amountCoveragePct = totalPaidYuan.signum() > 0
                ? reconciledPaidYuan.multiply(BigDecimal.valueOf(100)).divide(totalPaidYuan, 1, RoundingMode.HALF_UP).doubleValue()
                : 100.0;
        Double avgReconResolveHours = resolveWeightedCnt > 0L
                ? BigDecimal.valueOf(resolveHoursSum / resolveWeightedCnt).setScale(1, RoundingMode.HALF_UP).doubleValue()
                : null;

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("days", days);
        summary.put("fromDay", fromDay.toString());
        summary.put("untilDay", untilDay.minusDays(1).toString());
        summary.put("channel", normChannel);
        summary.put("expectedDayChannels", expectedPairs);
        summary.put("reconciledDayChannels", reconciledPairs);
        summary.put("missingBatchCount", missingBatchPairs);
        summary.put("unattributedDayChannels", unattributedPairs);
        summary.put("reconCoveragePct", reconCoveragePct);
        summary.put("amountCoveragePct", amountCoveragePct);
        summary.put("totalPaidOrders", totalPaidOrders);
        summary.put("totalPaidYuan", totalPaidYuan.setScale(2, RoundingMode.HALF_UP).toPlainString());
        long openOver24h = hasExactOpenSla ? totalOpenOver24h : sampledOver24h;
        long openOver72h = hasExactOpenSla ? totalOpenOver72h : sampledOver72h;
        summary.put("openReconIssues", totalOpenIssues);
        summary.put("resolvedReconIssues", totalResolvedIssues);
        summary.put("openDiscrepanciesOver24h", openOver24h);
        summary.put("openDiscrepanciesOver72h", openOver72h);
        summary.put("avgReconResolveHours", avgReconResolveHours);
        summary.put("pendingSettlementCount", pendingSettleCnt);
        summary.put("pendingSettlementYuan", centsToYuan(pendingSettleCents));
        summary.put("pendingSettlementOver24h", settleOver24h);
        summary.put("pendingSettlementOver72h", settleOver72h);
        summary.put("oldestPendingSettlementHours", oldestSettleHours);
        summary.put("windowApprovedSettlements", approvedSettleCnt);
        summary.put("windowApprovedYuan", centsToYuan(approvedSettleCents));
        summary.put("windowRejectedSettlements", rejectedSettleCnt);
        summary.put("avgSettlementReviewHours", avgSettleReviewHours);
        summary.put("settlementWithin24hPct", settleWithin24hRate);
        summary.put("pendingCardReviewCount", asLong(cardReviewPend.get("pending_count")));
        summary.put("pendingCardReviewCards", asLong(cardReviewPend.get("pending_cards")));
        summary.put("pendingCardReviewOver24h", asLong(cardReviewPend.get("over_24h_count")));
        summary.put("activeAgentCount", agents.size());
        summary.put("totalActiveStockCards", totalActiveStockCards);
        summary.put("criticalStockAgents", criticalStockAgents);
        summary.put("lowStockAgents", lowStockAgents);
        summary.put("dormantStockAgents", dormantStockAgents);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("generatedAt", TS_FMT.format(nowBj));
        result.put("summary", summary);
        result.put("coverage", coverageRows);
        result.put("openDiscrepancies", openDiscrepancies);
        result.put("pendingSettlements", pendingSettlements);
        result.put("stockRunway", stockRunway);

        if (cache.size() >= 64) cache.clear();
        cache.put(cacheKey, new CacheEntry(nowMs + CACHE_TTL_MS, result));
        return result;
    }

    @SuppressWarnings("unchecked")
    public void writeCsv(OutputStream out, String section, Map<String, Object> data) throws IOException {
        validateCsvSection(section);
        switch (section.strip()) {
            case "coverage" -> {
                CsvExport.writeRow(out, "营业日", "渠道", "系统已付订单", "系统已付金额(元)", "已导入账单",
                        "账单笔数", "未闭环差异", "已核查差异", "平均核查耗时(小时)", "覆盖状态", "导入经办人");
                for (var r : (List<Map<String, Object>>) data.getOrDefault("coverage", List.of())) {
                    CsvExport.writeRow(out, r.get("businessDay"), r.get("channel"), r.get("paidOrders"),
                            r.get("paidAmount"), Boolean.TRUE.equals(r.get("imported")) ? "是" : "否",
                            r.get("billCount"), r.get("openIssues"), r.get("resolvedIssues"),
                            r.get("avgResolveHours") == null ? "" : r.get("avgResolveHours"),
                            r.get("statusLabel"), r.get("createdBy"));
                }
            }
            case "discrepancies" -> {
                CsvExport.writeRow(out, "明细ID", "营业日", "渠道", "商户单号", "差异类型",
                        "账单金额(元)", "系统订单号", "系统金额(元)", "滞留时长(小时)", "超24h SLA");
                for (var r : (List<Map<String, Object>>) data.getOrDefault("openDiscrepancies", List.of())) {
                    CsvExport.writeRow(out, r.get("itemId"), r.get("businessDay"), r.get("channel"),
                            r.get("orderNo"), r.get("resultLabel"), r.get("billAmount"),
                            r.get("localOrderId") == null ? "" : r.get("localOrderId"),
                            r.get("localAmount"), r.get("ageHours"),
                            Boolean.TRUE.equals(r.get("slaBreached")) ? "是" : "否");
                }
            }
            case "settlements" -> {
                CsvExport.writeRow(out, "结算ID", "代理ID", "代理账号", "代理UID", "申请单号",
                        "结算方式", "金额(元)", "兑卡张数", "收款信息", "提交时间", "等待时长(小时)", "超24h SLA");
                for (var r : (List<Map<String, Object>>) data.getOrDefault("pendingSettlements", List.of())) {
                    CsvExport.writeRow(out, r.get("id"), r.get("agentId"), r.get("agentUsername"),
                            r.get("agentUid"), r.get("requestId"), r.get("settleKindLabel"),
                            r.get("amountYuan"), r.get("cardsGranted"), r.get("payeeInfo"),
                            r.get("createdAt"), r.get("waitHours"),
                            Boolean.TRUE.equals(r.get("slaBreached")) ? "是" : "否");
                }
            }
            default -> {
                CsvExport.writeRow(out, "代理ID", "代理账号", "关联UID", "当前房卡库存", "窗口出库(张)",
                        "窗口补库(张)", "日均消耗(张)", "预计可支撑天数", "窗口直属单数", "窗口直属流水(元)",
                        "窗口分佣(元)", "库存状态");
                for (var r : (List<Map<String, Object>>) data.getOrDefault("stockRunway", List.of())) {
                    CsvExport.writeRow(out, r.get("agentId"), r.get("username"), r.get("uid"),
                            r.get("cardStock"), r.get("windowIssuedFromStock"), r.get("windowRestocked"),
                            r.get("dailyBurnCards"), r.get("runwayDays") == null ? "无消耗" : r.get("runwayDays"),
                            r.get("windowOrders"), r.get("windowPaidYuan"), r.get("windowCommissionYuan"),
                            r.get("riskLabel"));
                }
            }
        }
    }

    private static String coverageStatusLabel(String status) {
        return switch (status) {
            case "clean" -> "已对清";
            case "open_issues" -> "存在未处理差异";
            case "missing_batch" -> "漏导渠道账单";
            case "unassigned" -> "订单未归属渠道";
            default -> status;
        };
    }

    private static String reconResultLabel(String res) {
        return switch (res) {
            case "missing_order" -> "渠道有单/本地缺失";
            case "missing_receipt" -> "本地有单/渠道缺失";
            case "amount" -> "金额不一致";
            case "channel" -> "渠道不一致";
            case "ambiguous" -> "同号多单冲突";
            case "unpaid" -> "本地未付/渠道已收";
            case "date" -> "跨营业日偏差";
            default -> res;
        };
    }

    private static String runwayRiskLabel(String risk) {
        return switch (risk) {
            case "critical" -> "断货告警(<3天)";
            case "low" -> "低库存预警(<7天)";
            case "dormant_heavy" -> "高库存沉睡";
            default -> "周转健康";
        };
    }

    private static String centsToYuan(long cents) {
        return BigDecimal.valueOf(cents, 2).toPlainString();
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

    private static boolean asBool(Object v) {
        if (v instanceof Boolean b) return b;
        if (v instanceof Number n) return n.intValue() != 0;
        String s = Objects.toString(v, "").strip().toLowerCase(Locale.ROOT);
        return "1".equals(s) || "true".equals(s);
    }

    private static BigDecimal asDecimal(Object v) {
        if (v instanceof BigDecimal bd) return bd;
        if (v instanceof Number n) return BigDecimal.valueOf(n.doubleValue());
        if (v == null) return BigDecimal.ZERO;
        try { return new BigDecimal(v.toString().strip()); } catch (NumberFormatException e) { return BigDecimal.ZERO; }
    }

    private static Double toRoundedDouble(Object v) {
        if (v == null) return null;
        try {
            double d = v instanceof Number n ? n.doubleValue() : Double.parseDouble(v.toString().strip());
            if (!Double.isFinite(d)) return null;
            return BigDecimal.valueOf(d).setScale(1, RoundingMode.HALF_UP).doubleValue();
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static LocalDate toLocalDate(Object v) {
        if (v == null) return null;
        if (v instanceof LocalDate ld) return ld;
        if (v instanceof Date d) return d.toLocalDate();
        if (v instanceof LocalDateTime ldt) return ldt.toLocalDate();
        if (v instanceof Timestamp ts) return ts.toLocalDateTime().toLocalDate();
        String s = v.toString().strip();
        if (s.length() >= 10) {
            try { return LocalDate.parse(s.substring(0, 10)); } catch (Exception ignored) { }
        }
        return null;
    }

    private static LocalDateTime toLocalDateTime(Object v) {
        if (v == null) return null;
        if (v instanceof LocalDateTime ldt) return ldt;
        if (v instanceof Timestamp ts) return ts.toLocalDateTime();
        if (v instanceof Instant ins) return LocalDateTime.ofInstant(ins, BUSINESS_ZONE);
        return null;
    }

    private static List<Map<String, Object>> safeList(List<Map<String, Object>> list) {
        return list == null ? List.of() : list;
    }

    private static Map<String, Object> safeMap(Map<String, Object> map) {
        return map == null ? Map.of() : map;
    }
}
