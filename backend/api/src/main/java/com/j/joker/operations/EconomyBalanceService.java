package com.j.joker.operations;

import static com.j.joker.operations.AgentDailyReports.BUSINESS_ZONE;
import static org.springframework.http.HttpStatus.BAD_REQUEST;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.j.joker.mapper.EconomyBalanceMapper;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * 全服虚拟经济资产负债与房卡/金币/筹码产消监控服务（纯零新表，严格限定 ledger 权限调用）。
 */
@Component
class EconomyBalanceService {
    static final long SYSTEM_BANKER_UID = 999_999_999L;
    private static final Set<Integer> ALLOWED_DAYS = Set.of(1, 7, 30);
    private static final Set<String> ALLOWED_WHALE_KINDS = Set.of("gold", "cards", "chips", "vault");
    private static final Set<String> ALLOWED_SECTIONS = Set.of("flows", "whales");
    private static final long STOCK_CACHE_TTL_MS = 60_000L;
    private static final int HUNDRED_RECEIPT_CAP = 10_000;

    private final EconomyBalanceMapper mapper;
    private final ObjectMapper json;

    private volatile StockCache cachedStock;

    private record StockCache(long capturedAtMs, Map<String, Object> stock, Map<String, List<Map<String, Object>>> whalesByKind) {}

    EconomyBalanceService(EconomyBalanceMapper mapper, ObjectMapper json) {
        this.mapper = mapper;
        this.json = json;
    }

    static String validateParams(int days, String whaleKind) {
        if (!ALLOWED_DAYS.contains(days)) {
            throw new ResponseStatusException(BAD_REQUEST, "产消统计窗口仅支持 1、7 或 30 天");
        }
        String wk = (whaleKind == null || whaleKind.isBlank()) ? "gold" : whaleKind.strip();
        if (!ALLOWED_WHALE_KINDS.contains(wk)) {
            throw new ResponseStatusException(BAD_REQUEST, "大户排行口径仅支持 gold/cards/chips/vault");
        }
        return wk;
    }

    static void validateCsvSection(String section) {
        if (section == null || !ALLOWED_SECTIONS.contains(section)) {
            throw new ResponseStatusException(BAD_REQUEST, "导出分区仅支持 flows 或 whales");
        }
    }

    static String shardColumnForWhaleKind(String whaleKind) {
        return switch (whaleKind) {
            case "gold" -> "money";
            case "vault" -> "money_repository";
            case "chips" -> "chip";
            default -> throw new ResponseStatusException(BAD_REQUEST, "不支持的分片资产列: " + whaleKind);
        };
    }

    static double computeConcentrationPct(long topSum, long totalSupply) {
        if (totalSupply <= 0L || topSum <= 0L) return 0.0;
        double pct = Math.min(100.0, topSum * 100.0 / totalSupply);
        return BigDecimal.valueOf(pct).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }

