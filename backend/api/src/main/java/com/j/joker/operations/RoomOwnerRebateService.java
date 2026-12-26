package com.j.joker.operations;

import com.j.joker.mapper.RoomOwnerRebateMapper;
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
 * 房主返利 ROI、筹码买入兑回留存与未领收益负债中心服务（零新表、严格仅限 ledger 权限）。
 */
@Service
public class RoomOwnerRebateService {
    private static final ZoneId BUSINESS_ZONE = AgentDailyReports.BUSINESS_ZONE;
    private static final DateTimeFormatter TS_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final Set<Integer> ALLOWED_DAYS = Set.of(7, 14, 30, 90);
    private static final Set<String> ALLOWED_SECTIONS = Set.of("daily", "owners", "unclaimed");
    private static final int CLAIM_SCAN_LIMIT = 20_000;
    private static final int TOP_OWNER_LIMIT = 100;
    private static final long CACHE_TTL_MS = 60_000L;

    private final RoomOwnerRebateMapper mapper;
    private final ConcurrentHashMap<String, CacheEntry> cache = new ConcurrentHashMap<>();

    private record CacheEntry(long expiresAtMs, Map<String, Object> data) {}

    public RoomOwnerRebateService(RoomOwnerRebateMapper mapper) {
        this.mapper = mapper;
    }

    public static void validateCsvSection(String section) {
        if (section == null || !ALLOWED_SECTIONS.contains(section.strip())) {
            throw new ResponseStatusException(BAD_REQUEST, "导出维度仅支持 daily、owners 或 unclaimed");
        }
    }

