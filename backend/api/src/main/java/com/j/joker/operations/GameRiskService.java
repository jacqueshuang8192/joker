package com.j.joker.operations;

import static com.j.joker.operations.AgentDailyReports.BUSINESS_ZONE;
import static org.springframework.http.HttpStatus.BAD_REQUEST;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.j.joker.mapper.GameRiskMapper;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.*;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * 牌局异常盈亏、百人庄闲定向输血与 P2P 金币洗分风控服务（纯零新表，严格限定 ledger/system 权限，绝不向 support 暴露）。
 */
@Component
class GameRiskService {
    static final long SYSTEM_BANKER_UID = 999_999_999L;
    private static final Set<Integer> ALLOWED_HOURS = Set.of(24, 72, 168);
    private static final Set<String> ALLOWED_SECTIONS = Set.of("hundredPnl", "collusionPairs", "giftPairs", "giftHubs", "clubVault");
    private static final int HUNDRED_ROUND_CAP = 10_000;
    private static final int GIFT_ROW_CAP = 20_000;

    private final GameRiskMapper mapper;
    private final ObjectMapper json;

    GameRiskService(GameRiskMapper mapper, ObjectMapper json) {
        this.mapper = mapper;
        this.json = json;
    }

    static void validateWindow(int windowHours) {
        if (!ALLOWED_HOURS.contains(windowHours)) {
            throw new ResponseStatusException(BAD_REQUEST, "风控排查窗口仅支持 24、72 或 168 小时");
        }
    }

    static void validateCsvSection(String section) {
        if (section == null || !ALLOWED_SECTIONS.contains(section)) {
            throw new ResponseStatusException(BAD_REQUEST, "导出分区仅支持 hundredPnl/collusionPairs/giftPairs/giftHubs/clubVault");
        }
    }

    static String classifyPnlSeverity(int roundsPlayed, double winRatePct, long netChips) {
        if ((roundsPlayed >= 15 && winRatePct >= 75.0) || Math.abs(netChips) >= 500_000L) return "high";
        if ((roundsPlayed >= 10 && winRatePct >= 65.0) || Math.abs(netChips) >= 100_000L) return "medium";
        return "low";
    }

    static String classifyCollusionSeverity(int sharedRounds, long transferredChips, boolean sameIp) {
        if (sameIp && (sharedRounds >= 3 || transferredChips >= 20_000L)) return "high";
        if (sharedRounds >= 8 || transferredChips >= 200_000L) return "high";
        if (sharedRounds >= 5 || transferredChips >= 50_000L) return "medium";
        return "low";
    }

    static String classifyGiftPairSeverity(int count, long totalGold, long reverseGold, boolean sameIp) {
        if (sameIp && (count >= 3 || totalGold >= 10_000L)) return "high";
        if (reverseGold > 0L && (count >= 4 || totalGold >= 50_000L)) return "high";
        if (count >= 8 || totalGold >= 100_000L) return "high";
        if (count >= 4 || totalGold >= 20_000L) return "medium";
        return "low";
    }

    private static final class PlayerPnlAcc {
        int rounds, wins, bankerRounds;
        long netChips, maxSingleWin, worstSingleLoss;
    }

    private static final class CollusionAcc {
        final long bankerUid, bettorUid;
        int sharedRounds;
        long transferredChips, bankerTotalLoss;
        CollusionAcc(long b, long p) { this.bankerUid = b; this.bettorUid = p; }
    }

    private static final class GiftPairAcc {
        final long senderUid, receiverUid;
        int count;
        long totalGold;
        Object lastAt;
        GiftPairAcc(long s, long r) { this.senderUid = s; this.receiverUid = r; }
    }

