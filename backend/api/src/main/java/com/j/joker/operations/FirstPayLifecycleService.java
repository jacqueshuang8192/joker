package com.j.joker.operations;

import com.j.joker.mapper.FirstPayLifecycleMapper;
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
 * 玩家首充破冰转化路径、复购周期与商品阶梯升级洞察服务（严格零新表、仅限 orders/ledger 权限，support 严禁访问）。
 */
@Service
public class FirstPayLifecycleService {
    private static final ZoneId BUSINESS_ZONE = AgentDailyReports.BUSINESS_ZONE;
    private static final DateTimeFormatter TS_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final Set<Integer> ALLOWED_DAYS = Set.of(14, 30, 60, 90);
    private static final Set<String> ALLOWED_ORIGINS = Set.of("all", "agent", "invite", "organic");
    private static final Set<String> ALLOWED_SECTIONS = Set.of(
            "latencyBuckets", "repurchaseBuckets", "icebreakerSkus", "upgradeMatrix", "topUpgraders");
    private static final int BUYER_SCAN_LIMIT = 3_000;
    private static final long CACHE_TTL_MS = 60_000L;

    private static final String[] LATENCY_KEYS = {"lt_1h", "1h_24h", "1d_3d", "3d_7d", "7d_30d", "gt_30d"};
    private static final String[] LATENCY_LABELS = {"1小时内闪充", "1~24小时", "1~3天", "3~7天", "7~30天", "30天以上慢热"};
    private static final String[] REPURCHASE_KEYS = {"lt_24h", "1d_3d", "3d_7d", "7d_14d", "14d_30d", "gt_30d"};
    private static final String[] REPURCHASE_LABELS = {"24小时内连充", "1~3天复购", "3~7天复购", "7~14天复购", "14~30天复购", "30天以上回流"};
    private static final String[] TIER_LABELS = {"T1 (≤¥10)", "T2 (¥10~30)", "T3 (¥30~100)", "T4 (¥100~300)", "T5 (>¥300)"};

    private final FirstPayLifecycleMapper mapper;
    private final ConcurrentHashMap<String, CacheEntry> cache = new ConcurrentHashMap<>();

    private record CacheEntry(long expiresAtMs, Map<String, Object> data) {}

    private record OrderRec(long orderId, long goodsId, int goodType, BigDecimal price, long ts) {}

    private static final class BucketAcc {
        long buyers;
        long repeatBuyers;
        long upgradedBuyers;
        BigDecimal firstYuan = BigDecimal.ZERO;
        BigDecimal secondYuan = BigDecimal.ZERO;
    }

    private static final class SkuAcc {
        final long goodsId;
        final String goodsName;
        final String categoryLabel;
        long firstBuyers;
        long repeatBuyers;
        long upgradedBuyers;
        BigDecimal firstYuan = BigDecimal.ZERO;
        BigDecimal lifetimeYuan = BigDecimal.ZERO;

        SkuAcc(long goodsId, String goodsName, String categoryLabel) {
            this.goodsId = goodsId;
            this.goodsName = goodsName;
            this.categoryLabel = categoryLabel;
        }
    }

    private static final class MatrixAcc {
        long firstBuyers;
        long repeatBuyers;
        final long[] toTier = new long[5];
        long stepUpCount;
        long stepDownCount;
    }

    public FirstPayLifecycleService(FirstPayLifecycleMapper mapper) {
        this.mapper = mapper;
    }

    public static void validateCsvSection(String section) {
        if (section == null || !ALLOWED_SECTIONS.contains(section.strip())) {
            throw new ResponseStatusException(BAD_REQUEST,
                    "导出维度仅支持 latencyBuckets、repurchaseBuckets、icebreakerSkus、upgradeMatrix 或 topUpgraders");
        }
    }

