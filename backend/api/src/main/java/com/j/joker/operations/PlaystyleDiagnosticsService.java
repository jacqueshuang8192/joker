package com.j.joker.operations;

import static com.j.joker.operations.AgentDailyReports.BUSINESS_ZONE;
import static org.springframework.http.HttpStatus.BAD_REQUEST;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.j.joker.mapper.PlaystyleDiagnosticsMapper;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * 玩法场次热度趋势、局均耗卡效率与异常解散/空转诊断服务（纯零新表、纯 rooms 权限且 100% 零财务数据）。
 */
@Component
class PlaystyleDiagnosticsService {
    private static final Set<Integer> ALLOWED_DAYS = Set.of(7, 14, 30);
    private static final Set<String> ALLOWED_CATEGORIES = Set.of("all", "friend", "douniu", "hundred");
    private static final Set<String> ALLOWED_SECTIONS = Set.of("playstyles", "hourly", "anomalies");
    private static final int HUNDRED_ROUND_CAP = 20_000;
    private static final long CACHE_TTL_MS = 60_000L;
    private static final List<OperationsGameCatalog.Game> CATALOG = OperationsGameCatalog.definitions(Map.of());

    private record CacheEntry(long expiresAtMs, Map<String, Object> payload) {}
    private final Map<String, CacheEntry> cache = new ConcurrentHashMap<>();
    private final PlaystyleDiagnosticsMapper mapper;
    private final ObjectMapper json;

    PlaystyleDiagnosticsService(PlaystyleDiagnosticsMapper mapper, ObjectMapper json) {
        this.mapper = mapper;
        this.json = json;
    }

    static String validateParams(int days, String category) {
        if (!ALLOWED_DAYS.contains(days)) {
            throw new ResponseStatusException(BAD_REQUEST, "诊断周期仅支持 7、14 或 30 天");
        }
        String safe = (category == null || category.isBlank()) ? "all" : category.strip();
        if (!ALLOWED_CATEGORIES.contains(safe)) {
            throw new ResponseStatusException(BAD_REQUEST, "玩法分类仅支持 all/friend/douniu/hundred");
        }
        return safe;
    }

    static void validateCsvSection(String section) {
        if (section == null || !ALLOWED_SECTIONS.contains(section)) {
            throw new ResponseStatusException(BAD_REQUEST, "导出分区仅支持 playstyles/hourly/anomalies");
        }
    }

    static Double growthDeltaPct(long current, long previous) {
        if (previous <= 0L) return current > 0L ? 100.0 : 0.0;
        return BigDecimal.valueOf((current - previous) * 100.0 / previous)
                .setScale(1, RoundingMode.HALF_UP).doubleValue();
    }

    static double pct(long num, long den) {
        if (den <= 0L || num <= 0L) return 0.0;
        return BigDecimal.valueOf(num * 100.0 / den).setScale(1, RoundingMode.HALF_UP).doubleValue();
    }

    static double ratio(double num, long den) {
        if (den <= 0L || num <= 0.0) return 0.0;
        return BigDecimal.valueOf(num / den).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }

    private static final class HundredAcc {
        long closedRounds;
        long humanRounds;
        long emptyRounds;
        long totalBettorSeats;
        final Set<Long> uniqueHumans = new HashSet<>();
    }

