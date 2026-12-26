package com.j.joker.operations;

import static com.j.joker.datasource.FlexStore.field;
import static com.j.joker.datasource.FlexStore.select;
import static com.j.joker.operations.AgentDailyReports.BUSINESS_ZONE;
import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.UNAUTHORIZED;

import com.j.joker.datasource.FlexStore;
import com.j.joker.mapper.AgencyStatementMapper;
import com.j.joker.mapper.FinanceMapper;
import com.mybatisflex.core.row.Row;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * 代理门户自助对账（三级分佣瀑布、单日逐笔下钻与订单归因）及名下沉睡高价值会员召回雷达服务。
 * 全部查询强制绑定当前已认证会话代理 ID，严禁暴露上下级隐私账目、玩家敏感联系/IP 或工单信息。
 */
@Component
class AgencyStatementService {
    static final int MAX_STATEMENT_SPAN_DAYS = 93;
    private static final Set<String> ALLOWED_TIERS = Set.of("all", "L1", "L2", "L3");
    private static final Set<Integer> ALLOWED_INACTIVE_DAYS = Set.of(7, 14, 30);
    private static final Set<Integer> ALLOWED_LOOKBACK_DAYS = Set.of(90, 180, 365);
    private static final long MIN_PAID_CENTS = 100L;
    private static final long MAX_PAID_CENTS = 100_000_000L;
    private static final int CANDIDATE_LIMIT = 500;
    private static final int PAGE_SIZE = 50;
    private static final int EXPORT_LIMIT = 5_000;
    private static final DateTimeFormatter TS_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final AgencyStatementMapper mapper;
    private final FinanceMapper financeMapper;
    private final FlexStore db;

    AgencyStatementService(AgencyStatementMapper mapper, FinanceMapper financeMapper, FlexStore db) {
        this.mapper = mapper;
        this.financeMapper = financeMapper;
        this.db = db;
    }

    static LocalDate[] normalizeDateRange(LocalDate start, LocalDate end) {
        LocalDate today = LocalDate.now(BUSINESS_ZONE);
        LocalDate resolvedEnd = end == null ? today : end;
        LocalDate resolvedStart = start == null ? resolvedEnd.minusDays(29) : start;
        if (resolvedStart.isAfter(resolvedEnd)) {
            throw new ResponseStatusException(BAD_REQUEST, "开始日期不能晚于结束日期");
        }
        long span = ChronoUnit.DAYS.between(resolvedStart, resolvedEnd) + 1L;
        if (span > MAX_STATEMENT_SPAN_DAYS) {
            throw new ResponseStatusException(BAD_REQUEST, "单次对账区间最多支持 93 天");
        }
        return new LocalDate[]{resolvedStart, resolvedEnd};
    }

    static String validateTier(String tier) {
        String safe = (tier == null || tier.isBlank()) ? "all" : tier.strip();
        if (!ALLOWED_TIERS.contains(safe)) {
            throw new ResponseStatusException(BAD_REQUEST, "分润层级仅支持 all/L1/L2/L3");
        }
        return safe;
    }

    static void validateRecallParams(int inactiveDays, long minPaidCents, int lookbackDays, int limit, int maxLimit) {
        if (!ALLOWED_INACTIVE_DAYS.contains(inactiveDays)) {
            throw new ResponseStatusException(BAD_REQUEST, "沉默天数仅支持 7、14 或 30 天");
        }
        if (minPaidCents < MIN_PAID_CENTS || minPaidCents > MAX_PAID_CENTS) {
            throw new ResponseStatusException(BAD_REQUEST, "累计充值门槛须在 1 元至 100 万元之间");
        }
        if (!ALLOWED_LOOKBACK_DAYS.contains(lookbackDays)) {
            throw new ResponseStatusException(BAD_REQUEST, "回溯窗口仅支持 90、180 或 365 天");
        }
        if (limit < 1 || limit > maxLimit) {
            throw new ResponseStatusException(BAD_REQUEST, "返回条数超出允许范围");
        }
    }

    static String tierLabel(String tierCode) {
        return switch (Objects.toString(tierCode, "")) {
            case "L1" -> "直属一级";
            case "L2" -> "二级分润";
            case "L3" -> "三级分润";
            default -> "—";
        };
    }