    public Map<String, Object> analyze(int days, String origin, boolean refresh) {
        if (!ALLOWED_DAYS.contains(days)) {
            throw new ResponseStatusException(BAD_REQUEST, "统计窗口仅支持 14、30、60 或 90 天");
        }
        String normOrigin = origin == null || origin.isBlank() ? "all" : origin.strip().toLowerCase(Locale.ROOT);
        if (!ALLOWED_ORIGINS.contains(normOrigin)) {
            throw new ResponseStatusException(BAD_REQUEST, "获客来源筛选仅支持 all、agent、invite 或 organic");
        }
        String cacheKey = days + ":" + normOrigin;
        long nowMs = System.currentTimeMillis();
        if (!refresh) {
            CacheEntry hit = cache.get(cacheKey);
            if (hit != null && hit.expiresAtMs() > nowMs) return hit.data();
        }

        LocalDate today = LocalDate.now(BUSINESS_ZONE);
        LocalDate fromDay = today.minusDays(days - 1L);
        long fromSec = AgentDailyReports.start(fromDay);
        long untilSec = AgentDailyReports.start(today.plusDays(1L));
        LocalDateTime nowBj = LocalDateTime.now(BUSINESS_ZONE);

        List<Long> buyerIds = mapper.listWindowBuyerIds(fromSec, untilSec, BUYER_SCAN_LIMIT);
        if (buyerIds == null) buyerIds = List.of();
        boolean buyerSampleTruncated = buyerIds.size() >= BUYER_SCAN_LIMIT;

        // 分块拉取终身已付订单 + 玩家获客来源 + 商品目录
        Map<Long, List<OrderRec>> ordersByUid = new HashMap<>();
        Map<Long, Map<String, Object>> originByUid = new HashMap<>();
        if (!buyerIds.isEmpty()) {
            for (int i = 0; i < buyerIds.size(); i += 300) {
                List<Long> chunk = buyerIds.subList(i, Math.min(i + 300, buyerIds.size()));
                for (var o : safeList(mapper.listLifetimePaidOrdersForPlayers(chunk))) {
                    long uid = asLong(o.get("player_id"));
                    if (uid <= 0L) continue;
                    ordersByUid.computeIfAbsent(uid, k -> new ArrayList<>()).add(new OrderRec(
                            asLong(o.get("orderid")),
                            asLong(o.get("goodsid")),
                            (int) asLong(o.get("good_type")),
                            asDecimal(o.get("eff_price")),
                            asLong(o.get("eff_ts"))));
                }
            }
            for (int i = 0; i < buyerIds.size(); i += 500) {
                List<Long> chunk = buyerIds.subList(i, Math.min(i + 500, buyerIds.size()));
                for (var u : safeList(mapper.lookupPlayerOrigins(chunk))) {
                    originByUid.put(asLong(u.get("uid")), u);
                }
            }
        }

        Map<Long, Map<String, Object>> goodsMap = new HashMap<>();
        for (var g : safeList(mapper.listGoodsCatalog())) {
            goodsMap.put(asLong(g.get("goodsid")), g);
        }

        Map<String, BucketAcc> latencyMap = new LinkedHashMap<>();
        for (String k : LATENCY_KEYS) latencyMap.put(k, new BucketAcc());
        Map<String, BucketAcc> repurchaseMap = new LinkedHashMap<>();
        for (String k : REPURCHASE_KEYS) repurchaseMap.put(k, new BucketAcc());
        Map<Long, SkuAcc> skuMap = new LinkedHashMap<>();
        MatrixAcc[] matrix = new MatrixAcc[5];
        for (int i = 0; i < 5; i++) matrix[i] = new MatrixAcc();

        long newFirstPayers = 0L;
        long returningPayersInWindow = 0L;
        long repeatAfterFirst = 0L;
        long stepUpPayers = 0L;
        long sameDayFirstPayers = 0L;
        BigDecimal totalFirstYuan = BigDecimal.ZERO;
        BigDecimal totalLifetimeYuan = BigDecimal.ZERO;
        List<Double> latencyHoursList = new ArrayList<>();
        List<Double> repurchaseDaysList = new ArrayList<>();
        List<Map<String, Object>> upgraders = new ArrayList<>();

        for (var entry : ordersByUid.entrySet()) {
            long uid = entry.getKey();
            List<OrderRec> orders = entry.getValue();
            if (orders.isEmpty()) continue;
            orders.sort(Comparator.comparingLong(OrderRec::ts).thenComparingLong(OrderRec::orderId));

            var profile = originByUid.get(uid);
            String playerOrigin = classifyOrigin(profile);
            if (!"all".equals(normOrigin) && !normOrigin.equals(playerOrigin)) continue;

            OrderRec first = orders.getFirst();
            // 仅将终身首单落在当前统计窗口的玩家归入“本窗破冰首充人群”，避免把老付费玩家错算成首充
            if (first.ts() < fromSec || first.ts() >= untilSec) {
                returningPayersInWindow++;
                continue;
            }

            newFirstPayers++;
            BigDecimal firstPrice = first.price();
            totalFirstYuan = totalFirstYuan.add(firstPrice);

            BigDecimal lifetime = BigDecimal.ZERO;
            BigDecimal maxSubsequent = BigDecimal.ZERO;
            for (int i = 0; i < orders.size(); i++) {
                BigDecimal p = orders.get(i).price();
                lifetime = lifetime.add(p);
                if (i > 0 && p.compareTo(maxSubsequent) > 0) maxSubsequent = p;
            }
            totalLifetimeYuan = totalLifetimeYuan.add(lifetime);

            boolean repeated = orders.size() >= 2;
            int firstTier = priceTier(firstPrice);
            int peakNextTier = repeated ? priceTier(maxSubsequent) : -1;
            boolean upgraded = repeated && peakNextTier > firstTier;
            boolean steppedDown = repeated && peakNextTier < firstTier;

            if (repeated) repeatAfterFirst++;
            if (upgraded) stepUpPayers++;

            // 1. 注册 -> 首充破冰延迟
            long regSec = profile == null ? 0L : asLong(profile.get("reg_sec"));
            long latencySec = (regSec > 0L && first.ts() >= regSec) ? (first.ts() - regSec) : 0L;
            if (latencySec < 86_400L) sameDayFirstPayers++;
            latencyHoursList.add(latencySec / 3600.0);
            BucketAcc latAcc = latencyMap.get(latencyBucketKey(latencySec));
            latAcc.buyers++;
            if (repeated) latAcc.repeatBuyers++;
            latAcc.firstYuan = latAcc.firstYuan.add(firstPrice);

            // 2. 首单 -> 二单复购间隔
            Double secondPayDays = null;
            if (repeated) {
                OrderRec second = orders.get(1);
                long gapSec = Math.max(0L, second.ts() - first.ts());
                secondPayDays = BigDecimal.valueOf(gapSec / 86_400.0).setScale(1, RoundingMode.HALF_UP).doubleValue();
                repurchaseDaysList.add(gapSec / 86_400.0);
                BucketAcc repAcc = repurchaseMap.get(repurchaseBucketKey(gapSec));
                repAcc.buyers++;
                if (upgraded) repAcc.upgradedBuyers++;
                repAcc.firstYuan = repAcc.firstYuan.add(firstPrice);
                repAcc.secondYuan = repAcc.secondYuan.add(second.price());
            }

            // 3. 破冰 SKU 维度
            var gInfo = goodsMap.get(first.goodsId());
            String skuName = gInfo == null
                    ? (first.goodsId() > 0L ? ("商品#" + first.goodsId()) : "未登记商品")
                    : Objects.toString(gInfo.get("goodsname"), "商品#" + first.goodsId());
            String catLabel = goodsCategoryLabel(gInfo == null ? String.valueOf(first.goodType()) : Objects.toString(gInfo.get("category_type"), "0"));
            SkuAcc skuAcc = skuMap.computeIfAbsent(first.goodsId(), k -> new SkuAcc(k, skuName, catLabel));
            skuAcc.firstBuyers++;
            if (repeated) skuAcc.repeatBuyers++;
            if (upgraded) skuAcc.upgradedBuyers++;
            skuAcc.firstYuan = skuAcc.firstYuan.add(firstPrice);
            skuAcc.lifetimeYuan = skuAcc.lifetimeYuan.add(lifetime);

            // 4. 5x5 价位阶梯跃迁矩阵
            MatrixAcc mAcc = matrix[firstTier];
            mAcc.firstBuyers++;
            if (repeated) {
                mAcc.repeatBuyers++;
                mAcc.toTier[peakNextTier]++;
                if (upgraded) mAcc.stepUpCount++;
                else if (steppedDown) mAcc.stepDownCount++;
            }

            // 5. 阶梯跃迁高潜玩家清单（包含首单后复购或阶梯升级的玩家）
            if (repeated && maxSubsequent.compareTo(firstPrice) > 0) {
                double mult = firstPrice.signum() > 0
                        ? maxSubsequent.divide(firstPrice, 2, RoundingMode.HALF_UP).doubleValue()
                        : 1.0;
                Map<String, Object> up = new LinkedHashMap<>();
                up.put("uid", uid);
                up.put("nickName", profile == null ? "" : Objects.toString(profile.get("nick_name"), ""));
                up.put("origin", playerOrigin);
                up.put("originLabel", originLabel(playerOrigin));
                up.put("firstSkuName", skuName);
                up.put("firstYuan", yuan(firstPrice));
                up.put("maxSubsequentYuan", yuan(maxSubsequent));
                up.put("orderCount", orders.size());
                up.put("lifetimeYuan", yuan(lifetime));
                up.put("stepMultiple", mult);
                up.put("firstPayAt", formatEpoch(first.ts()));
                up.put("secondPayDays", secondPayDays);
                upgraders.add(up);
            }
        }

        // 组装输出集合
        List<Map<String, Object>> latencyRows = new ArrayList<>(LATENCY_KEYS.length);
        for (int i = 0; i < LATENCY_KEYS.length; i++) {
            BucketAcc acc = latencyMap.get(LATENCY_KEYS[i]);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("bucket", LATENCY_KEYS[i]);
            row.put("label", LATENCY_LABELS[i]);
            row.put("buyers", acc.buyers);
            row.put("sharePct", pct(acc.buyers, newFirstPayers));
            row.put("avgFirstYuan", avgYuan(acc.firstYuan, acc.buyers));
            row.put("repeatBuyers", acc.repeatBuyers);
            row.put("repurchaseRatePct", pct(acc.repeatBuyers, acc.buyers));
            latencyRows.add(row);
        }

        List<Map<String, Object>> repurchaseRows = new ArrayList<>(REPURCHASE_KEYS.length);
        for (int i = 0; i < REPURCHASE_KEYS.length; i++) {
            BucketAcc acc = repurchaseMap.get(REPURCHASE_KEYS[i]);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("bucket", REPURCHASE_KEYS[i]);
            row.put("label", REPURCHASE_LABELS[i]);
            row.put("buyers", acc.buyers);
            row.put("sharePct", pct(acc.buyers, repeatAfterFirst));
            row.put("avgFirstYuan", avgYuan(acc.firstYuan, acc.buyers));
            row.put("avgSecondYuan", avgYuan(acc.secondYuan, acc.buyers));
            row.put("upgradedBuyers", acc.upgradedBuyers);
            row.put("upgradeRatePct", pct(acc.upgradedBuyers, acc.buyers));
            repurchaseRows.add(row);
        }

        List<Map<String, Object>> icebreakerRows = new ArrayList<>(skuMap.size());
        for (var s : skuMap.values()) {
            BigDecimal avgFirst = s.firstBuyers > 0L
                    ? s.firstYuan.divide(BigDecimal.valueOf(s.firstBuyers), 2, RoundingMode.HALF_UP)
                    : BigDecimal.ZERO;
            BigDecimal avgLtv = s.firstBuyers > 0L
                    ? s.lifetimeYuan.divide(BigDecimal.valueOf(s.firstBuyers), 2, RoundingMode.HALF_UP)
                    : BigDecimal.ZERO;
            double ltvMult = avgFirst.signum() > 0
                    ? avgLtv.divide(avgFirst, 2, RoundingMode.HALF_UP).doubleValue()
                    : 0.0;
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("goodsId", s.goodsId);
            row.put("goodsName", s.goodsName);
            row.put("categoryLabel", s.categoryLabel);
            row.put("firstBuyers", s.firstBuyers);
            row.put("firstBuyerSharePct", pct(s.firstBuyers, newFirstPayers));
            row.put("repeatBuyers", s.repeatBuyers);
            row.put("repurchaseRatePct", pct(s.repeatBuyers, s.firstBuyers));
            row.put("upgradedBuyers", s.upgradedBuyers);
            row.put("upgradeRatePct", pct(s.upgradedBuyers, s.repeatBuyers));
            row.put("avgFirstYuan", avgFirst.toPlainString());
            row.put("avgLtvYuan", avgLtv.toPlainString());
            row.put("ltvMultiple", ltvMult);
            icebreakerRows.add(row);
        }
        icebreakerRows.sort(Comparator.comparingLong((Map<String, Object> r) -> asLong(r.get("firstBuyers"))).reversed()
                .thenComparing(Comparator.comparingDouble((Map<String, Object> r) -> ((Number) r.get("ltvMultiple")).doubleValue()).reversed()));

        List<Map<String, Object>> matrixRows = new ArrayList<>(5);
        for (int i = 0; i < 5; i++) {
            MatrixAcc m = matrix[i];
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("firstTier", TIER_LABELS[i]);
            row.put("firstBuyers", m.firstBuyers);
            row.put("repeatBuyers", m.repeatBuyers);
            row.put("toT1", m.toTier[0]);
            row.put("toT2", m.toTier[1]);
            row.put("toT3", m.toTier[2]);
            row.put("toT4", m.toTier[3]);
            row.put("toT5", m.toTier[4]);
            row.put("stepUpCount", m.stepUpCount);
            row.put("stepUpRatePct", pct(m.stepUpCount, m.repeatBuyers));
            row.put("stepDownCount", m.stepDownCount);
            matrixRows.add(row);
        }

        upgraders.sort(Comparator.comparing((Map<String, Object> r) -> asDecimal(r.get("lifetimeYuan"))).reversed()
                .thenComparing(Comparator.comparingDouble((Map<String, Object> r) -> ((Number) r.get("stepMultiple")).doubleValue()).reversed()));
        if (upgraders.size() > 100) upgraders = new ArrayList<>(upgraders.subList(0, 100));

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("days", days);
        summary.put("fromDay", fromDay.toString());
        summary.put("untilDay", today.toString());
        summary.put("origin", normOrigin);
        summary.put("windowBuyersSampled", buyerIds.size());
        summary.put("buyerSampleTruncated", buyerSampleTruncated);
        summary.put("newFirstPayers", newFirstPayers);
        summary.put("returningPayersInWindow", returningPayersInWindow);
        summary.put("sameDayFirstPayPct", pct(sameDayFirstPayers, newFirstPayers));
        summary.put("medianLatencyHours", median(latencyHoursList));
        summary.put("repeatAfterFirst", repeatAfterFirst);
        summary.put("repurchaseRatePct", pct(repeatAfterFirst, newFirstPayers));
        summary.put("medianRepurchaseDays", median(repurchaseDaysList));
        summary.put("stepUpPayers", stepUpPayers);
        summary.put("stepUpRatePct", pct(stepUpPayers, repeatAfterFirst));
        summary.put("avgFirstYuan", avgYuan(totalFirstYuan, newFirstPayers));
        summary.put("avgLifetimeYuan", avgYuan(totalLifetimeYuan, newFirstPayers));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("generatedAt", TS_FMT.format(nowBj));
        result.put("summary", summary);
        result.put("latencyBuckets", latencyRows);
        result.put("repurchaseBuckets", repurchaseRows);
        result.put("icebreakerSkus", icebreakerRows);
        result.put("upgradeMatrix", matrixRows);
        result.put("topUpgraders", upgraders);

        cache.entrySet().removeIf(e -> e.getValue().expiresAtMs() <= nowMs);
        if (cache.size() >= 32) cache.clear();
        cache.put(cacheKey, new CacheEntry(nowMs + CACHE_TTL_MS, result));
        return result;
    }

