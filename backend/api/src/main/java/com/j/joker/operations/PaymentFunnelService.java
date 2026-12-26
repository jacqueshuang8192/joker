package com.j.joker.operations;

import static com.j.joker.operations.AgentDailyReports.BUSINESS_ZONE;
import static org.springframework.http.HttpStatus.BAD_REQUEST;

import com.j.joker.mapper.FinanceMapper;
import com.j.joker.mapper.LiveRoomMonitorMapper;
import com.j.joker.service.charge.PaymentChannels;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * 支付转化漏斗、渠道成功率与疑似掉单诊断服务（纯零新表，基于 idx_tporders_status_create_at 双分支索引窗口聚合）。
 * 严格限定 orders/ledger 财务及订单权限调用，绝不向 support 岗位暴露。
 */
@Component
class PaymentFunnelService {
    private static final Set<Integer> ALLOWED_DAYS = Set.of(1, 7, 14, 30);
    private static final Set<Integer> ALLOWED_STALE_MINUTES = Set.of(15, 30, 60);
    private static final Set<String> ALLOWED_SECTIONS = Set.of("channels", "products", "stale", "payers");
    private static final DateTimeFormatter TS_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final FinanceMapper financeMapper;
    @Autowired(required = false)
    private LiveRoomMonitorMapper userMapper;

    PaymentFunnelService(FinanceMapper financeMapper) {
        this.financeMapper = financeMapper;
    }

    static String validateParams(int days, String channel, int staleMinutes) {
        if (!ALLOWED_DAYS.contains(days)) {
            throw new ResponseStatusException(BAD_REQUEST, "统计窗口仅支持 1、7、14 或 30 天");
        }
        if (!ALLOWED_STALE_MINUTES.contains(staleMinutes)) {
            throw new ResponseStatusException(BAD_REQUEST, "掉单超时阈值仅支持 15、30 或 60 分钟");
        }
        String ch = channel == null ? "" : channel.strip();
        if (!ch.isEmpty() && !"unassigned".equals(ch) && !PaymentChannels.supports(ch)) {
            throw new ResponseStatusException(BAD_REQUEST, "不支持的支付渠道筛选条件");
        }
        return ch;
    }

    static void validateCsvSection(String section) {
        if (section == null || !ALLOWED_SECTIONS.contains(section)) {
            throw new ResponseStatusException(BAD_REQUEST, "导出分区仅支持 channels/products/stale/payers");
        }
    }

    static double computeRatePct(long num, long denom) {
        if (denom <= 0L || num <= 0L) return 0.0;
        return BigDecimal.valueOf(num * 100.0 / denom).setScale(1, RoundingMode.HALF_UP).doubleValue();
    }

    /** 通道健康度分级：>=5单全零到账触发 critical，>=10单且成功率 <50% 触发 degraded，其余 healthy。 */
    static String classifyChannelHealth(long totalOrders, long paidOrders) {
        if (totalOrders >= 5L && paidOrders == 0L) return "critical";
        if (totalOrders >= 10L && (paidOrders * 100.0 / totalOrders) < 50.0) return "degraded";
        return "healthy";
    }

