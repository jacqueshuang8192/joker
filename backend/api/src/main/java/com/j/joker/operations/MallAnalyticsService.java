package com.j.joker.operations;

import com.j.joker.mapper.MallAnalyticsMapper;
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
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import static org.springframework.http.HttpStatus.BAD_REQUEST;

/**
 * 商城 SKU 转化、积分兑换利用率与奖池活动参与洞察服务（零新表、按权限严格裁剪财务数据）。
 * <ul>
 *   <li>当 {@code canViewRevenue == false}（例如仅具 content/fulfill 权限）时，绝不查询 {@code ims_tporders}，
 *       且不输出充值 GMV、客单价或复购营收等财务字段。</li>
 *   <li>{@code support} 角色在控制器层即被拦截（403），确保财务零泄漏。</li>
 * </ul>
 */
@Service
public class MallAnalyticsService {
    private static final ZoneId BUSINESS_ZONE = AgentDailyReports.BUSINESS_ZONE;
    private static final DateTimeFormatter TS_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final Set<Integer> ALLOWED_DAYS = Set.of(7, 14, 30, 90);
    private static final Set<String> ALLOWED_CATEGORIES = Set.of("all", "card", "gold", "other");
    private static final Set<String> ALLOWED_SECTIONS = Set.of("recharge", "points", "pools");
    private static final int CATALOG_LIMIT = 500;
    private static final int EXCHANGE_SCAN_LIMIT = 20_000;
    private static final int POOL_LIMIT = 200;
    private static final long CACHE_TTL_MS = 60_000L;

    private final MallAnalyticsMapper mapper;
    private final ConcurrentHashMap<String, CacheEntry> cache = new ConcurrentHashMap<>();

    private record CacheEntry(long expiresAtMs, Map<String, Object> data) {}

    public MallAnalyticsService(MallAnalyticsMapper mapper) {
        this.mapper = mapper;
    }

    public static void validateCsvSection(String section) {
        if (section == null || !ALLOWED_SECTIONS.contains(section.strip())) {
            throw new ResponseStatusException(BAD_REQUEST, "导出维度仅支持 recharge、points 或 pools");
        }
    }