    Map<String, Object> diagnose(int days, String category, boolean refresh) {
        String safeCategory = validateParams(days, category);
        String cacheKey = days + ":" + safeCategory;
        long nowMs = System.currentTimeMillis();
        if (!refresh) {
            CacheEntry hit = cache.get(cacheKey);
            if (hit != null && hit.expiresAtMs() > nowMs) {
                return hit.payload();
            }
        }

        LocalDate today = LocalDate.now(BUSINESS_ZONE);
        LocalDate fromDay = today.minusDays(days - 1L);
        LocalDate untilDay = today.plusDays(1L);
        LocalDate prevFromDay = fromDay.minusDays(days);

        long fromMs = AgentDailyReports.start(fromDay) * 1000L;
        long untilMs = AgentDailyReports.start(untilDay) * 1000L;
        long prevFromMs = AgentDailyReports.start(prevFromDay) * 1000L;

        LocalDateTime fromLocal = fromDay.atStartOfDay();
        LocalDateTime untilLocal = untilDay.atStartOfDay();
        LocalDateTime prevFromLocal = prevFromDay.atStartOfDay();

        LocalDateTime fromUtc = Instant.ofEpochMilli(fromMs).atOffset(ZoneOffset.UTC).toLocalDateTime();
        LocalDateTime untilUtc = Instant.ofEpochMilli(untilMs).atOffset(ZoneOffset.UTC).toLocalDateTime();
        LocalDateTime prevFromUtc = Instant.ofEpochMilli(prevFromMs).atOffset(ZoneOffset.UTC).toLocalDateTime();

        boolean needFriend = "all".equals(safeCategory) || "friend".equals(safeCategory);
        boolean needDouniu = "all".equals(safeCategory) || "douniu".equals(safeCategory);
        boolean needHundred = "all".equals(safeCategory) || "hundred".equals(safeCategory);

        // 1. 好友房：当期 & 环比上期
        Map<Integer, Map<String, Object>> fTableCur = new HashMap<>();
        Map<Integer, Map<String, Object>> fTablePrev = new HashMap<>();
        Map<Integer, Map<String, Object>> fReplayCur = new HashMap<>();
        Map<Integer, Map<String, Object>> fReplayPrev = new HashMap<>();
        if (needFriend) {
            for (var r : safeList(mapper.friendTableWindowStats(fromMs, untilMs))) {
                fTableCur.put((int) asLong(r.get("level")), r);
            }
            for (var r : safeList(mapper.friendTableWindowStats(prevFromMs, fromMs))) {
                fTablePrev.put((int) asLong(r.get("level")), r);
            }
            for (var r : safeList(mapper.friendReplayWindowStats(fromUtc, untilUtc))) {
                fReplayCur.put((int) asLong(r.get("level")), r);
            }
            for (var r : safeList(mapper.friendReplayWindowStats(prevFromUtc, fromUtc))) {
                fReplayPrev.put((int) asLong(r.get("level")), r);
            }
        }

        // 2. 斗牛 302：当期 & 环比上期
        Map<String, Object> dnActCur = needDouniu ? safeMap(mapper.douniuActivityWindowStats(fromLocal, untilLocal)) : Map.of();
        Map<String, Object> dnActPrev = needDouniu ? safeMap(mapper.douniuActivityWindowStats(prevFromLocal, fromLocal)) : Map.of();
        Map<String, Object> dnRndCur = needDouniu ? safeMap(mapper.douniuRoundWindowStats(fromLocal, untilLocal)) : Map.of();
        Map<String, Object> dnRndPrev = needDouniu ? safeMap(mapper.douniuRoundWindowStats(prevFromLocal, fromLocal)) : Map.of();

        // 3. 百人场：当期 & 环比上期 + 24小时真人对局分布
        Map<Integer, HundredAcc> hunCur = new HashMap<>();
        Map<Integer, HundredAcc> hunPrev = new HashMap<>();
        long[] hundredHourly = new long[24];
        boolean hundredTruncated = false;
        if (needHundred) {
            var curList = safeList(mapper.listClosedHundredRounds(fromMs, untilMs, HUNDRED_ROUND_CAP));
            hundredTruncated = curList.size() >= HUNDRED_ROUND_CAP;
            accumulateHundred(curList, hunCur, hundredHourly);
            var prevList = safeList(mapper.listClosedHundredRounds(prevFromMs, fromMs, HUNDRED_ROUND_CAP));
            accumulateHundred(prevList, hunPrev, null);
        }

        // 4. 组装全玩法诊断行与自动异常告警
        List<Map<String, Object>> playstyles = new ArrayList<>();
        List<Map<String, Object>> anomalies = new ArrayList<>();
        long totalOpened = 0L, totalPrevOpened = 0L, totalSettledRounds = 0L, totalPrevSettledRounds = 0L;
        long totalDissolved = 0L, totalBurnedCards = 0L;
        long totalHundredClosed = 0L, totalHundredHuman = 0L;

        for (var game : CATALOG) {
            String cat = game.category();
            if (!"all".equals(safeCategory) && !safeCategory.equals(cat)) continue;
            int lvl = game.level();
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("level", lvl);
            row.put("name", game.name());
            row.put("category", cat);
            row.put("categoryLabel", categoryLabel(cat));

            if ("friend".equals(cat)) {
                Map<String, Object> tc = fTableCur.getOrDefault(lvl, Map.of());
                Map<String, Object> tp = fTablePrev.getOrDefault(lvl, Map.of());
                Map<String, Object> rc = fReplayCur.getOrDefault(lvl, Map.of());
                Map<String, Object> rp = fReplayPrev.getOrDefault(lvl, Map.of());

                long opened = asLong(tc.get("opened_rooms"));
                long prevOpened = asLong(tp.get("opened_rooms"));
                long finished = asLong(tc.get("finished_rooms"));
                long closed = asLong(tc.get("closed_rooms"));
                long settled = asLong(rc.get("settled_rounds"));
                long prevSettled = asLong(rp.get("settled_rounds"));
                long activeRooms = asLong(rc.get("active_rooms"));
                long dissolved = asLong(rc.get("dissolved_rooms"));
                long redeals = asLong(rc.get("redeal_count"));
                long zeroRoundRooms = Math.max(0L, opened - activeRooms);

                double completionPct = pct(finished, opened);
                double dissolvePct = pct(dissolved, opened);
                double zeroRoundPct = pct(zeroRoundRooms, opened);
                double redealPct = pct(redeals, settled + redeals);

                totalOpened += opened;
                totalPrevOpened += prevOpened;
                totalSettledRounds += settled;
                totalPrevSettledRounds += prevSettled;
                totalDissolved += dissolved;

                row.put("openedRooms", opened);
                row.put("prevOpenedRooms", prevOpened);
                row.put("openedDeltaPct", growthDeltaPct(opened, prevOpened));
                row.put("settledRounds", settled);
                row.put("prevSettledRounds", prevSettled);
                row.put("roundsDeltaPct", growthDeltaPct(settled, prevSettled));
                row.put("finishedRooms", finished);
                row.put("closedRooms", closed);
                row.put("dissolvedRooms", dissolved);
                row.put("zeroRoundRooms", zeroRoundRooms);
                row.put("redealCount", redeals);
                row.put("completionRatePct", completionPct);
                row.put("dissolveRatePct", dissolvePct);
                row.put("zeroRoundRatePct", zeroRoundPct);
                row.put("redealRatePct", redealPct);
                row.put("avgRoundLimit", round1(asDouble(tc.get("avg_round_limit"))));
                row.put("avgRoundsReached", round1(asDouble(tc.get("avg_rounds_reached"))));
                row.put("burnedCards", null);
                row.put("cardsPerRoom", null);
                row.put("cardsPerRound", null);
                row.put("idleRatioPct", null);
                row.put("uniqueHumans", null);

                List<String> flags = new ArrayList<>();
                if (opened >= 10L) {
                    if (dissolvePct >= 30.0) {
                        flags.add("异常解散(" + dissolvePct + "%)");
                        anomalies.add(buildAnomaly(lvl, game.name(), cat, dissolvePct >= 50.0 ? "high" : "medium",
                                "解散率偏高", "近 " + days + " 天开房 " + opened + " 桌中有 " + dissolved + " 桌触发解散（" + dissolvePct + "%），建议核查牌桌规则争议或网络掉线"));
                    }
                    if (zeroRoundPct >= 40.0) {
                        flags.add("零局空房(" + zeroRoundPct + "%)");
                        anomalies.add(buildAnomaly(lvl, game.name(), cat, zeroRoundPct >= 65.0 ? "high" : "medium",
                                "零局空开房过多", "开房 " + opened + " 桌中约 " + zeroRoundRooms + " 桌未完成首局结算（" + zeroRoundPct + "%），建议排查邀约进房或准备超时体验"));
                    }
                    if (redealPct >= 25.0) {
                        flags.add("流局/重发偏高(" + redealPct + "%)");
                        anomalies.add(buildAnomaly(lvl, game.name(), cat, "medium",
                                "重发/流局率异常", "重发/流局 " + redeals + " 次，占比 " + redealPct + "%，建议抽查该玩法叫分或流局规则参数"));
                    }
                }
                row.put("healthStatus", flags.isEmpty() ? "healthy" : "warn");
                row.put("anomalySummary", String.join(" · ", flags));
            } else if ("douniu".equals(cat)) {
                long opened = asLong(dnActCur.get("opened_rooms"));
                long prevOpened = asLong(dnActPrev.get("opened_rooms"));
                long deducted = asLong(dnActCur.get("deducted_rooms"));
                long burned = asLong(dnActCur.get("burned_cards"));
                long clubRooms = asLong(dnActCur.get("club_rooms"));
                long publicRooms = asLong(dnActCur.get("public_rooms"));
                long settled = asLong(dnRndCur.get("settled_rounds"));
                long prevSettled = asLong(dnRndPrev.get("settled_rounds"));
                long activeRooms = asLong(dnRndCur.get("active_rooms"));
                long zeroRoundRooms = Math.max(0L, opened - activeRooms);
                double zeroRoundPct = pct(zeroRoundRooms, opened);
                double clubSharePct = pct(clubRooms, opened);
                double cardsPerRoom = ratio(burned, deducted);
                double cardsPerRound = ratio(burned, settled);

                totalOpened += opened;
                totalPrevOpened += prevOpened;
                totalSettledRounds += settled;
                totalPrevSettledRounds += prevSettled;
                totalBurnedCards += burned;

                row.put("openedRooms", opened);
                row.put("prevOpenedRooms", prevOpened);
                row.put("openedDeltaPct", growthDeltaPct(opened, prevOpened));
                row.put("settledRounds", settled);
                row.put("prevSettledRounds", prevSettled);
                row.put("roundsDeltaPct", growthDeltaPct(settled, prevSettled));
                row.put("deductedRooms", deducted);
                row.put("clubRooms", clubRooms);
                row.put("publicRooms", publicRooms);
                row.put("clubRoomSharePct", clubSharePct);
                row.put("zeroRoundRooms", zeroRoundRooms);
                row.put("zeroRoundRatePct", zeroRoundPct);
                row.put("burnedCards", burned);
                row.put("cardsPerRoom", cardsPerRoom);
                row.put("cardsPerRound", cardsPerRound);
                row.put("completionRatePct", pct(activeRooms, opened));
                row.put("dissolveRatePct", null);
                row.put("redealRatePct", null);
                row.put("idleRatioPct", null);
                row.put("uniqueHumans", null);

                List<String> flags = new ArrayList<>();
                if (opened >= 10L && zeroRoundPct >= 40.0) {
                    flags.add("零局空房(" + zeroRoundPct + "%)");
                    anomalies.add(buildAnomaly(lvl, game.name(), cat, zeroRoundPct >= 65.0 ? "high" : "medium",
                            "牛牛空开房比例偏高", "近 " + days + " 天开房 " + opened + " 桌中 " + zeroRoundRooms + " 桌无已结对局（" + zeroRoundPct + "%），请核查建房耗卡与进房体验"));
                }
                row.put("healthStatus", flags.isEmpty() ? "healthy" : "warn");
                row.put("anomalySummary", String.join(" · ", flags));
            } else {
                HundredAcc cur = hunCur.getOrDefault(lvl, new HundredAcc());
                HundredAcc prev = hunPrev.getOrDefault(lvl, new HundredAcc());
                double idlePct = pct(cur.emptyRounds, cur.closedRounds);
                double avgBettors = ratio(cur.totalBettorSeats, cur.humanRounds);

                totalSettledRounds += cur.humanRounds;
                totalPrevSettledRounds += prev.humanRounds;
                totalHundredClosed += cur.closedRounds;
                totalHundredHuman += cur.humanRounds;

                row.put("openedRooms", cur.closedRounds);
                row.put("prevOpenedRooms", prev.closedRounds);
                row.put("openedDeltaPct", growthDeltaPct(cur.closedRounds, prev.closedRounds));
                row.put("settledRounds", cur.humanRounds);
                row.put("prevSettledRounds", prev.humanRounds);
                row.put("roundsDeltaPct", growthDeltaPct(cur.humanRounds, prev.humanRounds));
                row.put("emptySystemRounds", cur.emptyRounds);
                row.put("idleRatioPct", idlePct);
                row.put("uniqueHumans", cur.uniqueHumans.size());
                row.put("avgBettorsPerHumanRound", avgBettors);
                row.put("completionRatePct", pct(cur.humanRounds, cur.closedRounds));
                row.put("dissolveRatePct", null);
                row.put("zeroRoundRatePct", null);
                row.put("redealRatePct", null);
                row.put("burnedCards", null);
                row.put("cardsPerRoom", null);
                row.put("cardsPerRound", null);

                List<String> flags = new ArrayList<>();
                if (cur.closedRounds >= 20L && idlePct >= 80.0) {
                    flags.add("空转率偏高(" + idlePct + "%)");
                    anomalies.add(buildAnomaly(lvl, game.name(), cat, idlePct >= 95.0 ? "high" : "medium",
                            "百人桌长期空转", "近 " + days + " 天封盘 " + cur.closedRounds + " 局中有 " + cur.emptyRounds + " 局无真人参与（空转率 " + idlePct + "%），建议评估开桌数或入口引导"));
                }
                row.put("healthStatus", flags.isEmpty() ? "healthy" : "warn");
                row.put("anomalySummary", String.join(" · ", flags));
            }
            playstyles.add(row);
        }

        playstyles.sort(Comparator.comparingLong((Map<String, Object> r) -> asLong(r.get("settledRounds"))).reversed()
                .thenComparing(Comparator.comparingLong((Map<String, Object> r) -> asLong(r.get("openedRooms"))).reversed())
                .thenComparingInt(r -> (int) asLong(r.get("level"))));

        // 5. 24 小时北京时间峰值分布
        long[] friendHourly = new long[24];
        long[] douniuHourly = new long[24];
        if (needFriend) {
            for (var r : safeList(mapper.friendHourlyProfile(fromMs, untilMs))) {
                int h = (int) asLong(r.get("hour_bj"));
                if (h >= 0 && h < 24) friendHourly[h] = asLong(r.get("opens"));
            }
        }
        if (needDouniu) {
            for (var r : safeList(mapper.douniuHourlyProfile(fromLocal, untilLocal))) {
                int h = (int) asLong(r.get("hour_bj"));
                if (h >= 0 && h < 24) douniuHourly[h] = asLong(r.get("opens"));
            }
        }
        List<Map<String, Object>> hourly = new ArrayList<>(24);
        int peakHour = 0;
        long peakTotal = -1L;
        for (int h = 0; h < 24; h++) {
            long tot = friendHourly[h] + douniuHourly[h] + hundredHourly[h];
            if (tot > peakTotal) {
                peakTotal = tot;
                peakHour = h;
            }
            Map<String, Object> hp = new LinkedHashMap<>();
            hp.put("hour", h);
            hp.put("label", String.format(Locale.ROOT, "%02d:00", h));
            hp.put("friendOpens", friendHourly[h]);
            hp.put("douniuOpens", douniuHourly[h]);
            hp.put("hundredHumanRounds", hundredHourly[h]);
            hp.put("totalActivity", tot);
            hourly.add(hp);
        }

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("playstyleCount", playstyles.size());
        summary.put("totalOpenedRooms", totalOpened);
        summary.put("openedDeltaPct", growthDeltaPct(totalOpened, totalPrevOpened));
        summary.put("totalSettledRounds", totalSettledRounds);
        summary.put("roundsDeltaPct", growthDeltaPct(totalSettledRounds, totalPrevSettledRounds));
        summary.put("totalDissolvedRooms", totalDissolved);
        summary.put("douniuBurnedCards", totalBurnedCards);
        summary.put("hundredClosedRounds", totalHundredClosed);
        summary.put("hundredHumanRounds", totalHundredHuman);
        summary.put("hundredIdleRatioPct", pct(Math.max(0L, totalHundredClosed - totalHundredHuman), totalHundredClosed));
        summary.put("anomalyCount", anomalies.size());
        summary.put("peakHourLabel", String.format(Locale.ROOT, "%02d:00–%02d:59", peakHour, peakHour));
        summary.put("peakHourActivity", Math.max(0L, peakTotal));
        summary.put("hundredTruncated", hundredTruncated);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("days", days);
        out.put("category", safeCategory);
        out.put("fromDay", fromDay.toString());
        out.put("toDay", today.toString());
        out.put("summary", summary);
        out.put("playstyles", playstyles);
        out.put("hourly", hourly);
        out.put("anomalies", anomalies);

        cache.put(cacheKey, new CacheEntry(nowMs + CACHE_TTL_MS, out));
        return out;
    }