    Map<String, Object> snapshot(int days, String whaleKind, boolean refresh) {
        String safeKind = validateParams(days, whaleKind);
        StockCache stockSnap = getOrLoadStock(refresh);

        LocalDate today = LocalDate.now(BUSINESS_ZONE);
        LocalDate fromDay = today.minusDays(days - 1L);
        LocalDate untilDay = today.plusDays(1L);
        long fromSec = AgentDailyReports.start(fromDay);
        long untilSec = AgentDailyReports.start(untilDay);
        LocalDateTime sinceLocal = fromDay.atStartOfDay();
        LocalDateTime untilLocal = untilDay.atStartOfDay();
        long fromMs = fromSec * 1000L;
        long untilMs = untilSec * 1000L;

        // 1. 充值铸币（按 good_type 拆分房卡与金币）
        long rechargeCards = 0L, rechargeCardOrders = 0L;
        long rechargeGold = 0L, rechargeGoldOrders = 0L;
        BigDecimal rechargeCardYuan = BigDecimal.ZERO, rechargeGoldYuan = BigDecimal.ZERO;
        for (var r : safeList(mapper.paidOrderInflows(fromSec, untilSec))) {
            int gt = (int) asLong(r.get("good_type"));
            long units = asLong(r.get("minted_units"));
            long cnt = asLong(r.get("order_count"));
            BigDecimal yuan = asMoney(r.get("paid_yuan"));
            if (gt == 1) {
                rechargeGold += units;
                rechargeGoldOrders += cnt;
                rechargeGoldYuan = rechargeGoldYuan.add(yuan);
            } else {
                rechargeCards += units;
                rechargeCardOrders += cnt;
                rechargeCardYuan = rechargeCardYuan.add(yuan);
            }
        }

        // 2. 后台手工派卡（区分 direct/stock 增发 vs agent 库存划转，按 epoch 秒对齐 UTC TIMESTAMP）
        long opsDirectCards = 0L, opsStockCards = 0L, opsAgentTransferCards = 0L;
        for (var r : safeList(mapper.manualCardDispatches(fromSec, untilSec))) {
            String k = Objects.toString(r.get("kind"), "direct");
            long c = asLong(r.get("total_cards"));
            if ("stock".equals(k)) opsStockCards += c;
            else if ("agent".equals(k)) opsAgentTransferCards += c;
            else opsDirectCards += c;
        }

        // 3. 代理分佣兑卡 + 分享福利 + 开桌消耗
        Map<String, Object> agentEx = safeMap(mapper.agentStockExchanges(sinceLocal, untilLocal));
        long agentExchangeCards = asLong(agentEx.get("total_cards"));
        long agentExchangeCents = asLong(agentEx.get("total_cents"));

        Map<String, Object> shareGifts = safeMap(mapper.shareGiftInflows(sinceLocal, untilLocal));
        long welfareCards = asLong(shareGifts.get("cards_granted"));
        long welfareGold = asLong(shareGifts.get("gold_granted"));

        Map<String, Object> cardBurnRow = safeMap(mapper.roomCardBurn(sinceLocal, untilLocal));
        long roomCardBurned = asLong(cardBurnRow.get("burned_cards"));
        long billedRooms = asLong(cardBurnRow.get("room_count"));

        long totalCardMinted = rechargeCards + opsDirectCards + opsStockCards + agentExchangeCards + welfareCards;
        long netCardDelta = totalCardMinted - roomCardBurned;

        // 4. 金币/筹码产消、俱乐部抽水与系统庄损益（DATETIME 列走 LocalDateTime，TIMESTAMP 列走 epoch 秒）
        Map<String, Object> chipBuy = safeMap(mapper.chipPurchaseFlows(sinceLocal, untilLocal));
        long chipPurchaseFeeGold = asLong(chipBuy.get("fee_gold_sink"));
        long chipPurchaseRebateGold = asLong(chipBuy.get("owner_rebate_gold"));
        long chipBoughtRebate = asLong(chipBuy.get("chips_bought"));

        Map<String, Object> chipRedeem = safeMap(mapper.chipRedemptionFlows(sinceLocal, untilLocal));
        long chipRedeemed = asLong(chipRedeem.get("chips_redeemed"));
        long chipRedeemGold = asLong(chipRedeem.get("gold_credited"));

        Long minActId = mapper.minDouniuActivityIdSince(sinceLocal.minusDays(2));
        long clubFeeSink = 0L, clubFeeRounds = 0L;
        if (minActId != null && minActId > 0L) {
            Map<String, Object> feeRow = safeMap(mapper.douniuClubFeeSink(minActId, fromSec, untilSec));
            clubFeeSink = asLong(feeRow.get("total_fee"));
            clubFeeRounds = asLong(feeRow.get("bill_rounds"));
        }

        Map<String, Object> sideRow = safeMap(mapper.douniuSystemSidePnl(fromSec, untilSec));
        long douniuSideRounds = asLong(sideRow.get("round_count"));
        long douniuSideSystemPnl = asLong(sideRow.get("net_delta"));

        List<String> receipts = safeList(mapper.listHundredReceipts(fromMs, untilMs, HUNDRED_RECEIPT_CAP));
        boolean hundredTruncated = receipts.size() >= HUNDRED_RECEIPT_CAP;
        long hundredSystemPnl = 0L;
        int hundredSystemRounds = 0;
        for (String raw : receipts) {
            if (raw == null || raw.isBlank()) continue;
            try {
                JsonNode arr = json.readTree(raw);
                if (!arr.isArray()) continue;
                for (JsonNode item : arr) {
                    if (item.path("uid").asLong(0L) == SYSTEM_BANKER_UID) {
                        hundredSystemPnl += item.path("turnBlc").asLong(0L);
                        hundredSystemRounds++;
                        break;
                    }
                }
            } catch (Exception ignored) {
            }
        }

        Map<String, Object> p2p = safeMap(mapper.p2pGoldTransferVolume(sinceLocal, untilLocal));
        long safeDeposit = 0L, safeWithdraw = 0L, safeOwnerClaim = 0L;
        for (var r : safeList(mapper.safeboxFlows(sinceLocal, untilLocal))) {
            int t = (int) asLong(r.get("type"));
            long amt = asLong(r.get("total_gold"));
            if (t == 0) safeDeposit += amt;
            else if (t == 1) safeWithdraw += amt;
            else if (t == 3) safeOwnerClaim += amt;
        }

        long totalGoldMinted = rechargeGold + welfareGold + chipPurchaseRebateGold;
        long totalGoldSunk = chipPurchaseFeeGold + clubFeeSink;
        long netSystemHousePnl = hundredSystemPnl + douniuSideSystemPnl;

        List<Map<String, Object>> flowLedger = new ArrayList<>();
        flowLedger.add(flowRow("房卡增发", "玩家商城充值", "mint", "房卡", rechargeCards, "实收 " + rechargeCardYuan.toPlainString() + " 元 / " + rechargeCardOrders + " 单"));
        flowLedger.add(flowRow("房卡增发", "后台直派玩家", "mint", "房卡", opsDirectCards, "joker_ops_card_issue (direct)"));
        flowLedger.add(flowRow("房卡增发", "后台充代理库存", "mint", "房卡", opsStockCards, "joker_ops_card_issue (stock)"));
        flowLedger.add(flowRow("房卡增发", "代理分佣兑卡", "mint", "房卡", agentExchangeCards, "折合分佣 " + BigDecimal.valueOf(agentExchangeCents, 2).toPlainString() + " 元"));
        flowLedger.add(flowRow("房卡增发", "分享与福利赠送", "mint", "房卡", welfareCards, "t_player_sharegift_record"));
        flowLedger.add(flowRow("房卡消耗", "302 房卡开桌扣卡", "sink", "房卡", -roomCardBurned, "已扣卡房间 " + billedRooms + " 间"));
        flowLedger.add(flowRow("内部划转", "代理库存发卡给玩家", "transfer", "房卡", opsAgentTransferCards, "不重复计入总增发"));
        flowLedger.add(flowRow("金币增发", "玩家充值金币/钻石", "mint", "金币", rechargeGold, "实收 " + rechargeGoldYuan.toPlainString() + " 元 / " + rechargeGoldOrders + " 单"));
        flowLedger.add(flowRow("金币增发", "分享与福利赠金", "mint", "金币", welfareGold, "t_player_sharegift_record"));
        flowLedger.add(flowRow("金币增发", "房主买筹码返利", "mint", "金币", chipPurchaseRebateGold, "关联买筹码 " + chipBoughtRebate));
        flowLedger.add(flowRow("金币回收", "买筹码服务费沉淀", "sink", "金币", -chipPurchaseFeeGold, "含房主返利口径统计"));
        flowLedger.add(flowRow("筹码回收", "牛牛俱乐部对局抽水", "sink", "筹码", -clubFeeSink, "计费局数 " + clubFeeRounds + " 局"));
        flowLedger.add(flowRow("系统庄损益", "百人场系统庄净盈亏", "house", "筹码", hundredSystemPnl, "参与局数 " + hundredSystemRounds + (hundredTruncated ? "（已截断前10000局）" : "")));
        flowLedger.add(flowRow("系统庄损益", "牛牛系统外围净盈亏", "house", "筹码", douniuSideSystemPnl, "结算局数 " + douniuSideRounds + " 局"));
        flowLedger.add(flowRow("流通兑换", "筹码兑回钱包金币", "transfer", "筹码→金币", chipRedeemed, "入账金币 " + chipRedeemGold));
        flowLedger.add(flowRow("流通互转", "玩家 P2P 金币转赠", "transfer", "金币", asLong(p2p.get("total_gold")),
                asLong(p2p.get("transfer_count")) + " 笔 · " + asLong(p2p.get("unique_senders")) + " 人转出"));
        flowLedger.add(flowRow("保险箱流水", "存入 / 取出 / 提收益", "transfer", "金币", safeDeposit,
                "取出 " + safeWithdraw + " · 提取收益 " + safeOwnerClaim));

        List<Map<String, Object>> whales = stockSnap.whalesByKind().getOrDefault(safeKind, List.of());
        long supplyBase = switch (safeKind) {
            case "cards" -> asLong(stockSnap.stock().get("playerCards"));
            case "chips" -> asLong(stockSnap.stock().get("tableChips"));
            case "vault" -> asLong(stockSnap.stock().get("vaultGold"));
            default -> asLong(stockSnap.stock().get("walletGold"));
        };
        long topWhaleSum = 0L;
        for (var w : whales) topWhaleSum += asLong(w.get("amount"));
        double top20ConcentrationPct = computeConcentrationPct(topWhaleSum, supplyBase);

        List<Map<String, Object>> alerts = new ArrayList<>();
        if (top20ConcentrationPct >= 50.0 && supplyBase > 0L) {
            alerts.add(Map.of("severity", "high", "title", "大户资产集中度偏高",
                    "detail", "前 20 名玩家持有全服 " + top20ConcentrationPct + "% 的" + whaleLabel(safeKind) + "，建议排查异常刷分或集中归集账号。"));
        }
        if (netSystemHousePnl < 0L) {
            alerts.add(Map.of("severity", "high", "title", "窗口内系统庄呈净亏损",
                    "detail", "百人场与牛牛外围系统账户合计净盈亏 " + netSystemHousePnl + "，建议结合「牌局盈亏与洗分」复核大额赢家。"));
        }
        if (totalCardMinted > 0L && roomCardBurned > 0L && totalCardMinted > roomCardBurned * 3L) {
            alerts.add(Map.of("severity", "medium", "title", "房卡增发远超消耗（通胀提示）",
                    "detail", "窗口内新增房卡 " + totalCardMinted + " 张，开桌消耗 " + roomCardBurned + " 张，净增 " + netCardDelta + " 张。"));
        }

        Map<String, Object> flows = new LinkedHashMap<>();
        flows.put("totalCardMinted", totalCardMinted);
        flows.put("roomCardBurned", roomCardBurned);
        flows.put("netCardDelta", netCardDelta);
        flows.put("rechargeCards", rechargeCards);
        flows.put("opsDirectCards", opsDirectCards);
        flows.put("opsStockCards", opsStockCards);
        flows.put("agentExchangeCards", agentExchangeCards);
        flows.put("totalGoldMinted", totalGoldMinted);
        flows.put("totalGoldSunk", totalGoldSunk);
        flows.put("clubFeeSink", clubFeeSink);
        flows.put("hundredSystemPnl", hundredSystemPnl);
        flows.put("douniuSideSystemPnl", douniuSideSystemPnl);
        flows.put("netSystemHousePnl", netSystemHousePnl);
        flows.put("p2pGoldVolume", asLong(p2p.get("total_gold")));
        flows.put("p2pTransferCount", asLong(p2p.get("transfer_count")));
        flows.put("hundredTruncated", hundredTruncated);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("days", days);
        out.put("fromDay", fromDay.toString());
        out.put("toDay", today.toString());
        out.put("whaleKind", safeKind);
        out.put("stockCapturedAt", Instant.ofEpochMilli(stockSnap.capturedAtMs()).atZone(BUSINESS_ZONE).toLocalDateTime().toString().replace('T', ' '));
        out.put("stock", stockSnap.stock());
        out.put("flows", flows);
        out.put("flowLedger", flowLedger);
        out.put("whales", whales);
        out.put("top20ConcentrationPct", top20ConcentrationPct);
        out.put("alerts", alerts);
        return out;
    }