    @SuppressWarnings("unchecked")
    public void writeCsv(OutputStream out, String section, Map<String, Object> data) throws IOException {
        validateCsvSection(section);
        switch (section.strip()) {
            case "latencyBuckets" -> {
                CsvExport.writeRow(out, "注册至首充区间", "首充人数", "占比(%)", "首单均价(元)", "后续复购人数", "复购率(%)");
                for (var r : (List<Map<String, Object>>) data.getOrDefault("latencyBuckets", List.of())) {
                    CsvExport.writeRow(out, r.get("label"), r.get("buyers"), r.get("sharePct"),
                            r.get("avgFirstYuan"), r.get("repeatBuyers"), r.get("repurchaseRatePct"));
                }
            }
            case "repurchaseBuckets" -> {
                CsvExport.writeRow(out, "首单至二单间隔", "复购人数", "占比(%)", "首单均价(元)", "二单均价(元)", "档位跃迁人数", "升级率(%)");
                for (var r : (List<Map<String, Object>>) data.getOrDefault("repurchaseBuckets", List.of())) {
                    CsvExport.writeRow(out, r.get("label"), r.get("buyers"), r.get("sharePct"),
                            r.get("avgFirstYuan"), r.get("avgSecondYuan"), r.get("upgradedBuyers"), r.get("upgradeRatePct"));
                }
            }
            case "icebreakerSkus" -> {
                CsvExport.writeRow(out, "商品ID", "破冰商品名称", "分类", "首充人数", "首充占比(%)",
                        "复购人数", "复购率(%)", "档位升级人数", "升级率(%)", "首单均价(元)", "累计人均LTV(元)", "LTV倍数");
                for (var r : (List<Map<String, Object>>) data.getOrDefault("icebreakerSkus", List.of())) {
                    CsvExport.writeRow(out, r.get("goodsId"), r.get("goodsName"), r.get("categoryLabel"),
                            r.get("firstBuyers"), r.get("firstBuyerSharePct"), r.get("repeatBuyers"),
                            r.get("repurchaseRatePct"), r.get("upgradedBuyers"), r.get("upgradeRatePct"),
                            r.get("avgFirstYuan"), r.get("avgLtvYuan"), r.get("ltvMultiple"));
                }
            }
            case "upgradeMatrix" -> {
                CsvExport.writeRow(out, "首单价位档位", "首充人数", "复购人数", "后续最高T1", "后续最高T2",
                        "后续最高T3", "后续最高T4", "后续最高T5", "向上升级人数", "升级率(%)", "降档人数");
                for (var r : (List<Map<String, Object>>) data.getOrDefault("upgradeMatrix", List.of())) {
                    CsvExport.writeRow(out, r.get("firstTier"), r.get("firstBuyers"), r.get("repeatBuyers"),
                            r.get("toT1"), r.get("toT2"), r.get("toT3"), r.get("toT4"), r.get("toT5"),
                            r.get("stepUpCount"), r.get("stepUpRatePct"), r.get("stepDownCount"));
                }
            }
            default -> {
                CsvExport.writeRow(out, "玩家UID", "昵称", "获客来源", "首充破冰SKU", "首单金额(元)",
                        "后续最高单笔(元)", "累计单数", "累计LTV(元)", "升级倍数", "首充时间", "二单间隔(天)");
                for (var r : (List<Map<String, Object>>) data.getOrDefault("topUpgraders", List.of())) {
                    CsvExport.writeRow(out, r.get("uid"), r.get("nickName"), r.get("originLabel"),
                            r.get("firstSkuName"), r.get("firstYuan"), r.get("maxSubsequentYuan"),
                            r.get("orderCount"), r.get("lifetimeYuan"), r.get("stepMultiple"),
                            r.get("firstPayAt"), r.get("secondPayDays"));
                }
            }
        }
    }