    /** 代理分佣瀑布对账单与订单归因明细。 */
    Map<String, Object> statement(long agentId, LocalDate start, LocalDate end,
                                  String tier, String key, int page, boolean forExport) {
        LocalDate[] range = normalizeDateRange(start, end);
        String safeTier = validateTier(tier);
        String trimmed = key == null ? "" : key.strip();
        if (trimmed.length() > 64 || page < 0 || page > 10_000) {
            throw new ResponseStatusException(BAD_REQUEST, "对账查询参数无效");
        }

        var agentRows = db.rows(select("ims_tpuser",
                "id", "commission_cardA", "commission_cardB", "commission_cardC", "settled_commission_cents")
                .where(field("id").eq(agentId)).and(field("typeid").eq(0)).and(field("id").gt(1)));
        if (agentRows.isEmpty()) throw new ResponseStatusException(UNAUTHORIZED);
        Row agentRow = agentRows.getFirst();

        long colA = Math.max(0L, agentRow.getLong("commission_cardA", 0L));
        long colB = Math.max(0L, agentRow.getLong("commission_cardB", 0L));
        long colC = Math.max(0L, agentRow.getLong("commission_cardC", 0L));
        long storedColTotal = Math.addExact(Math.addExact(colA, colB), colC);
        long settledOrFrozen = Math.max(0L, agentRow.getLong("settled_commission_cents", 0L));

        // 历史全量三级流水聚合
        long lifeL1 = 0L, lifeL2 = 0L, lifeL3 = 0L;
        for (var r : safeList(mapper.sumTierTotals(agentId, null, null))) {
            String tc = Objects.toString(r.get("tier_code"), "");
            long inc = Math.max(0L, asLong(r.get("income_cents")));
            if ("L1".equals(tc)) lifeL1 = inc;
            else if ("L2".equals(tc)) lifeL2 = inc;
            else if ("L3".equals(tc)) lifeL3 = inc;
        }
        long ledgerTotal = Math.addExact(Math.addExact(lifeL1, lifeL2), lifeL3);
        long effectiveTotal = Math.max(storedColTotal, ledgerTotal);

        // 结算单分类型/状态瀑布拆解
        long approvedWithdrawCents = 0L, approvedExchangeCents = 0L, approvedExchangeCards = 0L;
        long pendingFrozenCents = 0L, rejectedCents = 0L, rejectedCount = 0L;
        for (var r : safeList(mapper.sumSettlementBreakdown(agentId))) {
            String kind = Objects.toString(r.get("settle_kind"), "withdraw");
            String st = Objects.toString(r.get("state"), "");
            long cents = Math.max(0L, asLong(r.get("cents")));
            long cards = Math.max(0L, asLong(r.get("cards")));
            long cnt = Math.max(0L, asLong(r.get("cnt")));
            if ("approved".equals(st)) {
                if ("stock_exchange".equals(kind)) {
                    approvedExchangeCents += cents;
                    approvedExchangeCards += cards;
                } else {
                    approvedWithdrawCents += cents;
                }
            } else if ("pending".equals(st)) {
                pendingFrozenCents += cents;
            } else if ("rejected".equals(st)) {
                rejectedCents += cents;
                rejectedCount += cnt;
            }
        }
        long availableCents = Math.max(0L, effectiveTotal - settledOrFrozen);

        // 选定区间内三级分润汇总
        LocalDateTime fromLocal = range[0].atStartOfDay();
        LocalDateTime untilLocal = range[1].plusDays(1).atStartOfDay();
        long winL1 = 0L, winL2 = 0L, winL3 = 0L, winTx = 0L;
        for (var r : safeList(mapper.sumTierTotals(agentId, fromLocal, untilLocal))) {
            String tc = Objects.toString(r.get("tier_code"), "");
            long inc = Math.max(0L, asLong(r.get("income_cents")));
            long cnt = Math.max(0L, asLong(r.get("tx_count")));
            winTx += cnt;
            if ("L1".equals(tc)) winL1 = inc;
            else if ("L2".equals(tc)) winL2 = inc;
            else if ("L3".equals(tc)) winL3 = inc;
        }
        long winTotal = Math.addExact(Math.addExact(winL1, winL2), winL3);

        // 支持数字键（返利单号/玩家UID/订单ID）或精确商户单号（含全数字商户单号，走 idx_order_no）
        Long numKey = trimmed.matches("[0-9]{1,18}") ? Long.valueOf(trimmed) : null;
        Long orderIdFilter = null;
        boolean emptyMatch = false;
        if (!trimmed.isEmpty()) {
            var orderMatches = db.rows(select("ims_tporders", "orderid")
                    .where(field("order_no").eq(trimmed)).limit(2));
            if (orderMatches.size() == 1) {
                orderIdFilter = orderMatches.getFirst().getLong("orderid");
            } else if (numKey == null) {
                emptyMatch = true;
            }
        }

        List<Map<String, Object>> rawRows = emptyMatch
                ? List.of()
                : safeList(mapper.listStatementRows(
                        agentId, fromLocal, untilLocal, safeTier, numKey, orderIdFilter,
                        forExport ? 0 : page * PAGE_SIZE,
                        forExport ? EXPORT_LIMIT : PAGE_SIZE + 1));

        boolean hasMore = !forExport && rawRows.size() > PAGE_SIZE;
        List<Map<String, Object>> pageRows = hasMore ? new ArrayList<>(rawRows.subList(0, PAGE_SIZE)) : new ArrayList<>(rawRows);
        enrichStatementRows(pageRows);

        Map<String, Object> waterfall = new LinkedHashMap<>();
        waterfall.put("storedColumnTotalCents", storedColTotal);
        waterfall.put("ledgerL1Cents", lifeL1);
        waterfall.put("ledgerL2Cents", lifeL2);
        waterfall.put("ledgerL3Cents", lifeL3);
        waterfall.put("ledgerTotalCents", ledgerTotal);
        waterfall.put("effectiveTotalCents", effectiveTotal);
        waterfall.put("settledOrFrozenCents", settledOrFrozen);
        waterfall.put("approvedWithdrawCents", approvedWithdrawCents);
        waterfall.put("approvedExchangeCents", approvedExchangeCents);
        waterfall.put("approvedExchangeCards", approvedExchangeCards);
        waterfall.put("pendingFrozenCents", pendingFrozenCents);
        waterfall.put("rejectedCents", rejectedCents);
        waterfall.put("rejectedCount", rejectedCount);
        waterfall.put("availableCommissionCents", availableCents);

        Map<String, Object> windowSummary = new LinkedHashMap<>();
        windowSummary.put("txCount", winTx);
        windowSummary.put("l1Cents", winL1);
        windowSummary.put("l2Cents", winL2);
        windowSummary.put("l3Cents", winL3);
        windowSummary.put("totalCents", winTotal);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("start", range[0].toString());
        out.put("end", range[1].toString());
        out.put("tier", safeTier);
        out.put("key", trimmed);
        out.put("page", page);
        out.put("hasMore", hasMore);
        out.put("waterfall", waterfall);
        out.put("windowSummary", windowSummary);
        out.put("rows", pageRows);
        return out;
    }