    void writeCsv(OutputStream out, String section, Map<String, Object> data) throws IOException {
        if ("whales".equals(section)) {
            CsvExport.writeRow(out, "排名", "玩家UID", "昵称", "账号状态", "所属代理ID", "排行口径", "持有数额", "占比(%)", "钱包金币", "保险箱金币", "筹码", "房卡");
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> whales = (List<Map<String, Object>>) data.getOrDefault("whales", List.of());
            String label = whaleLabel(Objects.toString(data.get("whaleKind"), "gold"));
            int rank = 1;
            for (var w : whales) {
                CsvExport.writeRow(out, rank++, w.get("uid"), w.get("nickName"),
                        "0".equals(Objects.toString(w.get("state"), "1")) ? "已封禁" : "正常",
                        w.get("agentId"), label, w.get("amount"), w.get("sharePct"),
                        w.get("walletGold"), w.get("vaultGold"), w.get("tableChips"), w.get("cardCount"));
            }
        } else {
            CsvExport.writeRow(out, "大类", "科目", "方向", "币种", "数额", "说明");
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> ledger = (List<Map<String, Object>>) data.getOrDefault("flowLedger", List.of());
            for (var r : ledger) {
                CsvExport.writeRow(out, r.get("category"), r.get("item"), r.get("direction"),
                        r.get("currency"), r.get("amount"), r.get("note"));
            }
        }
    }