    public Map<String, Object> analyze(int days, boolean refresh) {
        if (!ALLOWED_DAYS.contains(days)) {
            throw new ResponseStatusException(BAD_REQUEST, "统计窗口仅支持 7、14、30 或 90 天");
        }
        String cacheKey = String.valueOf(days);
        long nowMs = System.currentTimeMillis();
        if (!refresh) {
            CacheEntry hit = cache.get(cacheKey);
            if (hit != null && hit.expiresAtMs() > nowMs) return hit.data();
        }

        LocalDate today = LocalDate.now(BUSINESS_ZONE);
        LocalDate fromDay = today.minusDays(days - 1L);
        LocalDate untilDay = today.plusDays(1L);
        LocalDateTime sinceLocal = fromDay.atStartOfDay();
        LocalDateTime untilLocal = untilDay.atStartOfDay();
        LocalDateTime nowBj = LocalDateTime.now(BUSINESS_ZONE);

        Integer rawPolicy = mapper.findPolicyRate();
        int policyRatePercent = rawPolicy == null ? 0 : Math.max(0, rawPolicy);

        // 1. 按北京时间营业日聚合筹码买入、兑回与房主返利提取
        Map<Integer, Map<String, Object>> buyByDay = new HashMap<>();
        for (var r : safeList(mapper.aggregateDailyChipPurchases(fromDay, sinceLocal, untilLocal))) {
            buyByDay.put((int) asLong(r.get("day_idx")), r);
        }
        Map<Integer, Map<String, Object>> redeemByDay = new HashMap<>();
        for (var r : safeList(mapper.aggregateDailyChipRedemptions(fromDay, sinceLocal, untilLocal))) {
            redeemByDay.put((int) asLong(r.get("day_idx")), r);
        }
        Map<Integer, Map<String, Object>> claimByDay = new HashMap<>();
        for (var r : safeList(mapper.aggregateDailyRebateClaims(fromDay, sinceLocal, untilLocal, CLAIM_SCAN_LIMIT))) {
            claimByDay.put((int) asLong(r.get("day_idx")), r);
        }

        long totalPurchases = 0L;
        long totalRebateEligiblePurchases = 0L;
        long totalChipsBought = 0L;
        long totalFeeGold = 0L;
        long totalRebateGold = 0L;
        long totalExpectedRebateGold = 0L;
        long totalRedeemCount = 0L;
        long totalChipsRedeemed = 0L;
        long totalGoldCredited = 0L;
        long totalClaimCount = 0L;
        long totalClaimedGold = 0L;

        List<Map<String, Object>> dailySeries = new ArrayList<>(days);
        for (int i = 0; i < days; i++) {
            LocalDate day = fromDay.plusDays(i);
            var b = buyByDay.get(i);
            var rd = redeemByDay.get(i);
            var cl = claimByDay.get(i);

            long pCnt = b == null ? 0L : asLong(b.get("purchase_count"));
            long rElig = b == null ? 0L : asLong(b.get("rebate_eligible_count"));
            long chipsBought = b == null ? 0L : asLong(b.get("chips_bought"));
            long feeGold = b == null ? 0L : asLong(b.get("fee_gold"));
            long rebateGold = b == null ? 0L : asLong(b.get("rebate_gold"));
            long expectedRebate = b == null ? 0L : asLong(b.get("expected_rebate_gold"));
            long uniqueBuyers = b == null ? 0L : asLong(b.get("unique_buyers"));
            long uniqueOwners = b == null ? 0L : asLong(b.get("unique_owners"));

            long rdCnt = rd == null ? 0L : asLong(rd.get("redeem_count"));
            long chipsRedeemed = rd == null ? 0L : asLong(rd.get("chips_redeemed"));
            long goldCredited = rd == null ? 0L : asLong(rd.get("gold_credited"));

            long clCnt = cl == null ? 0L : asLong(cl.get("claim_count"));
            long claimedGold = cl == null ? 0L : asLong(cl.get("claimed_gold"));

            long netRetainedChips = chipsBought - chipsRedeemed;
            long platformNetFeeGold = feeGold - rebateGold;

            totalPurchases += pCnt;
            totalRebateEligiblePurchases += rElig;
            totalChipsBought += chipsBought;
            totalFeeGold += feeGold;
            totalRebateGold += rebateGold;
            totalExpectedRebateGold += expectedRebate;
            totalRedeemCount += rdCnt;
            totalChipsRedeemed += chipsRedeemed;
            totalGoldCredited += goldCredited;
            totalClaimCount += clCnt;
            totalClaimedGold += claimedGold;

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("day", day.toString());
            row.put("purchaseCount", pCnt);
            row.put("rebateEligibleCount", rElig);
            row.put("uniqueBuyers", uniqueBuyers);
            row.put("uniqueOwners", uniqueOwners);
            row.put("chipsBought", chipsBought);
            row.put("chipsRedeemed", chipsRedeemed);
            row.put("netRetainedChips", netRetainedChips);
            row.put("chipRetentionPct", retentionPct(chipsBought, chipsRedeemed));
            row.put("feeGold", feeGold);
            row.put("rebateGold", rebateGold);
            row.put("platformNetFeeGold", platformNetFeeGold);
            row.put("effectiveRebateRatePct", pct(rebateGold, feeGold));
            row.put("claimCount", clCnt);
            row.put("claimedGold", claimedGold);
            dailySeries.add(row);
        }

        // 2. 房主返利贡献 Top 榜 + 窗口提取率 + 账号资料
        List<Map<String, Object>> rawOwners = safeList(mapper.aggregateTopRebateOwners(sinceLocal, untilLocal, TOP_OWNER_LIMIT));
        List<Long> ownerUids = new ArrayList<>(rawOwners.size());
        for (var o : rawOwners) {
            long uid = asLong(o.get("owner_uid"));
            if (uid > 0L) ownerUids.add(uid);
        }
        Map<Long, Map<String, Object>> ownerProfiles = new HashMap<>();
        Map<Long, Map<String, Object>> ownerClaims = new HashMap<>();
        if (!ownerUids.isEmpty()) {
            for (var p : safeList(mapper.lookupOwnerProfiles(ownerUids))) {
                ownerProfiles.put(asLong(p.get("uid")), p);
            }
            for (var c : safeList(mapper.aggregateOwnerClaimsInWindow(ownerUids, sinceLocal, untilLocal, CLAIM_SCAN_LIMIT))) {
                ownerClaims.put(asLong(c.get("owner_uid")), c);
            }
        }

        List<Map<String, Object>> topOwners = new ArrayList<>(rawOwners.size());
        long rebateVarianceOwners = 0L;
        for (var o : rawOwners) {
            long uid = asLong(o.get("owner_uid"));
            var prof = ownerProfiles.get(uid);
            var claim = ownerClaims.get(uid);
            long feeGold = asLong(o.get("fee_gold"));
            long rebateGold = asLong(o.get("rebate_gold"));
            long expectedRebate = asLong(o.get("expected_rebate_gold"));
            long variance = rebateGold - expectedRebate;
            if (variance != 0L) rebateVarianceOwners++;
            long claimedInWindow = claim == null ? 0L : asLong(claim.get("claimed_gold"));
            long unclaimedNow = prof == null ? 0L : Math.max(0L, asLong(prof.get("gift_gold")));
            long lifetimeRebate = prof == null ? 0L : Math.max(0L, asLong(prof.get("gift_gold_count")));
            LocalDateTime lastRebateDt = toLocalDateTime(o.get("last_rebate_at"));
            String state = prof == null ? "1" : Objects.toString(prof.get("state"), "1");

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("ownerUid", uid);
            row.put("nickName", prof == null ? "" : Objects.toString(prof.get("nick_name"), ""));
            row.put("banned", !"1".equals(state));
            row.put("roomCount", asLong(o.get("room_count")));
            row.put("uniqueBuyers", asLong(o.get("unique_buyers")));
            row.put("purchaseCount", asLong(o.get("purchase_count")));
            row.put("chipsBought", asLong(o.get("chips_bought")));
            row.put("feeGold", feeGold);
            row.put("rebateGold", rebateGold);
            row.put("expectedRebateGold", expectedRebate);
            row.put("rebateVariance", variance);
            row.put("platformNetFeeGold", feeGold - rebateGold);
            row.put("effectiveRatePct", pct(rebateGold, feeGold));
            row.put("claimedInWindow", claimedInWindow);
            row.put("unclaimedBalance", unclaimedNow);
            row.put("lifetimeRebateGold", lifetimeRebate);
            row.put("lastRebateAt", lastRebateDt == null ? "" : TS_FMT.format(lastRebateDt));
            topOwners.add(row);
        }

        // 3. 全服未领取房主返利负债监控
        Map<String, Object> liabSum = safeMap(mapper.summarizeUnclaimedLiability());
        List<Map<String, Object>> unclaimedRows = new ArrayList<>();
        long dormantLiabilityOwners = 0L;
        for (var u : safeList(mapper.listTopUnclaimedOwners(TOP_OWNER_LIMIT))) {
            long uid = asLong(u.get("uid"));
            long giftGold = Math.max(0L, asLong(u.get("gift_gold")));
            long totalGift = Math.max(0L, asLong(u.get("gift_gold_count")));
            String state = Objects.toString(u.get("state"), "1");
            LocalDateTime lastLogin = toLocalDateTime(u.get("last_login"));
            Long inactiveDays = lastLogin == null ? null : Math.max(0L, java.time.Duration.between(lastLogin, nowBj).toDays());
            boolean dormant = inactiveDays == null || inactiveDays >= 30L;
            if (dormant) dormantLiabilityOwners++;

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("uid", uid);
            row.put("nickName", Objects.toString(u.get("nick_name"), ""));
            row.put("banned", !"1".equals(state));
            row.put("unclaimedGold", giftGold);
            row.put("lifetimeRebateGold", totalGift);
            row.put("claimRatePct", totalGift > 0L ? pct(Math.max(0L, totalGift - giftGold), totalGift) : 0.0);
            row.put("lastLogin", lastLogin == null ? "从未登录" : TS_FMT.format(lastLogin));
            row.put("inactiveDays", inactiveDays);
            row.put("dormant", dormant);
            unclaimedRows.add(row);
        }

        long platformNetFeeTotal = totalFeeGold - totalRebateGold;
        long netRetainedChipsTotal = totalChipsBought - totalChipsRedeemed;
        double chipRetentionPct = retentionPct(totalChipsBought, totalChipsRedeemed);
        double effectiveRebateRatePct = pct(totalRebateGold, totalFeeGold);
        double rebateCoveragePct = pct(totalRebateEligiblePurchases, totalPurchases);
        double claimVelocityPct = pct(totalClaimedGold, totalRebateGold);
        double roiMultiple = totalRebateGold > 0L
                ? BigDecimal.valueOf((double) totalChipsBought / totalRebateGold).setScale(2, RoundingMode.HALF_UP).doubleValue()
                : 0.0;

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("days", days);
        summary.put("fromDay", fromDay.toString());
        summary.put("untilDay", today.toString());
        summary.put("policyRatePercent", policyRatePercent);
        summary.put("totalPurchases", totalPurchases);
        summary.put("rebateEligiblePurchases", totalRebateEligiblePurchases);
        summary.put("rebateCoveragePct", rebateCoveragePct);
        summary.put("totalChipsBought", totalChipsBought);
        summary.put("totalRedeemCount", totalRedeemCount);
        summary.put("totalChipsRedeemed", totalChipsRedeemed);
        summary.put("totalGoldCredited", totalGoldCredited);
        summary.put("netRetainedChips", netRetainedChipsTotal);
        summary.put("chipRetentionPct", chipRetentionPct);
        summary.put("totalFeeGold", totalFeeGold);
        summary.put("totalRebateGold", totalRebateGold);
        summary.put("totalExpectedRebateGold", totalExpectedRebateGold);
        summary.put("rebateVarianceGold", totalRebateGold - totalExpectedRebateGold);
        summary.put("rebateVarianceOwners", rebateVarianceOwners);
        summary.put("platformNetFeeGold", platformNetFeeTotal);
        summary.put("effectiveRebateRatePct", effectiveRebateRatePct);
        summary.put("rebateChipRoiMultiple", roiMultiple);
        summary.put("windowClaimCount", totalClaimCount);
        summary.put("windowClaimedGold", totalClaimedGold);
        summary.put("claimVelocityPct", claimVelocityPct);
        summary.put("unclaimedOwnerCount", asLong(liabSum.get("unclaimed_owner_count")));
        summary.put("totalUnclaimedGold", asLong(liabSum.get("total_unclaimed_gold")));
        summary.put("totalLifetimeRebateGold", asLong(liabSum.get("total_lifetime_rebate_gold")));
        summary.put("highLiabilityOwners", asLong(liabSum.get("high_liability_owners")));
        summary.put("dormantLiabilityOwners", dormantLiabilityOwners);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("generatedAt", TS_FMT.format(nowBj));
        result.put("summary", summary);
        result.put("daily", dailySeries);
        result.put("owners", topOwners);
        result.put("unclaimed", unclaimedRows);

        cache.put(cacheKey, new CacheEntry(nowMs + CACHE_TTL_MS, result));
        return result;
    }