    private void enrichStatementRows(List<Map<String, Object>> rows) {
        if (rows.isEmpty()) return;
        Set<Long> uids = new LinkedHashSet<>();
        Set<Long> orderIds = new LinkedHashSet<>();
        for (var r : rows) {
            long uid = asLong(r.get("userid"));
            if (uid > 0L) uids.add(uid);
            long oid = asLong(r.get("joker_order_id"));
            if (oid > 0L) orderIds.add(oid);
        }

        Map<Long, String> nickByUid = new HashMap<>();
        if (!uids.isEmpty()) {
            List<Long> list = new ArrayList<>(uids);
            for (int i = 0; i < list.size(); i += 200) {
                for (var u : db.rows(select("t_user", "userid", "nick_name")
                        .where(field("userid").in(list.subList(i, Math.min(i + 200, list.size())))))) {
                    Long uid = u.getLong("userid");
                    if (uid != null) nickByUid.put(uid, Objects.toString(u.getString("nick_name"), ""));
                }
            }
        }

        Map<Long, Map<String, Object>> orderById = new HashMap<>();
        Set<Long> goodsIds = new LinkedHashSet<>();
        if (!orderIds.isEmpty()) {
            List<Long> list = new ArrayList<>(orderIds);
            for (int i = 0; i < list.size(); i += 200) {
                for (var o : db.list(select("ims_tporders", "orderid", "order_no", "goodsid", "price", "callback_time")
                        .where(field("orderid").in(list.subList(i, Math.min(i + 200, list.size())))))) {
                    long oid = asLong(o.get("orderid"));
                    if (oid > 0L) {
                        orderById.put(oid, o);
                        long gid = asLong(o.get("goodsid"));
                        if (gid > 0L) goodsIds.add(gid);
                    }
                }
            }
        }

        Map<Long, String> goodsNameById = new HashMap<>();
        if (!goodsIds.isEmpty()) {
            List<Long> list = new ArrayList<>(goodsIds);
            for (int i = 0; i < list.size(); i += 200) {
                for (var g : db.rows(select("ims_tpgoods", "goodsid", "goodsname")
                        .where(field("goodsid").in(list.subList(i, Math.min(i + 200, list.size())))))) {
                    Long gid = g.getLong("goodsid");
                    if (gid != null) goodsNameById.put(gid, Objects.toString(g.getString("goodsname"), ""));
                }
            }
        }

        for (var r : rows) {
            long uid = asLong(r.get("userid"));
            long oid = asLong(r.get("joker_order_id"));
            String tierCode = Objects.toString(r.get("tier_code"), "");
            r.put("tier_label", tierLabel(tierCode));
            r.put("nick_name", nickByUid.getOrDefault(uid, ""));
            Map<String, Object> ord = oid > 0L ? orderById.get(oid) : null;
            if (ord != null) {
                r.put("order_no", Objects.toString(ord.get("order_no"), ""));
                long gid = asLong(ord.get("goodsid"));
                r.put("goods_name", gid > 0L ? goodsNameById.getOrDefault(gid, "商品#" + gid) : "");
            } else {
                r.put("order_no", "");
                r.put("goods_name", "");
            }
            // 对齐展示字段：money/income_cents 保持分为单位，并附带元字符串便于直接呈现与导出
            long moneyCents = Math.max(0L, asLong(r.get("money")));
            long incomeCents = Math.max(0L, asLong(r.get("income_cents")));
            r.put("order_yuan", BigDecimal.valueOf(moneyCents, 2).toPlainString());
            r.put("income_yuan", BigDecimal.valueOf(incomeCents, 2).toPlainString());
            if (r.get("create_time") != null) {
                r.put("create_time", r.get("create_time").toString().replace('T', ' '));
            }
        }
    }