    private static String classifyOrigin(Map<String, Object> profile) {
        if (profile == null) return "organic";
        if (asLong(profile.get("agent_id")) > 0L) return "agent";
        if (asLong(profile.get("has_promoter")) > 0L) return "invite";
        return "organic";
    }

    private static String originLabel(String origin) {
        return switch (origin) {
            case "agent" -> "代理渠道";
            case "invite" -> "裂变邀请";
            default -> "自然流量";
        };
    }

    private static String goodsCategoryLabel(String raw) {
        return switch (raw == null ? "0" : raw.strip()) {
            case "0" -> "房卡";
            case "1" -> "金币";
            case "2" -> "代理礼包";
            default -> "其他(" + raw + ")";
        };
    }

    private static int priceTier(BigDecimal price) {
        double p = price == null ? 0.0 : price.doubleValue();
        if (p <= 10.0) return 0;
        if (p <= 30.0) return 1;
        if (p <= 100.0) return 2;
        if (p <= 300.0) return 3;
        return 4;
    }

    private static String latencyBucketKey(long sec) {
        if (sec < 3_600L) return "lt_1h";
        if (sec < 86_400L) return "1h_24h";
        if (sec < 259_200L) return "1d_3d";
        if (sec < 604_800L) return "3d_7d";
        if (sec < 2_592_000L) return "7d_30d";
        return "gt_30d";
    }