    public Map<String, Object> analyze(int days, String category, boolean refresh, boolean canViewRevenue) {
        if (!ALLOWED_DAYS.contains(days)) {
            throw new ResponseStatusException(BAD_REQUEST, "统计窗口仅支持 7、14、30 或 90 天");
        }
        String normCat = category == null || category.isBlank() ? "all" : category.strip().toLowerCase(Locale.ROOT);
        if (!ALLOWED_CATEGORIES.contains(normCat)) {
            throw new ResponseStatusException(BAD_REQUEST, "商品分类仅支持 all、card、gold 或 other");
        }
        String cacheKey = days + ":" + normCat + ":" + (canViewRevenue ? "rev" : "norev");
        long nowMs = System.currentTimeMillis();
        if (!refresh) {
            CacheEntry hit = cache.get(cacheKey);
            if (hit != null && hit.expiresAtMs() > nowMs) return hit.data();
        }

        LocalDate today = LocalDate.now(BUSINESS_ZONE);
        LocalDate fromDay = today.minusDays(days - 1L);
        LocalDate untilDay = today.plusDays(1L);
        long fromSec = AgentDailyReports.start(fromDay);
        long untilSec = AgentDailyReports.start(untilDay);
        LocalDateTime sinceLocal = fromDay.atStartOfDay();
        LocalDateTime untilLocal = untilDay.atStartOfDay();
        LocalDateTime nowBj = LocalDateTime.now(BUSINESS_ZONE);

        // 1. 充值商城 SKU（严格仅 canViewRevenue=true 查询 ims_tpgoods / ims_tporders）
        List<Map<String, Object>> rechargeSkus = List.of();
        Map<String, Object> revenueSummary = null;
        if (canViewRevenue) {
            List<Map<String, Object>> rechargeCatalog = safeList(mapper.listRechargeCatalog(CATALOG_LIMIT));
            Map<Long, Map<String, Object>> salesByGoods = new HashMap<>();
            for (var s : safeList(mapper.aggregateRechargeSkus(fromSec, untilSec))) {
                long gid = asLong(s.get("goodsid"));
                if (gid > 0L) salesByGoods.put(gid, s);
            }
            BigDecimal totalGmv = BigDecimal.ZERO;
            long totalPaidOrders = 0L;
            long totalUnits = 0L;
            int activeSkus = 0;
            int zeroSaleActiveSkus = 0;
            List<Map<String, Object>> skuRows = new ArrayList<>();
            Set<Long> seenGoods = new HashSet<>();

            for (var g : rechargeCatalog) {
                long gid = asLong(g.get("goodsid"));
                if (gid <= 0L) continue;
                String catKey = classifyRechargeCategory(g.get("category_type"));
                if (!"all".equals(normCat) && !normCat.equals(catKey)) continue;
                seenGoods.add(gid);
                boolean onShelf = isOnShelf(g.get("goodsstatus"));
                if (onShelf) activeSkus++;
                var s = salesByGoods.get(gid);
                long paidOrders = s == null ? 0L : asLong(s.get("paid_orders"));
                long uniqueBuyers = s == null ? 0L : asLong(s.get("unique_buyers"));
                long repeatBuyers = s == null ? 0L : asLong(s.get("repeat_buyers"));
                BigDecimal gmv = s == null ? BigDecimal.ZERO : asDecimal(s.get("paid_gmv"));
                long units = s == null ? 0L : asLong(s.get("units_sold"));
                if (onShelf && paidOrders == 0L) zeroSaleActiveSkus++;
                totalGmv = totalGmv.add(gmv);
                totalPaidOrders += paidOrders;
                totalUnits += units;

                BigDecimal listPrice = asDecimal(g.get("goodsprice"));
                BigDecimal aov = paidOrders > 0L
                        ? gmv.divide(BigDecimal.valueOf(paidOrders), 2, RoundingMode.HALF_UP)
                        : BigDecimal.ZERO;
                double unitsPerYuan = gmv.signum() > 0
                        ? BigDecimal.valueOf(units).divide(gmv, 2, RoundingMode.HALF_UP).doubleValue()
                        : (listPrice.signum() > 0 ? BigDecimal.valueOf(Math.max(0L, asLong(g.get("cardnum"))))
                                .divide(listPrice, 2, RoundingMode.HALF_UP).doubleValue() : 0.0);

                Map<String, Object> row = new LinkedHashMap<>();
                row.put("goodsId", gid);
                row.put("goodsName", Objects.toString(g.get("goodsname"), "商品#" + gid));
                row.put("category", catKey);
                row.put("categoryLabel", rechargeCategoryLabel(g.get("category_type"), catKey));
                row.put("onShelf", onShelf);
                row.put("listPrice", listPrice.setScale(2, RoundingMode.HALF_UP).toPlainString());
                row.put("cardNum", asLong(g.get("cardnum")));
                row.put("paidOrders", paidOrders);
                row.put("uniqueBuyers", uniqueBuyers);
                row.put("repeatBuyers", repeatBuyers);
                row.put("repeatRatePct", pct(repeatBuyers, uniqueBuyers));
                row.put("paidGmv", gmv.setScale(2, RoundingMode.HALF_UP).toPlainString());
                row.put("aov", aov.toPlainString());
                row.put("unitsSold", units);
                row.put("unitsPerYuan", unitsPerYuan);
                row.put("zeroSaleAlert", onShelf && paidOrders == 0L);
                row.put("_gmvNum", gmv);
                skuRows.add(row);
            }
            // 保留目录中已删除但窗口内仍有已付成交的历史 SKU（仅 category=all 时并入）
            if ("all".equals(normCat)) {
                for (var entry : salesByGoods.entrySet()) {
                    long gid = entry.getKey();
                    if (seenGoods.contains(gid)) continue;
                    var s = entry.getValue();
                    long paidOrders = asLong(s.get("paid_orders"));
                    long uniqueBuyers = asLong(s.get("unique_buyers"));
                    long repeatBuyers = asLong(s.get("repeat_buyers"));
                    BigDecimal gmv = asDecimal(s.get("paid_gmv"));
                    long units = asLong(s.get("units_sold"));
                    totalGmv = totalGmv.add(gmv);
                    totalPaidOrders += paidOrders;
                    totalUnits += units;
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("goodsId", gid);
                    row.put("goodsName", "历史商品#" + gid);
                    row.put("category", "other");
                    row.put("categoryLabel", "历史/已下架");
                    row.put("onShelf", false);
                    row.put("listPrice", "0.00");
                    row.put("cardNum", 0L);
                    row.put("paidOrders", paidOrders);
                    row.put("uniqueBuyers", uniqueBuyers);
                    row.put("repeatBuyers", repeatBuyers);
                    row.put("repeatRatePct", pct(repeatBuyers, uniqueBuyers));
                    row.put("paidGmv", gmv.setScale(2, RoundingMode.HALF_UP).toPlainString());
                    row.put("aov", paidOrders > 0L
                            ? gmv.divide(BigDecimal.valueOf(paidOrders), 2, RoundingMode.HALF_UP).toPlainString()
                            : "0.00");
                    row.put("unitsSold", units);
                    row.put("unitsPerYuan", gmv.signum() > 0
                            ? BigDecimal.valueOf(units).divide(gmv, 2, RoundingMode.HALF_UP).doubleValue() : 0.0);
                    row.put("zeroSaleAlert", false);
                    row.put("_gmvNum", gmv);
                    skuRows.add(row);
                }
            }
            skuRows.sort((a, b) -> {
                BigDecimal ga = (BigDecimal) a.get("_gmvNum");
                BigDecimal gb = (BigDecimal) b.get("_gmvNum");
                int cmp = gb.compareTo(ga);
                if (cmp != 0) return cmp;
                return Long.compare(asLong(b.get("paidOrders")), asLong(a.get("paidOrders")));
            });
            for (var r : skuRows) {
                BigDecimal g = (BigDecimal) r.remove("_gmvNum");
                double sharePct = totalGmv.signum() > 0
                        ? g.multiply(BigDecimal.valueOf(100)).divide(totalGmv, 1, RoundingMode.HALF_UP).doubleValue()
                        : 0.0;
                r.put("revenueSharePct", sharePct);
            }
            rechargeSkus = skuRows;
            revenueSummary = new LinkedHashMap<>();
            revenueSummary.put("totalGmv", totalGmv.setScale(2, RoundingMode.HALF_UP).toPlainString());
            revenueSummary.put("totalPaidOrders", totalPaidOrders);
            revenueSummary.put("totalUnitsSold", totalUnits);
            revenueSummary.put("overallAov", totalPaidOrders > 0L
                    ? totalGmv.divide(BigDecimal.valueOf(totalPaidOrders), 2, RoundingMode.HALF_UP).toPlainString()
                    : "0.00");
            revenueSummary.put("activeSkus", activeSkus);
            revenueSummary.put("zeroSaleActiveSkus", zeroSaleActiveSkus);
            revenueSummary.put("skuUtilizationPct", pct(activeSkus - zeroSaleActiveSkus, activeSkus));
        }

        // 2. 积分商城 SKU 利用率与复兑统计
        List<Map<String, Object>> pointsCatalog = safeList(mapper.listPointsCatalog(CATALOG_LIMIT));
        List<Map<String, Object>> exchanges = safeList(mapper.listRecentExchanges(sinceLocal, untilLocal, EXCHANGE_SCAN_LIMIT));
        boolean exchangeTruncated = exchanges.size() >= EXCHANGE_SCAN_LIMIT;
        Map<Long, Long> pendingByGoods = new HashMap<>();
        long globalPendingExchanges = 0L;
        for (var p : safeList(mapper.countPendingExchangesByGoods())) {
            long gid = asLong(p.get("goods_id"));
            long cnt = asLong(p.get("pending_count"));
            if (gid > 0L) pendingByGoods.put(gid, cnt);
            globalPendingExchanges += cnt;
        }
        long filteredPendingExchanges = 0L;
        Map<Long, Map<Long, Integer>> exUsersByGoods = new HashMap<>();
        Map<Long, String> exNameFallback = new HashMap<>();
        for (var e : exchanges) {
            long gid = asLong(e.get("goods_id"));
            long uid = asLong(e.get("user_id"));
            if (gid <= 0L) continue;
            exUsersByGoods.computeIfAbsent(gid, k -> new HashMap<>()).merge(uid, 1, Integer::sum);
            String gn = Objects.toString(e.get("goods_name"), "").strip();
            if (!gn.isEmpty()) exNameFallback.putIfAbsent(gid, gn);
        }

        int activePointsSkus = 0;
        int zeroRedemptionActiveSkus = 0;
        long totalRedemptions = 0L;
        long totalPointsSpent = 0L;
        List<Map<String, Object>> pointsSkus = new ArrayList<>();
        Set<Long> seenPointsGoods = new HashSet<>();
        for (var g : pointsCatalog) {
            long gid = asLong(g.get("goods_id"));
            if (gid <= 0L) continue;
            String catKey = classifyPointsCategory(g.get("category_type"), g.get("category_name"), g.get("name"));
            if (!"all".equals(normCat) && !normCat.equals(catKey)) continue;
            seenPointsGoods.add(gid);
            boolean onShelf = isOnShelf(g.get("status"));
            if (onShelf) activePointsSkus++;
            long pointPrice = Math.max(0L, asLong(g.get("price")));
            var userCounts = exUsersByGoods.getOrDefault(gid, Map.of());
            long redemptions = 0L;
            long repeatRedeemers = 0L;
            for (int c : userCounts.values()) {
                redemptions += c;
                if (c >= 2) repeatRedeemers++;
            }
            long uniqueRedeemers = userCounts.size();
            long pointsSpent = redemptions * pointPrice;
            if (onShelf && redemptions == 0L) zeroRedemptionActiveSkus++;
            totalRedemptions += redemptions;
            totalPointsSpent += pointsSpent;

            String rawCatName = Objects.toString(g.get("category_name"), "").strip();
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("goodsId", gid);
            row.put("name", Objects.toString(g.get("name"), "积分商品#" + gid));
            row.put("category", catKey);
            row.put("categoryLabel", !rawCatName.isEmpty() ? rawCatName : ("other".equals(catKey) ? "积分商品" : categoryLabel(catKey)));
            row.put("onShelf", onShelf);
            row.put("pointPrice", pointPrice);
            row.put("redemptions", redemptions);
            row.put("uniqueRedeemers", uniqueRedeemers);
            row.put("repeatRedeemers", repeatRedeemers);
            row.put("repeatRatePct", pct(repeatRedeemers, uniqueRedeemers));
            row.put("pointsSpent", pointsSpent);
            long goodsPending = pendingByGoods.getOrDefault(gid, 0L);
            filteredPendingExchanges += goodsPending;
            row.put("pendingCount", goodsPending);
            row.put("zeroRedemptionAlert", onShelf && redemptions == 0L);
            pointsSkus.add(row);
        }
        if ("all".equals(normCat)) {
            for (var entry : exUsersByGoods.entrySet()) {
                long gid = entry.getKey();
                if (seenPointsGoods.contains(gid)) continue;
                long redemptions = 0L;
                long repeatRedeemers = 0L;
                for (int c : entry.getValue().values()) {
                    redemptions += c;
                    if (c >= 2) repeatRedeemers++;
                }
                totalRedemptions += redemptions;
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("goodsId", gid);
                row.put("name", exNameFallback.getOrDefault(gid, "历史积分商品#" + gid));
                row.put("category", "other");
                row.put("categoryLabel", "历史/已下架");
                row.put("onShelf", false);
                row.put("pointPrice", 0L);
                row.put("redemptions", redemptions);
                row.put("uniqueRedeemers", (long) entry.getValue().size());
                row.put("repeatRedeemers", repeatRedeemers);
                row.put("repeatRatePct", pct(repeatRedeemers, entry.getValue().size()));
                row.put("pointsSpent", 0L);
                long goodsPending = pendingByGoods.getOrDefault(gid, 0L);
                filteredPendingExchanges += goodsPending;
                row.put("pendingCount", goodsPending);
                row.put("zeroRedemptionAlert", false);
                pointsSkus.add(row);
            }
        }
        long totalPendingExchanges = "all".equals(normCat) ? globalPendingExchanges : filteredPendingExchanges;
        pointsSkus.sort((a, b) -> Long.compare(asLong(b.get("redemptions")), asLong(a.get("redemptions"))));

        // 3. 奖池生命周期与报名速度
        List<Map<String, Object>> poolsRaw = safeList(mapper.listAwardPools(POOL_LIMIT));
        List<Long> poolIds = new ArrayList<>(poolsRaw.size());
        for (var p : poolsRaw) {
            long pid = asLong(p.get("id"));
            if (pid > 0L) poolIds.add(pid);
        }
        Map<Long, Map<String, Object>> entryStats = new HashMap<>();
        List<Map<String, Object>> dailyVelocity = new ArrayList<>();
        long distinctPoolParticipants = 0L;
        long repeatPoolParticipants = 0L;
        if (!poolIds.isEmpty()) {
            for (var e : safeList(mapper.aggregateAwardPoolEntries(poolIds, fromSec, untilSec))) {
                long pid = asLong(e.get("pool_id"));
                if (pid > 0L) entryStats.put(pid, e);
            }
            Map<Integer, Map<String, Object>> byDayIdx = new HashMap<>();
            for (var d : safeList(mapper.dailyAwardPoolSignups(poolIds, fromSec, untilSec))) {
                byDayIdx.put((int) asLong(d.get("day_idx")), d);
            }
            for (int i = 0; i < days; i++) {
                LocalDate day = fromDay.plusDays(i);
                var hit = byDayIdx.get(i);
                dailyVelocity.add(Map.of(
                        "day", day.toString(),
                        "signups", hit == null ? 0L : asLong(hit.get("signups")),
                        "uniqueUids", hit == null ? 0L : asLong(hit.get("unique_uids"))));
            }
            Map<String, Object> cross = mapper.summarizeCrossPoolParticipants(poolIds);
            if (cross != null) {
                distinctPoolParticipants = asLong(cross.get("distinct_participants"));
                repeatPoolParticipants = asLong(cross.get("repeat_participants"));
            }
        }

        int livePools = 0, upcomingPools = 0, endedPools = 0, disabledPools = 0, zeroSignupLivePools = 0;
        long totalWindowPoolSignups = 0L;
        List<Map<String, Object>> awardPools = new ArrayList<>(poolsRaw.size());
        for (var p : poolsRaw) {
            long pid = asLong(p.get("id"));
            boolean enabled = asBool(p.get("enabled"));
            LocalDateTime startsAt = toLocalDateTime(p.get("starts_at"));
            LocalDateTime endsAt = toLocalDateTime(p.get("ends_at"));
            String lifecycle;
            if (!enabled) {
                lifecycle = "disabled";
                disabledPools++;
            } else if (startsAt != null && nowBj.isBefore(startsAt)) {
                lifecycle = "upcoming";
                upcomingPools++;
            } else if (endsAt != null && nowBj.isAfter(endsAt)) {
                lifecycle = "ended";
                endedPools++;
            } else {
                lifecycle = "live";
                livePools++;
            }
            var es = entryStats.get(pid);
            long totalEntrants = es == null ? 0L : asLong(es.get("total_entrants"));
            long windowEntrants = es == null ? 0L : asLong(es.get("window_entrants"));
            long lastAppliedSec = es == null ? 0L : asLong(es.get("last_applied_sec"));
            totalWindowPoolSignups += windowEntrants;
            boolean zeroAlert = "live".equals(lifecycle) && totalEntrants == 0L;
            if (zeroAlert) zeroSignupLivePools++;

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("poolId", pid);
            row.put("gameId", asLong(p.get("game_id")));
            row.put("gameName", Objects.toString(p.get("game_name"), ""));
            row.put("title", Objects.toString(p.get("title"), "奖池#" + pid));
            row.put("lifecycle", lifecycle);
            row.put("lifecycleLabel", lifecycleLabel(lifecycle));
            row.put("startsAt", startsAt == null ? "" : TS_FMT.format(startsAt));
            row.put("endsAt", endsAt == null ? "" : TS_FMT.format(endsAt));
            row.put("totalEntrants", totalEntrants);
            row.put("windowEntrants", windowEntrants);
            row.put("lastAppliedAt", lastAppliedSec > 0L
                    ? TS_FMT.format(Instant.ofEpochSecond(lastAppliedSec).atZone(BUSINESS_ZONE).toLocalDateTime())
                    : "");
            row.put("zeroSignupAlert", zeroAlert);
            awardPools.add(row);
        }

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("days", days);
        summary.put("category", normCat);
        summary.put("canViewRevenue", canViewRevenue);
        summary.put("pointsActiveSkus", activePointsSkus);
        summary.put("pointsZeroRedemptionSkus", zeroRedemptionActiveSkus);
        summary.put("pointsCatalogUtilizationPct", pct(activePointsSkus - zeroRedemptionActiveSkus, activePointsSkus));
        summary.put("totalRedemptions", totalRedemptions);
        summary.put("totalPointsSpent", totalPointsSpent);
        summary.put("pendingExchanges", totalPendingExchanges);
        summary.put("exchangeTruncated", exchangeTruncated);
        summary.put("totalPools", awardPools.size());
        summary.put("livePools", livePools);
        summary.put("upcomingPools", upcomingPools);
        summary.put("endedPools", endedPools);
        summary.put("disabledPools", disabledPools);
        summary.put("zeroSignupLivePools", zeroSignupLivePools);
        summary.put("windowPoolSignups", totalWindowPoolSignups);
        summary.put("distinctPoolParticipants", distinctPoolParticipants);
        summary.put("repeatPoolParticipants", repeatPoolParticipants);
        summary.put("crossPoolRepeatPct", pct(repeatPoolParticipants, distinctPoolParticipants));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("from", fromDay.toString());
        out.put("to", today.toString());
        out.put("days", days);
        out.put("category", normCat);
        out.put("canViewRevenue", canViewRevenue);
        out.put("summary", summary);
        if (canViewRevenue) {
            out.put("revenueSummary", revenueSummary);
            out.put("rechargeSkus", rechargeSkus);
        }
        out.put("pointsSkus", pointsSkus);
        out.put("awardPools", awardPools);
        out.put("dailyPoolVelocity", dailyVelocity);

        cache.put(cacheKey, new CacheEntry(nowMs + CACHE_TTL_MS, out));
        return out;
    }