    /** 单日营业日报逐笔归因明细（命中 joker_agent_report_detail 主键前缀 (business_day, agent_id)）。 */
    Map<String, Object> dailyDetails(long agentId, LocalDate day, int page) {
        if (day == null || day.getYear() < 1970 || day.getYear() > 9999 || page < 0 || page > 2_000) {
            throw new ResponseStatusException(BAD_REQUEST, "营业日或分页参数无效");
        }
        var rows = db.list(select(AgentDailyReports.DETAIL,
                "business_day", "source_kind", "source_id", "order_no", "player_id",
                "direct_orders", "paid_amount", "commission_cents")
                .where(field("business_day").eq(day))
                .and(field("agent_id").eq(agentId))
                .orderBy(field("source_kind").asc(), field("source_id").desc())
                .limit((long) page * PAGE_SIZE, PAGE_SIZE + 1));
        boolean hasMore = rows.size() > PAGE_SIZE;
        if (hasMore) rows.removeLast();

        Set<Long> uids = new LinkedHashSet<>();
        for (var r : rows) {
            long uid = asLong(r.get("player_id"));
            if (uid > 0L) uids.add(uid);
        }
        Map<Long, String> nicks = new HashMap<>();
        if (!uids.isEmpty()) {
            for (var u : db.rows(select("t_user", "userid", "nick_name").where(field("userid").in(uids)))) {
                Long uid = u.getLong("userid");
                if (uid != null) nicks.put(uid, Objects.toString(u.getString("nick_name"), ""));
            }
        }
        for (var r : rows) {
            long uid = asLong(r.get("player_id"));
            r.put("nick_name", nicks.getOrDefault(uid, ""));
            String sk = Objects.toString(r.get("source_kind"), "");
            r.put("source_label", "order".equals(sk) ? "直属充值订单" : (("receipt".equals(sk) || "rebate".equals(sk)) ? "分润流水" : sk));
            r.put("commission_yuan", BigDecimal.valueOf(asLong(r.get("commission_cents")), 2).toPlainString());
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("day", day.toString());
        out.put("page", page);
        out.put("hasMore", hasMore);
        out.put("rows", rows);
        return out;
    }

    /** 代理名下沉睡高价值会员召回雷达（严格限定 agent_id = myAgentId、正常未封禁、非机器人、零敏感 PII）。 */
    Map<String, Object> memberRecall(long agentId, int inactiveDays, long minPaidCents, int lookbackDays, int limit) {
        validateRecallParams(inactiveDays, minPaidCents, lookbackDays, limit, 500);

        Instant now = Instant.now();
        long untilSec = now.getEpochSecond();
        long lookbackFromSec = now.minus(lookbackDays, ChronoUnit.DAYS).getEpochSecond();
        long cutoffSec = now.minus(inactiveDays, ChronoUnit.DAYS).getEpochSecond();
        LocalDateTime nowLocal = LocalDateTime.ofInstant(now, BUSINESS_ZONE);
        LocalDateTime cutoffLocal = LocalDateTime.ofInstant(Instant.ofEpochSecond(cutoffSec), BUSINESS_ZONE);
        BigDecimal minPaidYuan = BigDecimal.valueOf(minPaidCents, 2);

        List<Map<String, Object>> candidates = safeList(mapper.findAgentSilentMembers(
                agentId, lookbackFromSec, untilSec, cutoffSec, minPaidYuan, CANDIDATE_LIMIT));
        if (candidates.isEmpty()) {
            return buildRecallResponse(inactiveDays, minPaidCents, lookbackDays, List.of());
        }

        List<Long> candidateUids = new ArrayList<>(candidates.size());
        for (var row : candidates) {
            long uid = asLong(row.get("uid"));
            if (uid > 0L) candidateUids.add(uid);
        }
        if (candidateUids.isEmpty()) {
            return buildRecallResponse(inactiveDays, minPaidCents, lookbackDays, List.of());
        }

        // 二次核验归属与账号状态（仅读取安全字段，绝不查询 phone/wechat/IP/open_case）
        Map<Long, Map<String, Object>> userByUid = new HashMap<>();
        for (var u : db.list(select("t_user", "userid", "nick_name", "card_count", "last_login", "create_date", "state", "is_robot", "agent_id")
                .where(field("userid").in(candidateUids)))) {
            long uid = asLong(u.get("userid"));
            if (uid > 0L && asLong(u.get("agent_id")) == agentId
                    && asLong(u.get("is_robot")) != 1L
                    && !"0".equals(Objects.toString(u.get("state"), "1"))) {
                userByUid.put(uid, u);
            }
        }

        Map<Long, LocalDateTime> playerLogonByUid = new HashMap<>();
        for (var p : db.list(select("t_player", "player_id", "LastLogonDate")
                .where(field("player_id").in(candidateUids)))) {
            long uid = asLong(p.get("player_id"));
            LocalDateTime dt = toLocalDateTime(p.get("LastLogonDate"));
            if (uid > 0L && dt != null) playerLogonByUid.put(uid, dt);
        }

        record Prelim(long uid, long orderCount, BigDecimal paidYuan, LocalDateTime lastPaidAt,
                      LocalDateTime lastLoginAt, String nickName, long cardCount) {}
        List<Prelim> remaining = new ArrayList<>();
        List<Long> remainingUids = new ArrayList<>();
        for (var cand : candidates) {
            long uid = asLong(cand.get("uid"));
            Map<String, Object> user = userByUid.get(uid);
            if (user == null) continue;
            LocalDateTime lastPaidAt = Instant.ofEpochSecond(asLong(cand.get("last_paid_sec")))
                    .atZone(BUSINESS_ZONE).toLocalDateTime();
            LocalDateTime lastLoginAt = maxTime(toLocalDateTime(user.get("last_login")), playerLogonByUid.get(uid));
            if (lastLoginAt != null && !lastLoginAt.isBefore(cutoffLocal)) continue;
            BigDecimal paidYuan = toBigDecimal(cand.get("lifetime_paid")).setScale(2, RoundingMode.HALF_UP);
            remaining.add(new Prelim(uid, asLong(cand.get("order_count")), paidYuan, lastPaidAt, lastLoginAt,
                    Objects.toString(user.get("nick_name"), ""), Math.max(0L, asLong(user.get("card_count")))));
            remainingUids.add(uid);
        }
        if (remainingUids.isEmpty()) {
            return buildRecallResponse(inactiveDays, minPaidCents, lookbackDays, List.of());
        }

        // 复用 FinanceMapper 批量补齐百人场、好友桌、牛牛最近对局时间
        Map<Long, LocalDateTime> lastPlayByUid = new HashMap<>();
        for (var row : safeList(financeMapper.findLastHundredPlayByUids(remainingUids))) {
            long uid = asLong(row.get("uid"));
            long closedMs = asLong(row.get("last_closed_ms"));
            if (uid > 0L && closedMs > 0L) {
                lastPlayByUid.merge(uid, Instant.ofEpochMilli(closedMs).atZone(BUSINESS_ZONE).toLocalDateTime(),
                        AgencyStatementService::maxTime);
            }
        }
        for (var row : safeList(financeMapper.findLastFriendPlayByUids(remainingUids))) {
            long uid = asLong(row.get("uid"));
            LocalDateTime utcDt = toLocalDateTime(row.get("last_utc_at"));
            if (uid > 0L && utcDt != null) {
                lastPlayByUid.merge(uid, utcDt.atOffset(ZoneOffset.UTC).atZoneSameInstant(BUSINESS_ZONE).toLocalDateTime(),
                        AgencyStatementService::maxTime);
            }
        }
        Map<Integer, List<Long>> byShard = new HashMap<>();
        for (Long uid : remainingUids) {
            if (uid == null) continue;
            byShard.computeIfAbsent(Math.floorMod(uid, 10), k -> new ArrayList<>()).add(uid);
        }
        for (var entry : byShard.entrySet()) {
            int shard = entry.getKey();
            if (shard < 0 || shard > 9 || entry.getValue().isEmpty()) continue;
            for (var row : safeList(financeMapper.findLastDouniuPlayByShard(shard, entry.getValue()))) {
                long uid = asLong(row.get("uid"));
                LocalDateTime dt = toLocalDateTime(row.get("last_play_at"));
                if (uid > 0L && dt != null) lastPlayByUid.merge(uid, dt, AgencyStatementService::maxTime);
            }
        }

        List<Map<String, Object>> filtered = new ArrayList<>();
        for (var item : remaining) {
            LocalDateTime lastPlayAt = lastPlayByUid.get(item.uid());
            LocalDateTime lastActiveAt = maxTime(maxTime(item.lastPaidAt(), item.lastLoginAt()), lastPlayAt);
            if (lastActiveAt == null || !lastActiveAt.isBefore(cutoffLocal)) continue;
            long silentDays = Math.max(inactiveDays, ChronoUnit.DAYS.between(lastActiveAt, nowLocal));
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("uid", item.uid());
            row.put("nick_name", item.nickName());
            row.put("card_count", item.cardCount());
            row.put("low_cards", item.cardCount() <= 5L);
            row.put("lifetime_paid_yuan", item.paidYuan().toPlainString());
            row.put("lifetime_paid_cents", item.paidYuan().movePointRight(2).longValue());
            row.put("order_count", item.orderCount());
            row.put("last_paid_at", formatTime(item.lastPaidAt()));
            row.put("last_login_at", formatTime(item.lastLoginAt()));
            row.put("last_play_at", formatTime(lastPlayAt));
            row.put("last_active_at", formatTime(lastActiveAt));
            row.put("inactive_days", silentDays);
            row.put("risk_level", VipChurnService.classifyRisk(silentDays, item.paidYuan()));
            filtered.add(row);
        }

        filtered.sort(Comparator
                .comparingLong((Map<String, Object> r) -> asLong(r.get("lifetime_paid_cents"))).reversed()
                .thenComparing(Comparator.comparingLong((Map<String, Object> r) -> asLong(r.get("inactive_days"))).reversed())
                .thenComparingLong(r -> asLong(r.get("uid"))));

        List<Map<String, Object>> finalRows = filtered.size() > limit
                ? new ArrayList<>(filtered.subList(0, limit)) : filtered;
        return buildRecallResponse(inactiveDays, minPaidCents, lookbackDays, finalRows);
    }

    private Map<String, Object> buildRecallResponse(int inactiveDays, long minPaidCents, int lookbackDays,
                                                    List<Map<String, Object>> rows) {
        long highRiskCount = 0L, lowCardCount = 0L, totalPaidCents = 0L;
        for (var r : rows) {
            if ("high".equals(r.get("risk_level"))) highRiskCount++;
            if (Boolean.TRUE.equals(r.get("low_cards"))) lowCardCount++;
            totalPaidCents += asLong(r.get("lifetime_paid_cents"));
        }
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("totalAtRisk", rows.size());
        summary.put("highRiskCount", highRiskCount);
        summary.put("lowCardCount", lowCardCount);
        summary.put("totalPaidAtRiskYuan", BigDecimal.valueOf(totalPaidCents, 2).toPlainString());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("inactiveDays", inactiveDays);
        out.put("minPaidCents", minPaidCents);
        out.put("lookbackDays", lookbackDays);
        out.put("summary", summary);
        out.put("rows", rows);
        return out;
    }

    void writeStatementCsv(OutputStream out, Map<String, Object> data) throws IOException {
        CsvExport.writeRow(out, "返利单号", "结算时间", "分润层级", "充值玩家UID", "玩家昵称",
                "关联商户单号", "购买商品", "订单金额(元)", "本人分佣(元)", "本人分佣(分)");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) data.getOrDefault("rows", List.of());
        for (var r : rows) {
            CsvExport.writeRow(out, r.get("id"), r.get("create_time"), r.get("tier_label"),
                    r.get("userid"), r.get("nick_name"), r.get("order_no"), r.get("goods_name"),
                    r.get("order_yuan"), r.get("income_yuan"), r.get("income_cents"));
        }
    }