    private void accumulateHundred(List<Map<String, Object>> rows, Map<Integer, HundredAcc> map, long[] hourlyOut) {
        for (var r : rows) {
            long tid = asLong(r.get("tid"));
            int level = (int) (tid >>> 16);
            HundredAcc acc = map.computeIfAbsent(level, k -> new HundredAcc());
            acc.closedRounds++;
            String rawReceipt = Objects.toString(r.get("receipt"), "");
            int humansInRound = 0;
            if (!rawReceipt.isBlank()) {
                try {
                    JsonNode arr = json.readTree(rawReceipt);
                    if (arr.isArray()) {
                        for (JsonNode item : arr) {
                            long uid = item.path("uid").asLong(0L);
                            if (uid > 0L && uid != GameActivityReports.SYSTEM_BANKER_UID) {
                                humansInRound++;
                                acc.uniqueHumans.add(uid);
                            }
                        }
                    }
                } catch (Exception ignored) {
                }
            }
            if (humansInRound > 0) {
                acc.humanRounds++;
                acc.totalBettorSeats += humansInRound;
                if (hourlyOut != null) {
                    long closedMs = asLong(r.get("closed_at"));
                    if (closedMs > 0L) {
                        int h = Instant.ofEpochMilli(closedMs).atZone(BUSINESS_ZONE).getHour();
                        if (h >= 0 && h < 24) hourlyOut[h]++;
                    }
                }
            } else {
                acc.emptyRounds++;
            }
        }
    }