    Map<String, Object> analyze(int days, String channel, boolean excludeManual, int staleMinutes, boolean canViewTickets) {
        String safeChannel = validateParams(days, channel, staleMinutes);
        LocalDate today = LocalDate.now(BUSINESS_ZONE);
        LocalDate fromDay = today.minusDays(days - 1L);
        LocalDate untilDay = today.plusDays(1L);
        long fromSec = AgentDailyReports.start(fromDay);
        long untilSec = AgentDailyReports.start(untilDay);
        long nowSec = Instant.now().getEpochSecond();
        long staleCutoffSec = nowSec - staleMinutes * 60L;

        Map<String, Object> tot = Objects.requireNonNullElse(
                financeMapper.paymentFunnelTotals(fromSec, untilSec, staleCutoffSec, excludeManual, safeChannel), Map.of());
        List<Map<String, Object>> rawChannels = safeList(
                financeMapper.paymentFunnelByChannel(fromSec, untilSec, excludeManual, safeChannel));
        List<Map<String, Object>> rawProducts = safeList(
                financeMapper.paymentFunnelByProduct(fromSec, untilSec, excludeManual, safeChannel));
        List<Map<String, Object>> rawHours = safeList(
                financeMapper.paymentFunnelByHour(fromSec, untilSec, excludeManual, safeChannel));
        List<Map<String, Object>> rawStale = safeList(
                financeMapper.listStalePendingOrders(fromSec, staleCutoffSec, excludeManual, safeChannel));
        List<Map<String, Object>> rawPayers = safeList(
                financeMapper.listRepeatFailedPayers(fromSec, untilSec, excludeManual, safeChannel));

        long totalOrders = asLong(tot.get("total_orders"));
        long paidOrders = asLong(tot.get("paid_orders"));
        long unpaidOrders = asLong(tot.get("unpaid_orders"));
        long attemptPayers = asLong(tot.get("attempt_payers"));
        long paidPayers = asLong(tot.get("paid_payers"));

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("totalOrders", totalOrders);
        summary.put("paidOrders", paidOrders);
        summary.put("unpaidOrders", unpaidOrders);
        summary.put("conversionRatePct", computeRatePct(paidOrders, totalOrders));
        summary.put("attemptPayers", attemptPayers);
        summary.put("paidPayers", paidPayers);
        summary.put("payerConversionRatePct", computeRatePct(paidPayers, attemptPayers));
        summary.put("totalAmount", toMoney(tot.get("total_amount")));
        summary.put("paidAmount", toMoney(tot.get("paid_amount")));
        summary.put("unpaidAmount", toMoney(tot.get("unpaid_amount")));
        summary.put("avgCallbackSec", asDouble(tot.get("avg_callback_sec")));
        summary.put("stalePendingOrders", asLong(tot.get("stale_pending_orders")));

        List<Map<String, Object>> byChannel = new ArrayList<>();
        for (var r : rawChannels) {
            long tc = asLong(r.get("total_orders"));
            long pc = asLong(r.get("paid_orders"));
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("channel", Objects.toString(r.get("channel"), "unassigned"));
            m.put("totalOrders", tc);
            m.put("paidOrders", pc);
            m.put("unpaidOrders", asLong(r.get("unpaid_orders")));
            m.put("conversionRatePct", computeRatePct(pc, tc));
            m.put("paidAmount", toMoney(r.get("paid_amount")));
            m.put("unpaidAmount", toMoney(r.get("unpaid_amount")));
            m.put("avgCallbackSec", asDouble(r.get("avg_callback_sec")));
            m.put("health", classifyChannelHealth(tc, pc));
            byChannel.add(m);
        }

        List<Map<String, Object>> byProduct = new ArrayList<>();
        for (var r : rawProducts) {
            long tc = asLong(r.get("total_orders"));
            long pc = asLong(r.get("paid_orders"));
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("goodsId", asLong(r.get("goods_id")));
            m.put("goodsName", Objects.toString(r.get("goods_name"), "未命名商品"));
            m.put("unitPrice", toMoney(r.get("unit_price")));
            m.put("categoryType", Objects.toString(r.get("category_type"), "unknown"));
            m.put("goodsStatus", Objects.toString(r.get("goods_status"), ""));
            m.put("totalOrders", tc);
            m.put("paidOrders", pc);
            m.put("unpaidOrders", asLong(r.get("unpaid_orders")));
            m.put("conversionRatePct", computeRatePct(pc, tc));
            m.put("paidAmount", toMoney(r.get("paid_amount")));
            m.put("unpaidAmount", toMoney(r.get("unpaid_amount")));
            byProduct.add(m);
        }

        Map<Integer, Map<String, Object>> hourIdx = new HashMap<>();
        for (var r : rawHours) {
            hourIdx.put((int) asLong(r.get("hour_bj")), r);
        }
        List<Map<String, Object>> byHour = new ArrayList<>(24);
        for (int h = 0; h < 24; h++) {
            var r = hourIdx.get(h);
            long tc = r == null ? 0L : asLong(r.get("total_orders"));
            long pc = r == null ? 0L : asLong(r.get("paid_orders"));
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("hour", h);
            m.put("label", String.format(Locale.ROOT, "%02d:00", h));
            m.put("totalOrders", tc);
            m.put("paidOrders", pc);
            m.put("unpaidOrders", r == null ? 0L : asLong(r.get("unpaid_orders")));
            m.put("conversionRatePct", computeRatePct(pc, tc));
            m.put("paidAmount", r == null ? "0.00" : toMoney(r.get("paid_amount")));
            byHour.add(m);
        }

        // 批量补充昵称与（仅当具备 tickets 权限时）关联工单 ID
        Set<Long> uids = new LinkedHashSet<>();
        List<String> staleOrderIds = new ArrayList<>();
        for (var s : rawStale) {
            long uid = asLong(s.get("player_id"));
            if (uid > 0) uids.add(uid);
            long oid = asLong(s.get("orderid"));
            if (oid > 0) staleOrderIds.add(String.valueOf(oid));
        }
        for (var p : rawPayers) {
            long uid = asLong(p.get("uid"));
            if (uid > 0) uids.add(uid);
        }
        Map<Long, String> nickByUid = new HashMap<>();
        if (!uids.isEmpty() && userMapper != null) {
            for (var u : safeList(userMapper.lookupUserNickNames(uids))) {
                long uid = asLong(u.get("userid"));
                if (uid > 0) nickByUid.put(uid, Objects.toString(u.get("nick_name"), ""));
            }
        }
        Map<String, Long> caseByOrderId = new HashMap<>();
        if (canViewTickets && !staleOrderIds.isEmpty()) {
            for (var c : safeList(financeMapper.findOrderCasesByOrderIds(staleOrderIds))) {
                caseByOrderId.put(Objects.toString(c.get("source_id"), ""), asLong(c.get("case_id")));
            }
        }

        List<Map<String, Object>> stalePending = new ArrayList<>();
        for (var s : rawStale) {
            long oid = asLong(s.get("orderid"));
            long uid = asLong(s.get("player_id"));
            long createSec = asLong(s.get("create_at"));
            long waitMin = createSec > 0 ? Math.max(0L, (nowSec - createSec) / 60L) : 0L;
            String ch = Objects.toString(s.get("joker_channel"), "").strip();
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("orderId", oid);
            m.put("orderNo", Objects.toString(s.get("order_no"), ""));
            m.put("uid", uid);
            m.put("nickName", nickByUid.getOrDefault(uid, ""));
            m.put("goodsId", asLong(s.get("goodsid")));
            m.put("goodsName", Objects.toString(s.get("goodsname"), ""));
            m.put("price", toMoney(s.get("price")));
            m.put("count", asLong(s.get("count")));
            m.put("channel", ch.isEmpty() ? "unassigned" : ch);
            m.put("isManual", asLong(s.get("is_manual")) != 0L);
            m.put("createdAt", formatEpochSec(createSec));
            m.put("pendingMinutes", waitMin);
            if (canViewTickets) {
                Long cid = caseByOrderId.get(String.valueOf(oid));
                if (cid != null && cid > 0) m.put("openCaseId", cid);
            }
            stalePending.add(m);
        }

        List<Map<String, Object>> repeatFailedPayers = new ArrayList<>();
        for (var p : rawPayers) {
            long uid = asLong(p.get("uid"));
            long paidCnt = asLong(p.get("paid_orders"));
            long unpaidCnt = asLong(p.get("unpaid_orders"));
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("uid", uid);
            m.put("nickName", nickByUid.getOrDefault(uid, ""));
            m.put("totalOrders", asLong(p.get("total_orders")));
            m.put("unpaidOrders", unpaidCnt);
            m.put("paidOrders", paidCnt);
            m.put("unpaidAmount", toMoney(p.get("unpaid_amount")));
            m.put("paidAmount", toMoney(p.get("paid_amount")));
            m.put("channelsTried", Objects.toString(p.get("channels_tried"), ""));
            m.put("lastAttemptAt", formatEpochSec(asLong(p.get("last_attempt_sec"))));
            m.put("zeroPaid", paidCnt == 0L);
            repeatFailedPayers.add(m);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("days", days);
        out.put("from", fromDay.toString());
        out.put("to", today.toString());
        out.put("staleMinutes", staleMinutes);
        out.put("excludeManual", excludeManual);
        out.put("channel", safeChannel);
        out.put("summary", summary);
        out.put("byChannel", byChannel);
        out.put("byProduct", byProduct);
        out.put("byHour", byHour);
        out.put("stalePending", stalePending);
        out.put("repeatFailedPayers", repeatFailedPayers);
        return out;
    }

    @SuppressWarnings("unchecked")
    void writeCsv(OutputStream out, String section, Map<String, Object> data) throws IOException {
        validateCsvSection(section);
        switch (section) {
            case "channels" -> {
                CsvExport.writeRow(out, "支付渠道", "总下单笔数", "已付笔数", "未付笔数",
                        "成功率(%)", "已付实收(元)", "未付金额(元)", "平均回调耗时(秒)", "健康度");
                for (var r : (List<Map<String, Object>>) data.getOrDefault("byChannel", List.of())) {
                    CsvExport.writeRow(out, r.get("channel"), r.get("totalOrders"), r.get("paidOrders"),
                            r.get("unpaidOrders"), r.get("conversionRatePct"), r.get("paidAmount"),
                            r.get("unpaidAmount"), r.get("avgCallbackSec"), r.get("health"));
                }
            }
            case "products" -> {
                CsvExport.writeRow(out, "商品ID", "商品名称", "单价(元)", "类别",
                        "总下单笔数", "已付笔数", "未付笔数", "成功率(%)", "已付实收(元)", "未付金额(元)");
                for (var r : (List<Map<String, Object>>) data.getOrDefault("byProduct", List.of())) {
                    CsvExport.writeRow(out, r.get("goodsId"), r.get("goodsName"), r.get("unitPrice"),
                            r.get("categoryType"), r.get("totalOrders"), r.get("paidOrders"),
                            r.get("unpaidOrders"), r.get("conversionRatePct"), r.get("paidAmount"), r.get("unpaidAmount"));
                }
            }
            case "stale" -> {
                CsvExport.writeRow(out, "订单ID", "商户单号", "玩家UID", "昵称", "商品",
                        "金额(元)", "渠道", "下单时间", "已等待(分钟)");
                for (var r : (List<Map<String, Object>>) data.getOrDefault("stalePending", List.of())) {
                    CsvExport.writeRow(out, r.get("orderId"), r.get("orderNo"), r.get("uid"), r.get("nickName"),
                            r.get("goodsName"), r.get("price"), r.get("channel"), r.get("createdAt"), r.get("pendingMinutes"));
                }
            }
            default -> {
                CsvExport.writeRow(out, "玩家UID", "昵称", "总下单", "未付笔数", "已付笔数",
                        "未付金额(元)", "已付金额(元)", "尝试渠道", "最近下单时间");
                for (var r : (List<Map<String, Object>>) data.getOrDefault("repeatFailedPayers", List.of())) {
                    CsvExport.writeRow(out, r.get("uid"), r.get("nickName"), r.get("totalOrders"),
                            r.get("unpaidOrders"), r.get("paidOrders"), r.get("unpaidAmount"),
                            r.get("paidAmount"), r.get("channelsTried"), r.get("lastAttemptAt"));
                }
            }
        }
    }

    private static List<Map<String, Object>> safeList(List<Map<String, Object>> list) {
        return list == null ? List.of() : list;
    }

    private static long asLong(Object v) {
        if (v instanceof Number n) return n.longValue();
        if (v == null) return 0L;
        try { return Long.parseLong(v.toString().strip()); } catch (NumberFormatException ignored) { return 0L; }
    }

    private static Double asDouble(Object v) {
        if (v instanceof Number n) return n.doubleValue();
        return null;
    }

    private static String toMoney(Object v) {
        if (v == null) return "0.00";
        try {
            BigDecimal bd = v instanceof BigDecimal b ? b : new BigDecimal(v.toString().strip());
            return bd.setScale(2, RoundingMode.HALF_UP).toPlainString();
        } catch (NumberFormatException ignored) {
            return "0.00";
        }
    }

    private static String formatEpochSec(long sec) {
        if (sec <= 0L) return "";
        return TS_FMT.format(Instant.ofEpochSecond(sec).atZone(BUSINESS_ZONE));
    }
}