    void writeRecallCsv(OutputStream out, Map<String, Object> data) throws IOException {
        CsvExport.writeRow(out, "玩家UID", "玩家昵称", "风险等级", "剩余房卡", "房卡紧缺",
                "历史累计充值(元)", "充值笔数", "沉默天数", "最近活跃时间", "最近充值时间", "最近登录时间", "最近对局时间");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) data.getOrDefault("rows", List.of());
        for (var r : rows) {
            String lvl = switch (Objects.toString(r.get("risk_level"), "")) {
                case "high" -> "高危流失";
                case "warn" -> "中度预警";
                default -> "轻度关注";
            };
            CsvExport.writeRow(out, r.get("uid"), r.get("nick_name"), lvl,
                    r.get("card_count"), Boolean.TRUE.equals(r.get("low_cards")) ? "是(≤5张)" : "否",
                    r.get("lifetime_paid_yuan"), r.get("order_count"), r.get("inactive_days"),
                    r.get("last_active_at"), r.get("last_paid_at"), r.get("last_login_at"), r.get("last_play_at"));
        }
    }

    private static LocalDateTime maxTime(LocalDateTime a, LocalDateTime b) {
        if (a == null) return b;
        if (b == null) return a;
        return a.isAfter(b) ? a : b;
    }

    private static String formatTime(LocalDateTime dt) { return dt == null ? "" : TS_FMT.format(dt); }

    private static LocalDateTime toLocalDateTime(Object v) {
        if (v == null) return null;
        if (v instanceof LocalDateTime ldt) return ldt;
        if (v instanceof Timestamp ts) return ts.toLocalDateTime();
        if (v instanceof Date d) return Instant.ofEpochMilli(d.getTime()).atZone(BUSINESS_ZONE).toLocalDateTime();
        String s = v.toString().strip();
        if (s.isEmpty()) return null;
        try {
            return LocalDateTime.parse(s.replace('T', ' ').substring(0, Math.min(19, s.length())), TS_FMT);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static long asLong(Object v) {
        if (v instanceof Number n) return n.longValue();
        if (v == null) return 0L;
        try { return Long.parseLong(v.toString().strip()); } catch (NumberFormatException ignored) { return 0L; }
    }

    private static BigDecimal toBigDecimal(Object v) {
        if (v instanceof BigDecimal bd) return bd;
        if (v instanceof Number n) return BigDecimal.valueOf(n.doubleValue());
        return BigDecimal.ZERO;
    }

    private static <T> List<T> safeList(List<T> l) { return l == null ? List.of() : l; }
}