    private StockCache getOrLoadStock(boolean refresh) {
        long now = System.currentTimeMillis();
        StockCache snap = cachedStock;
        if (!refresh && snap != null && (now - snap.capturedAtMs()) < STOCK_CACHE_TTL_MS) {
            return snap;
        }
        synchronized (this) {
            snap = cachedStock;
            if (!refresh && snap != null && (now - snap.capturedAtMs()) < STOCK_CACHE_TTL_MS) {
                return snap;
            }
            Map<String, Object> pCard = safeMap(mapper.playerCardStock());
            Map<String, Object> aCard = safeMap(mapper.agentCardStock());
            Map<String, Object> pts = safeMap(mapper.mallPointStock());

            long walletGold = 0L, vaultGold = 0L, tableChips = 0L, shardAccounts = 0L;
            List<Map<String, Object>> candGold = new ArrayList<>();
            List<Map<String, Object>> candVault = new ArrayList<>();
            List<Map<String, Object>> candChips = new ArrayList<>();
            for (int shard = 0; shard < 10; shard++) {
                Map<String, Object> st = safeMap(mapper.shardBalanceStock(shard));
                walletGold += asLong(st.get("wallet_gold"));
                vaultGold += asLong(st.get("vault_gold"));
                tableChips += asLong(st.get("table_chips"));
                shardAccounts += asLong(st.get("account_count"));
                candGold.addAll(safeList(mapper.topShardWhales(shard, "money", 20)));
                candVault.addAll(safeList(mapper.topShardWhales(shard, "money_repository", 20)));
                candChips.addAll(safeList(mapper.topShardWhales(shard, "chip", 20)));
            }
            List<Map<String, Object>> rawCardWhales = safeList(mapper.topCardWhales(20));

            // 汇总所有大户候选 UID，批量反查 t_user 剔除机器人并补齐昵称/代理/房卡
            Set<Long> allUids = new LinkedHashSet<>();
            for (var list : List.of(candGold, candVault, candChips, rawCardWhales)) {
                for (var r : list) {
                    long u = asLong(r.get("uid"));
                    if (u > 0L) allUids.add(u);
                }
            }
            Map<Long, Map<String, Object>> userByUid = new HashMap<>();
            if (!allUids.isEmpty()) {
                List<Long> idList = new ArrayList<>(allUids);
                for (int i = 0; i < idList.size(); i += 200) {
                    for (var u : safeList(mapper.lookupUsersByIds(idList.subList(i, Math.min(i + 200, idList.size()))))) {
                        userByUid.put(asLong(u.get("uid")), u);
                    }
                }
            }

            long playerCards = asLong(pCard.get("total_cards"));
            long agentCards = asLong(aCard.get("total_agent_cards"));
            Map<String, Object> stock = new LinkedHashMap<>();
            stock.put("realUsers", asLong(pCard.get("real_users")));
            stock.put("activeAgents", asLong(aCard.get("active_agents")));
            stock.put("shardAccounts", shardAccounts);
            stock.put("playerCards", playerCards);
            stock.put("agentCards", agentCards);
            stock.put("totalCards", playerCards + agentCards);
            stock.put("walletGold", walletGold);
            stock.put("vaultGold", vaultGold);
            stock.put("totalGold", walletGold + vaultGold);
            stock.put("tableChips", tableChips);
            stock.put("mallPoints", asLong(pts.get("total_points")));
            stock.put("giftGoldPool", asLong(pCard.get("total_gift_gold")));

            Map<String, List<Map<String, Object>>> whales = new HashMap<>();
            whales.put("gold", top20ShardWhales(candGold, userByUid, walletGold));
            whales.put("vault", top20ShardWhales(candVault, userByUid, vaultGold));
            whales.put("chips", top20ShardWhales(candChips, userByUid, tableChips));
            whales.put("cards", formatCardWhales(rawCardWhales, playerCards));

            StockCache fresh = new StockCache(System.currentTimeMillis(), stock, whales);
            cachedStock = fresh;
            return fresh;
        }
    }