    private static String repurchaseBucketKey(long sec) {
        if (sec < 86_400L) return "lt_24h";
        if (sec < 259_200L) return "1d_3d";
        if (sec < 604_800L) return "3d_7d";
        if (sec < 1_209_600L) return "7d_14d";
        if (sec < 2_592_000L) return "14d_30d";
        return "gt_30d";
    }

    private static Double median(List<Double> values) {
        if (values.isEmpty()) return null;
        Collections.sort(values);
        int n = values.size();
        double m = (n % 2 == 1) ? values.get(n / 2) : (values.get(n / 2 - 1) + values.get(n / 2)) / 2.0;
        return BigDecimal.valueOf(m).setScale(1, RoundingMode.HALF_UP).doubleValue();
    }

    private static String yuan(BigDecimal v) {
        return (v == null ? BigDecimal.ZERO : v).setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private static String avgYuan(BigDecimal sum, long cnt) {
        if (cnt <= 0L || sum == null) return "0.00";
        return sum.divide(BigDecimal.valueOf(cnt), 2, RoundingMode.HALF_UP).toPlainString();
    }

    private static double pct(long num, long denom) {
        if (denom <= 0L || num <= 0L) return 0.0;
        return BigDecimal.valueOf(num * 100.0 / denom).setScale(1, RoundingMode.HALF_UP).doubleValue();
    }

    private static String formatEpoch(long sec) {
        if (sec <= 0L) return "";
        return TS_FMT.format(LocalDateTime.ofInstant(Instant.ofEpochSecond(sec), BUSINESS_ZONE));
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