    private static Map<String, Object> buildAnomaly(int level, String name, String category,
                                                    String severity, String title, String detail) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("level", level);
        m.put("name", name);
        m.put("category", category);
        m.put("severity", severity);
        m.put("title", title);
        m.put("detail", detail);
        return m;
    }

    private static String categoryLabel(String cat) {
        return switch (Objects.toString(cat, "")) {
            case "friend" -> "好友房";
            case "douniu" -> "斗牛房卡";
            case "hundred" -> "百人场";
            default -> cat;
        };
    }

    void writeCsv(OutputStream out, String section, Map<String, Object> data) throws IOException {
        switch (section) {
            case "hourly" -> {
                CsvExport.writeRow(out, "北京时段", "好友房开桌数", "斗牛302开桌数", "百人真人有效局", "合计活跃事件");
                for (var r : listOf(data, "hourly")) {
                    CsvExport.writeRow(out, r.get("label"), r.get("friendOpens"), r.get("douniuOpens"),
                            r.get("hundredHumanRounds"), r.get("totalActivity"));
                }
            }
            case "anomalies" -> {
                CsvExport.writeRow(out, "场次Level", "玩法名称", "分类", "告警级别", "异常类型", "诊断说明");
                for (var r : listOf(data, "anomalies")) {
                    CsvExport.writeRow(out, r.get("level"), r.get("name"), categoryLabel(Objects.toString(r.get("category"), "")),
                            r.get("severity"), r.get("title"), r.get("detail"));
                }
            }
            default -> {
                CsvExport.writeRow(out, "场次Level", "玩法名称", "分类", "开桌/封盘数", "开桌环比(%)",
                        "有效完局数", "完局环比(%)", "完赛/有效率(%)", "解散率(%)", "零局空房率(%)",
                        "重发流局率(%)", "牛牛耗卡", "桌均耗卡", "百人空转率(%)", "健康诊断");
                for (var r : listOf(data, "playstyles")) {
                    CsvExport.writeRow(out, r.get("level"), r.get("name"), r.get("categoryLabel"),
                            r.get("openedRooms"), r.get("openedDeltaPct"),
                            r.get("settledRounds"), r.get("roundsDeltaPct"),
                            r.get("completionRatePct"), r.get("dissolveRatePct"), r.get("zeroRoundRatePct"),
                            r.get("redealRatePct"), r.get("burnedCards"), r.get("cardsPerRoom"),
                            r.get("idleRatioPct"), r.get("anomalySummary"));
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> listOf(Map<String, Object> data, String key) {
        Object v = data.get(key);
        return v instanceof List<?> l ? (List<Map<String, Object>>) l : List.of();
    }

    private static double round1(double v) {
        return Double.isFinite(v) ? BigDecimal.valueOf(v).setScale(1, RoundingMode.HALF_UP).doubleValue() : 0.0;
    }

    private static long asLong(Object v) { return v instanceof Number n ? n.longValue() : 0L; }
    private static double asDouble(Object v) { return v instanceof Number n ? n.doubleValue() : 0.0; }
    private static <T> List<T> safeList(List<T> l) { return l == null ? List.of() : l; }
    private static Map<String, Object> safeMap(Map<String, Object> m) { return m == null ? Map.of() : m; }
}