    private static List<Map<String, Object>> top20ShardWhales(
            List<Map<String, Object>> candidates,
            Map<Long, Map<String, Object>> userByUid,
            long totalSupply) {
        candidates.sort((a, b) -> Long.compare(asLong(b.get("value_amount")), asLong(a.get("value_amount"))));
        List<Map<String, Object>> out = new ArrayList<>(20);
        for (var r : candidates) {
            long uid = asLong(r.get("uid"));
            Map<String, Object> u = userByUid.get(uid);
            if (u != null && asLong(u.get("is_robot")) != 0L) continue;
            long val = asLong(r.get("value_amount"));
            if (val <= 0L) continue;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("uid", uid);
            m.put("nickName", u == null ? "" : Objects.toString(u.get("nick_name"), ""));
            m.put("state", u == null ? "1" : Objects.toString(u.get("state"), "1"));
            m.put("agentId", u == null ? 0L : asLong(u.get("agent_id")));
            m.put("amount", val);
            m.put("sharePct", computeConcentrationPct(val, totalSupply));
            m.put("walletGold", asLong(r.get("wallet_gold")));
            m.put("vaultGold", asLong(r.get("vault_gold")));
            m.put("tableChips", asLong(r.get("table_chips")));
            m.put("cardCount", u == null ? 0L : asLong(u.get("card_count")));
            out.add(m);
            if (out.size() >= 20) break;
        }
        return out;
    }