    @SuppressWarnings("unchecked")
    public void writeCsv(OutputStream out, String section, Map<String, Object> data) throws IOException {
        switch (section.strip()) {
            case "recharge" -> {
                CsvExport.writeRow(out, "商品ID", "商品名称", "分类", "上架状态", "标价(元)", "面值单位",
                        "已付笔数", "独立买家", "复购买家", "复购率(%)", "窗口GMV(元)", "客单价(元)",
                        "营收占比(%)", "发放单位数", "元均单位", "零销量预警");
                for (var r : (List<Map<String, Object>>) data.getOrDefault("rechargeSkus", List.of())) {
                    CsvExport.writeRow(out, r.get("goodsId"), r.get("goodsName"), r.get("categoryLabel"),
                            Boolean.TRUE.equals(r.get("onShelf")) ? "在售" : "下架",
                            r.get("listPrice"), r.get("cardNum"), r.get("paidOrders"), r.get("uniqueBuyers"),
                            r.get("repeatBuyers"), r.get("repeatRatePct"), r.get("paidGmv"), r.get("aov"),
                            r.get("revenueSharePct"), r.get("unitsSold"), r.get("unitsPerYuan"),
                            Boolean.TRUE.equals(r.get("zeroSaleAlert")) ? "是" : "否");
                }
            }
            case "points" -> {
                CsvExport.writeRow(out, "商品ID", "商品名称", "分类", "上架状态", "所需积分",
                        "窗口兑换次数", "独立兑换人", "复兑人数", "复兑率(%)", "消耗总积分", "当前待核销", "零兑换预警");
                for (var r : (List<Map<String, Object>>) data.getOrDefault("pointsSkus", List.of())) {
                    CsvExport.writeRow(out, r.get("goodsId"), r.get("name"), r.get("categoryLabel"),
                            Boolean.TRUE.equals(r.get("onShelf")) ? "在售" : "下架",
                            r.get("pointPrice"), r.get("redemptions"), r.get("uniqueRedeemers"),
                            r.get("repeatRedeemers"), r.get("repeatRatePct"), r.get("pointsSpent"),
                            r.get("pendingCount"), Boolean.TRUE.equals(r.get("zeroRedemptionAlert")) ? "是" : "否");
                }
            }
            default -> {
                CsvExport.writeRow(out, "奖池ID", "活动标题", "关联游戏ID", "游戏名称", "生命周期",
                        "开始时间", "结束时间", "累计报名", "窗口新增报名", "最近报名时间", "零报名预警");
                for (var r : (List<Map<String, Object>>) data.getOrDefault("awardPools", List.of())) {
                    CsvExport.writeRow(out, r.get("poolId"), r.get("title"), r.get("gameId"), r.get("gameName"),
                            r.get("lifecycleLabel"), r.get("startsAt"), r.get("endsAt"),
                            r.get("totalEntrants"), r.get("windowEntrants"), r.get("lastAppliedAt"),
                            Boolean.TRUE.equals(r.get("zeroSignupAlert")) ? "是" : "否");
                }
            }
        }
    }