    Map<String, Object> analyze(int windowHours) {
        validateWindow(windowHours);
        long nowMs = System.currentTimeMillis();
        long fromMs = nowMs - windowHours * 3_600_000L;
        long fromSec = fromMs / 1000L;
        LocalDateTime sinceLocal = Instant.ofEpochMilli(fromMs).atZone(BUSINESS_ZONE).toLocalDateTime();

        // 1. 单遍解析百人场已结小票：统计极值赢家/输家 & 真人庄->闲家定向输血对
        List<Map<String, Object>> rounds = safeList(mapper.listClosedHundredRounds(fromMs, nowMs, HUNDRED_ROUND_CAP));
        boolean hundredTruncated = rounds.size() >= HUNDRED_ROUND_CAP;
        Map<Long, PlayerPnlAcc> pnlByUid = new HashMap<>();
        Map<String, CollusionAcc> collusionByPair = new HashMap<>();
        long hundredSystemNet = 0L;

        for (var r : rounds) {
            Set<Long> humanBankers = new HashSet<>();
            String rawBankers = Objects.toString(r.get("bankers"), "");
            if (!rawBankers.isBlank()) {
                try {
                    JsonNode arr = json.readTree(rawBankers);
                    if (arr.isArray()) {
                        for (JsonNode b : arr) {
                            long buid = b.path("uid").asLong(0L);
                            if (buid > 0L && buid != SYSTEM_BANKER_UID) humanBankers.add(buid);
                        }
                    }
                } catch (Exception ignored) {
                }
            }
            String rawReceipt = Objects.toString(r.get("receipt"), "");
            if (rawReceipt.isBlank()) continue;
            try {
                JsonNode arr = json.readTree(rawReceipt);
                if (!arr.isArray()) continue;
                Map<Long, Long> losingBankers = new HashMap<>();
                Map<Long, Long> winningBettors = new HashMap<>();
                for (JsonNode item : arr) {
                    long uid = item.path("uid").asLong(0L);
                    long delta = item.path("turnBlc").asLong(0L);
                    if (uid <= 0L) continue;
                    if (uid == SYSTEM_BANKER_UID) {
                        hundredSystemNet += delta;
                        continue;
                    }
                    PlayerPnlAcc acc = pnlByUid.computeIfAbsent(uid, k -> new PlayerPnlAcc());
                    acc.rounds++;
                    if (delta > 0L) acc.wins++;
                    if (humanBankers.contains(uid)) acc.bankerRounds++;
                    acc.netChips += delta;
                    if (delta > acc.maxSingleWin) acc.maxSingleWin = delta;
                    if (delta < acc.worstSingleLoss) acc.worstSingleLoss = delta;

                    if (humanBankers.contains(uid) && delta < 0L) {
                        losingBankers.put(uid, -delta);
                    } else if (!humanBankers.contains(uid) && delta > 0L) {
                        winningBettors.put(uid, delta);
                    }
                }
                if (!losingBankers.isEmpty() && !winningBettors.isEmpty()) {
                    long totalBettorGain = 0L;
                    for (long g : winningBettors.values()) totalBettorGain += g;
                    for (var be : losingBankers.entrySet()) {
                        long bUid = be.getKey();
                        long bLoss = be.getValue();
                        for (var we : winningBettors.entrySet()) {
                            long wUid = we.getKey();
                            long attributed = totalBettorGain > 0L
                                    ? Math.min(we.getValue(),
                                            BigInteger.valueOf(bLoss)
                                                    .multiply(BigInteger.valueOf(we.getValue()))
                                                    .divide(BigInteger.valueOf(totalBettorGain))
                                                    .longValue())
                                    : 0L;
                            if (attributed <= 0L) continue;
                            String pk = bUid + ":" + wUid;
                            CollusionAcc ca = collusionByPair.computeIfAbsent(pk, k -> new CollusionAcc(bUid, wUid));
                            ca.sharedRounds++;
                            ca.transferredChips += attributed;
                            ca.bankerTotalLoss += bLoss;
                        }
                    }
                }
            } catch (Exception ignored) {
            }
        }

        // Top 20 赢家 & Top 20 输家
        List<Map.Entry<Long, PlayerPnlAcc>> winnersRaw = new ArrayList<>();
        List<Map.Entry<Long, PlayerPnlAcc>> losersRaw = new ArrayList<>();
        for (var e : pnlByUid.entrySet()) {
            if (e.getValue().netChips > 0L) winnersRaw.add(e);
            else if (e.getValue().netChips < 0L) losersRaw.add(e);
        }
        winnersRaw.sort((a, b) -> Long.compare(b.getValue().netChips, a.getValue().netChips));
        losersRaw.sort(Comparator.comparingLong(a -> a.getValue().netChips));
        if (winnersRaw.size() > 20) winnersRaw = winnersRaw.subList(0, 20);
        if (losersRaw.size() > 20) losersRaw = losersRaw.subList(0, 20);

        List<CollusionAcc> collusionList = new ArrayList<>();
        for (var ca : collusionByPair.values()) {
            if (ca.sharedRounds >= 3 || ca.transferredChips >= 20_000L) collusionList.add(ca);
        }
        collusionList.sort((a, b) -> Long.compare(b.transferredChips, a.transferredChips));
        if (collusionList.size() > 20) collusionList = collusionList.subList(0, 20);

        // 2. P2P 金币互赠洗分：定向高频对 + 双向互刷 + 星型归集/分发中枢
        List<Map<String, Object>> giftRows = safeList(mapper.listRecentGiftTransfers(sinceLocal, GIFT_ROW_CAP));
        LocalDateTime oldestGiftTime = giftRows.isEmpty() ? null : toLocalDateTime(giftRows.getLast().get("create_time"));
        boolean giftTruncated = giftRows.size() >= GIFT_ROW_CAP
                && (oldestGiftTime == null || !oldestGiftTime.isBefore(sinceLocal));
        Map<String, GiftPairAcc> giftPairsMap = new HashMap<>();
        Map<Long, Set<Long>> inSenders = new HashMap<>();
        Map<Long, Long> inGold = new HashMap<>();
        Map<Long, Integer> inCount = new HashMap<>();
        Map<Long, Set<Long>> outReceivers = new HashMap<>();
        Map<Long, Long> outGold = new HashMap<>();
        Map<Long, Integer> outCount = new HashMap<>();

        for (var g : giftRows) {
            if (g.containsKey("type") && asLong(g.get("type")) != 1L) continue;
            LocalDateTime ct = toLocalDateTime(g.get("create_time"));
            if (ct != null && ct.isBefore(sinceLocal)) continue;
            long fromUid = asLong(g.get("user_id"));
            long toUid = asLong(g.get("to_user_id"));
            long amt = asLong(g.get("roomcard_num"));
            if (fromUid <= 0L || toUid <= 0L || amt <= 0L) continue;
            String key = fromUid + ":" + toUid;
            GiftPairAcc pa = giftPairsMap.computeIfAbsent(key, k -> new GiftPairAcc(fromUid, toUid));
            pa.count++;
            pa.totalGold += amt;
            if (pa.lastAt == null) pa.lastAt = g.get("create_time");

            inSenders.computeIfAbsent(toUid, k -> new HashSet<>()).add(fromUid);
            inGold.merge(toUid, amt, Long::sum);
            inCount.merge(toUid, 1, Integer::sum);

            outReceivers.computeIfAbsent(fromUid, k -> new HashSet<>()).add(toUid);
            outGold.merge(fromUid, amt, Long::sum);
            outCount.merge(fromUid, 1, Integer::sum);
        }

        List<GiftPairAcc> topGiftPairs = new ArrayList<>();
        for (var pa : giftPairsMap.values()) {
            GiftPairAcc rev = giftPairsMap.get(pa.receiverUid + ":" + pa.senderUid);
            boolean bidirectional = rev != null && rev.totalGold > 0L;
            if (pa.count >= 2 || pa.totalGold >= 10_000L || bidirectional) {
                topGiftPairs.add(pa);
            }
        }
        topGiftPairs.sort((a, b) -> Long.compare(b.totalGold, a.totalGold));
        if (topGiftPairs.size() > 20) topGiftPairs = topGiftPairs.subList(0, 20);

        List<Map<String, Object>> rawHubs = new ArrayList<>();
        for (var e : inSenders.entrySet()) {
            if (e.getValue().size() >= 3) {
                rawHubs.add(Map.of("hubType", "fan_in", "label", "多对一归集（疑似银商/收分号）",
                        "uid", e.getKey(), "peerCount", e.getValue().size(),
                        "txCount", inCount.getOrDefault(e.getKey(), 0), "totalGold", inGold.getOrDefault(e.getKey(), 0L)));
            }
        }
        for (var e : outReceivers.entrySet()) {
            if (e.getValue().size() >= 3) {
                rawHubs.add(Map.of("hubType", "fan_out", "label", "一对多分发（疑似出分/盗号转移）",
                        "uid", e.getKey(), "peerCount", e.getValue().size(),
                        "txCount", outCount.getOrDefault(e.getKey(), 0), "totalGold", outGold.getOrDefault(e.getKey(), 0L)));
            }
        }
        rawHubs.sort((a, b) -> Long.compare(asLong(b.get("totalGold")), asLong(a.get("totalGold"))));
        if (rawHubs.size() > 20) rawHubs = rawHubs.subList(0, 20);

        // 3. 牛牛系统外围风险 + 俱乐部保险箱大额清分（TIMESTAMP 列按 epoch 秒过滤防 UTC/+8 偏差）
        Map<String, Object> side = safeMap(mapper.douniuSystemSideSummary(fromSec));
        List<Integer> activeClubs = safeList(mapper.listActiveDouniuClubIds(sinceLocal, 500));
        List<Map<String, Object>> rawVaultClearings = activeClubs.isEmpty()
                ? List.of()
                : safeList(mapper.listClubVaultClearings(activeClubs, fromSec, 20));

        // 4. 批量反查所有涉及 UID 的档案与 LastLogonIP（同 IP 实锤交叉核验）
        Set<Long> allUids = new LinkedHashSet<>();
        for (var e : winnersRaw) allUids.add(e.getKey());
        for (var e : losersRaw) allUids.add(e.getKey());
        for (var ca : collusionList) { allUids.add(ca.bankerUid); allUids.add(ca.bettorUid); }
        for (var pa : topGiftPairs) { allUids.add(pa.senderUid); allUids.add(pa.receiverUid); }
        for (var h : rawHubs) allUids.add(asLong(h.get("uid")));
        for (var v : rawVaultClearings) { allUids.add(asLong(v.get("operator_uid"))); allUids.add(asLong(v.get("target_uid"))); }
        allUids.removeIf(u -> u == null || u <= 0L);

        Map<Long, Map<String, Object>> playerByUid = new HashMap<>();
        if (!allUids.isEmpty()) {
            List<Long> idList = new ArrayList<>(allUids);
            for (int i = 0; i < idList.size(); i += 200) {
                for (var p : safeList(mapper.lookupPlayersWithIp(idList.subList(i, Math.min(i + 200, idList.size()))))) {
                    playerByUid.put(asLong(p.get("uid")), p);
                }
            }
        }

        int highAlerts = 0;
        List<Map<String, Object>> topWinners = new ArrayList<>();
        for (var e : winnersRaw) {
            var row = buildPnlRow("winner", e.getKey(), e.getValue(), playerByUid.get(e.getKey()));
            if ("high".equals(row.get("severity"))) highAlerts++;
            topWinners.add(row);
        }
        List<Map<String, Object>> topLosers = new ArrayList<>();
        for (var e : losersRaw) {
            topLosers.add(buildPnlRow("loser", e.getKey(), e.getValue(), playerByUid.get(e.getKey())));
        }

        List<Map<String, Object>> collusionRows = new ArrayList<>();
        for (var ca : collusionList) {
            Map<String, Object> bp = playerByUid.get(ca.bankerUid);
            Map<String, Object> wp = playerByUid.get(ca.bettorUid);
            String bIp = ipOf(bp), wIp = ipOf(wp);
            boolean sameIp = !bIp.isEmpty() && bIp.equals(wIp);
            String sev = classifyCollusionSeverity(ca.sharedRounds, ca.transferredChips, sameIp);
            if ("high".equals(sev)) highAlerts++;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("bankerUid", ca.bankerUid);
            m.put("bankerNick", nickOf(bp));
            m.put("bettorUid", ca.bettorUid);
            m.put("bettorNick", nickOf(wp));
            m.put("sharedRounds", ca.sharedRounds);
            m.put("transferredChips", ca.transferredChips);
            m.put("bankerTotalLoss", ca.bankerTotalLoss);
            m.put("sameIp", sameIp);
            m.put("sharedIp", sameIp ? bIp : "");
            m.put("severity", sev);
            collusionRows.add(m);
        }

        List<Map<String, Object>> giftPairRows = new ArrayList<>();
        for (var pa : topGiftPairs) {
            Map<String, Object> sp = playerByUid.get(pa.senderUid);
            Map<String, Object> rp = playerByUid.get(pa.receiverUid);
            String sIp = ipOf(sp), rIp = ipOf(rp);
            boolean sameIp = !sIp.isEmpty() && sIp.equals(rIp);
            GiftPairAcc rev = giftPairsMap.get(pa.receiverUid + ":" + pa.senderUid);
            long revGold = rev == null ? 0L : rev.totalGold;
            int revCount = rev == null ? 0 : rev.count;
            String sev = classifyGiftPairSeverity(pa.count, pa.totalGold, revGold, sameIp);
            if ("high".equals(sev)) highAlerts++;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("senderUid", pa.senderUid);
            m.put("senderNick", nickOf(sp));
            m.put("receiverUid", pa.receiverUid);
            m.put("receiverNick", nickOf(rp));
            m.put("txCount", pa.count);
            m.put("totalGold", pa.totalGold);
            m.put("reverseCount", revCount);
            m.put("reverseGold", revGold);
            m.put("bidirectional", revGold > 0L);
            m.put("sameIp", sameIp);
            m.put("sharedIp", sameIp ? sIp : "");
            m.put("lastAt", pa.lastAt == null ? "" : pa.lastAt.toString().replace('T', ' '));
            m.put("severity", sev);
            giftPairRows.add(m);
        }

        List<Map<String, Object>> giftHubRows = new ArrayList<>();
        for (var h : rawHubs) {
            long uid = asLong(h.get("uid"));
            Map<String, Object> p = playerByUid.get(uid);
            int peers = (int) asLong(h.get("peerCount"));
            long gold = asLong(h.get("totalGold"));
            String sev = (peers >= 6 || gold >= 100_000L) ? "high" : "medium";
            if ("high".equals(sev)) highAlerts++;
            Map<String, Object> m = new LinkedHashMap<>(h);
            m.put("nickName", nickOf(p));
            m.put("state", p == null ? "1" : Objects.toString(p.get("state"), "1"));
            m.put("lastIp", ipOf(p));
            m.put("severity", sev);
            giftHubRows.add(m);
        }

        List<Map<String, Object>> vaultRows = new ArrayList<>();
        for (var v : rawVaultClearings) {
            long opUid = asLong(v.get("operator_uid"));
            long tgtUid = asLong(v.get("target_uid"));
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("clubId", asLong(v.get("club_id")));
            m.put("clubName", Objects.toString(v.get("club_name"), ""));
            m.put("operatorUid", opUid);
            m.put("operatorNick", nickOf(playerByUid.get(opUid)));
            m.put("targetUid", tgtUid);
            m.put("targetNick", nickOf(playerByUid.get(tgtUid)));
            m.put("clearCount", asLong(v.get("clear_count")));
            m.put("totalAmount", asLong(v.get("total_amount")));
            m.put("lastAt", v.get("last_at") == null ? "" : v.get("last_at").toString().replace('T', ' '));
            vaultRows.add(m);
        }

        Map<String, Object> douniuSide = new LinkedHashMap<>();
        douniuSide.put("roundCount", asLong(side.get("round_count")));
        douniuSide.put("netDelta", asLong(side.get("net_delta")));
        douniuSide.put("worstSingleLoss", asLong(side.get("worst_single_loss")));
        douniuSide.put("bestSingleWin", asLong(side.get("best_single_win")));

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("highAlerts", highAlerts);
        summary.put("analyzedHundredRounds", rounds.size());
        summary.put("hundredSystemNet", hundredSystemNet);
        summary.put("collusionPairs", collusionRows.size());
        summary.put("giftSuspiciousPairs", giftPairRows.size());
        summary.put("giftStarHubs", giftHubRows.size());
        summary.put("clubVaultClearings", vaultRows.size());
        summary.put("hundredTruncated", hundredTruncated);
        summary.put("giftTruncated", giftTruncated);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("windowHours", windowHours);
        out.put("since", sinceLocal.toString().replace('T', ' '));
        out.put("summary", summary);
        out.put("topWinners", topWinners);
        out.put("topLosers", topLosers);
        out.put("collusionPairs", collusionRows);
        out.put("giftPairs", giftPairRows);
        out.put("giftHubs", giftHubRows);
        out.put("douniuSide", douniuSide);
        out.put("clubVaultClearings", vaultRows);
        return out;
    }