    private static List<Map<String, Object>> formatCardWhales(List<Map<String, Object>> rows, long totalCards) {
        List<Map<String, Object>> out = new ArrayList<>(rows.size());
        for (var r : rows) {
            long val = asLong(r.get("value_amount"));
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("uid", asLong(r.get("uid")));
            m.put("nickName", Objects.toString(r.get("nick_name"), ""));
            m.put("state", Objects.toString(r.get("state"), "1"));
            m.put("agentId", asLong(r.get("agent_id")));
            m.put("amount", val);
            m.put("sharePct", computeConcentrationPct(val, totalCards));
            m.put("walletGold", null);
            m.put("vaultGold", null);
            m.put("tableChips", null);
            m.put("cardCount", val);
            out.add(m);
        }
        return out;
    }

    private static Map<String, Object> flowRow(String category, String item, String direction, String currency, long amount, String note) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("category", category);
        m.put("item", item);
        m.put("direction", direction);
        m.put("currency", currency);
        m.put("amount", amount);
        m.put("note", note);
        return m;
    }

    private static String whaleLabel(String kind) {
        return switch (kind) {
            case "cards" -> "房卡";
            case "chips" -> "筹码";
            case "vault" -> "保险箱金币";
            default -> "钱包金币";
        };
    }

    private static long asLong(Object v) { return v instanceof Number n ? n.longValue() : 0L; }

    private static BigDecimal asMoney(Object v) {
        if (v instanceof BigDecimal bd) return bd.setScale(2, RoundingMode.HALF_UP);
        if (v instanceof Number n) return BigDecimal.valueOf(n.doubleValue()).setScale(2, RoundingMode.HALF_UP);
        return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
    }

    private static <T> List<T> safeList(List<T> l) { return l == null ? List.of() : l; }

    private static Map<String, Object> safeMap(Map<String, Object> m) { return m == null ? Map.of() : m; }
}