    /**
     * 充值商城商品分类（{@code ims_tpgoods.category_type}）：
     * {@code "0"} = 房卡，{@code "1"} = 金币，{@code "3"} = 代理礼包（归入 other）。
     */
    static String classifyRechargeCategory(Object raw) {
        String s = Objects.toString(raw, "").strip().toLowerCase(Locale.ROOT);
        if (s.equals("0") || s.contains("card") || s.contains("房卡")) return "card";
        if (s.equals("1") || s.contains("gold") || s.contains("coin") || s.contains("金币")) return "gold";
        return "other";
    }

    private static String rechargeCategoryLabel(Object raw, String key) {
        String s = Objects.toString(raw, "").strip();
        if ("3".equals(s)) return "代理礼包";
        return categoryLabel(key);
    }

    /**
     * 积分商城商品分类（{@code t_goods.category_type} 固定为 1 表示积分商品，需按分类名/商品名识别语义）。
     */
    static String classifyPointsCategory(Object rawType, Object categoryName, Object goodsName) {
        String hint = (Objects.toString(categoryName, "") + " " + Objects.toString(goodsName, ""))
                .strip().toLowerCase(Locale.ROOT);
        if (hint.contains("房卡") || hint.contains("card")) return "card";
        if (hint.contains("金币") || hint.contains("gold") || hint.contains("coin")) return "gold";
        String s = Objects.toString(rawType, "").strip().toLowerCase(Locale.ROOT);
        if (s.contains("card") || s.contains("房卡")) return "card";
        if (s.contains("gold") || s.contains("coin") || s.contains("金币")) return "gold";
        return "other";
    }