    void writeCsv(OutputStream out, String section, Map<String, Object> data) throws IOException {
        switch (section) {
            case "collusionPairs" -> {
                CsvExport.writeRow(out, "真人庄家UID", "庄家昵称", "受益闲家UID", "闲家昵称", "同局次数", "定向流入筹码", "庄家同局总亏", "是否同IP", "风险等级");
                for (var r : listOf(data, "collusionPairs")) {
                    CsvExport.writeRow(out, r.get("bankerUid"), r.get("bankerNick"), r.get("bettorUid"), r.get("bettorNick"),
                            r.get("sharedRounds"), r.get("transferredChips"), r.get("bankerTotalLoss"),
                            Boolean.TRUE.equals(r.get("sameIp")) ? "同IP(" + r.get("sharedIp") + ")" : "否", r.get("severity"));
                }
            }
            case "giftPairs" -> {
                CsvExport.writeRow(out, "转出UID", "转出昵称", "接收UID", "接收昵称", "转赠笔数", "累计转出金币", "反向笔数", "反向金币", "是否同IP", "最近时间", "风险等级");
                for (var r : listOf(data, "giftPairs")) {
                    CsvExport.writeRow(out, r.get("senderUid"), r.get("senderNick"), r.get("receiverUid"), r.get("receiverNick"),
                            r.get("txCount"), r.get("totalGold"), r.get("reverseCount"), r.get("reverseGold"),
                            Boolean.TRUE.equals(r.get("sameIp")) ? "同IP(" + r.get("sharedIp") + ")" : "否", r.get("lastAt"), r.get("severity"));
                }
            }
            case "giftHubs" -> {
                CsvExport.writeRow(out, "类型", "玩家UID", "昵称", "账号状态", "关联对手人数", "总笔数", "累计金币", "最近IP", "风险等级");
                for (var r : listOf(data, "giftHubs")) {
                    CsvExport.writeRow(out, r.get("label"), r.get("uid"), r.get("nickName"), r.get("state"),
                            r.get("peerCount"), r.get("txCount"), r.get("totalGold"), r.get("lastIp"), r.get("severity"));
                }
            }
            case "clubVault" -> {
                CsvExport.writeRow(out, "俱乐部ID", "俱乐部名称", "操作人UID", "操作人昵称", "目标成员UID", "目标昵称", "清分次数", "清分总额", "最近时间");
                for (var r : listOf(data, "clubVaultClearings")) {
                    CsvExport.writeRow(out, r.get("clubId"), r.get("clubName"), r.get("operatorUid"), r.get("operatorNick"),
                            r.get("targetUid"), r.get("targetNick"), r.get("clearCount"), r.get("totalAmount"), r.get("lastAt"));
                }
            }
            default -> {
                CsvExport.writeRow(out, "榜单", "玩家UID", "昵称", "状态", "参与局数", "胜局数", "胜率(%)", "净盈亏筹码", "最大单局赢", "最大单局亏", "上庄局数", "最近IP", "风险等级");
                for (var r : listOf(data, "topWinners")) {
                    CsvExport.writeRow(out, "大额赢家", r.get("uid"), r.get("nickName"), r.get("state"),
                            r.get("rounds"), r.get("wins"), r.get("winRatePct"), r.get("netChips"),
                            r.get("maxSingleWin"), r.get("worstSingleLoss"), r.get("bankerRounds"), r.get("lastIp"), r.get("severity"));
                }
                for (var r : listOf(data, "topLosers")) {
                    CsvExport.writeRow(out, "大额输家", r.get("uid"), r.get("nickName"), r.get("state"),
                            r.get("rounds"), r.get("wins"), r.get("winRatePct"), r.get("netChips"),
                            r.get("maxSingleWin"), r.get("worstSingleLoss"), r.get("bankerRounds"), r.get("lastIp"), r.get("severity"));
                }
            }
        }
    }