    @SuppressWarnings("unchecked")
    public void writeCsv(OutputStream out, String section, Map<String, Object> data) throws IOException {
        validateCsvSection(section);
        switch (section.strip()) {
            case "daily" -> {
                CsvExport.writeRow(out, "营业日", "买入笔数", "返利资格笔数", "买入人数", "受益房主数",
                        "买入筹码", "兑回筹码", "净留存筹码", "留存率(%)", "服务费金币",
                        "房主返利金币", "平台净服务费", "实际返利比(%)", "返利提取笔数", "已提取金币");
                for (var r : (List<Map<String, Object>>) data.getOrDefault("daily", List.of())) {
                    CsvExport.writeRow(out, r.get("day"), r.get("purchaseCount"), r.get("rebateEligibleCount"),
                            r.get("uniqueBuyers"), r.get("uniqueOwners"), r.get("chipsBought"),
                            r.get("chipsRedeemed"), r.get("netRetainedChips"), r.get("chipRetentionPct"),
                            r.get("feeGold"), r.get("rebateGold"), r.get("platformNetFeeGold"),
                            r.get("effectiveRebateRatePct"), r.get("claimCount"), r.get("claimedGold"));
                }
            }
            case "owners" -> {
                CsvExport.writeRow(out, "房主UID", "昵称", "账号状态", "活跃房间数", "消费玩家数",
                        "买码笔数", "带动买码总额", "服务费金币", "实发返利", "预期返利",
                        "差额", "平台净服务费", "实际返利比(%)", "窗口已提取", "当前待领余额", "历史累计返利", "最近返利时间");
                for (var r : (List<Map<String, Object>>) data.getOrDefault("owners", List.of())) {
                    CsvExport.writeRow(out, r.get("ownerUid"), r.get("nickName"),
                            Boolean.TRUE.equals(r.get("banned")) ? "封禁" : "正常",
                            r.get("roomCount"), r.get("uniqueBuyers"), r.get("purchaseCount"),
                            r.get("chipsBought"), r.get("feeGold"), r.get("rebateGold"),
                            r.get("expectedRebateGold"), r.get("rebateVariance"), r.get("platformNetFeeGold"),
                            r.get("effectiveRatePct"), r.get("claimedInWindow"), r.get("unclaimedBalance"),
                            r.get("lifetimeRebateGold"), r.get("lastRebateAt"));
                }
            }
            default -> {
                CsvExport.writeRow(out, "房主UID", "昵称", "账号状态", "当前待领返利(金币)", "历史累计返利(金币)",
                        "历史领取率(%)", "最近登录", "未登录天数", "沉睡(>30天)");
                for (var r : (List<Map<String, Object>>) data.getOrDefault("unclaimed", List.of())) {
                    CsvExport.writeRow(out, r.get("uid"), r.get("nickName"),
                            Boolean.TRUE.equals(r.get("banned")) ? "封禁" : "正常",
                            r.get("unclaimedGold"), r.get("lifetimeRebateGold"), r.get("claimRatePct"),
                            r.get("lastLogin"), r.get("inactiveDays") == null ? "" : r.get("inactiveDays"),
                            Boolean.TRUE.equals(r.get("dormant")) ? "是" : "否");
                }
            }
        }
    }

    private static double retentionPct(long bought, long redeemed) {
        if (bought <= 0L) return 0.0;
        double rate = (double) (bought - redeemed) * 100.0 / bought;
        return BigDecimal.valueOf(rate).setScale(1, RoundingMode.HALF_UP).doubleValue();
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