    private static String categoryLabel(String key) {
        return switch (key) {
            case "card" -> "房卡类";
            case "gold" -> "金币类";
            default -> "其他/周边";
        };
    }

    private static String lifecycleLabel(String lc) {
        return switch (lc) {
            case "live" -> "进行中";
            case "upcoming" -> "未开始";
            case "ended" -> "已结束";
            default -> "已停用";
        };
    }

    private static boolean isOnShelf(Object raw) {
        String s = Objects.toString(raw, "").strip().toLowerCase(Locale.ROOT);
        return "1".equals(s) || "true".equals(s) || "on".equals(s);
    }

    private static boolean asBool(Object raw) {
        if (raw instanceof Boolean b) return b;
        if (raw instanceof Number n) return n.intValue() != 0;
        String s = Objects.toString(raw, "").strip().toLowerCase(Locale.ROOT);
        return "1".equals(s) || "true".equals(s);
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

    private static BigDecimal asDecimal(Object v) {
        if (v instanceof BigDecimal bd) return bd;
        if (v instanceof Number n) return BigDecimal.valueOf(n.doubleValue());
        if (v == null) return BigDecimal.ZERO;
        try { return new BigDecimal(v.toString().strip()); } catch (NumberFormatException e) { return BigDecimal.ZERO; }
    }

    private static LocalDateTime toLocalDateTime(Object v) {
        if (v instanceof LocalDateTime dt) return dt;
        if (v instanceof java.sql.Timestamp ts) return ts.toLocalDateTime();
        if (v == null) return null;
        String s = v.toString().strip().replace('T', ' ');
        if (s.length() >= 19) s = s.substring(0, 19);
        try { return LocalDateTime.parse(s, DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")); }
        catch (Exception ignored) { return null; }
    }

    private static <T> List<T> safeList(List<T> in) {
        return in == null ? List.of() : in;
    }
}