    private static Map<String, Object> buildPnlRow(String side, long uid, PlayerPnlAcc acc, Map<String, Object> p) {
        double winRate = acc.rounds > 0 ? BigDecimal.valueOf(acc.wins * 100.0 / acc.rounds).setScale(1, RoundingMode.HALF_UP).doubleValue() : 0.0;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("side", side);
        m.put("uid", uid);
        m.put("nickName", nickOf(p));
        m.put("state", p == null ? "1" : Objects.toString(p.get("state"), "1"));
        m.put("agentId", p == null ? 0L : asLong(p.get("agent_id")));
        m.put("lastIp", ipOf(p));
        m.put("rounds", acc.rounds);
        m.put("wins", acc.wins);
        m.put("winRatePct", winRate);
        m.put("netChips", acc.netChips);
        m.put("maxSingleWin", acc.maxSingleWin);
        m.put("worstSingleLoss", acc.worstSingleLoss);
        m.put("bankerRounds", acc.bankerRounds);
        m.put("severity", "winner".equals(side) ? classifyPnlSeverity(acc.rounds, winRate, acc.netChips) : "low");
        return m;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> listOf(Map<String, Object> data, String key) {
        Object v = data.get(key);
        return v instanceof List<?> l ? (List<Map<String, Object>>) l : List.of();
    }

    private static String nickOf(Map<String, Object> p) { return p == null ? "" : Objects.toString(p.get("nick_name"), ""); }
    private static String ipOf(Map<String, Object> p) { return p == null ? "" : Objects.toString(p.get("last_ip"), ""); }
    private static LocalDateTime toLocalDateTime(Object v) {
        if (v instanceof LocalDateTime dt) return dt;
        if (v instanceof Timestamp ts) return ts.toLocalDateTime();
        if (v instanceof String s && !s.isBlank()) {
            try {
                return LocalDateTime.parse(s.strip().replace(' ', 'T'));
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    private static long asLong(Object v) { return v instanceof Number n ? n.longValue() : 0L; }
    private static <T> List<T> safeList(List<T> l) { return l == null ? List.of() : l; }
    private static Map<String, Object> safeMap(Map<String, Object> m) { return m == null ? Map.of() : m; }
}
