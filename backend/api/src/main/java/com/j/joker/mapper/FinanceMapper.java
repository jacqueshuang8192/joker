package com.j.joker.mapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Param;

/** 批量匹配、跨账本汇总和并发占位使用具名 SQL，普通查询由 Flex 构造。 */
public interface FinanceMapper {
    record Receipt(String orderNo, BigDecimal amount) {}
    void reserveBatch(@Param("batch") String batch, @Param("day") LocalDate day,
                      @Param("channel") String channel, @Param("operator") String operator);
    void matchReceipts(@Param("batch") String batch, @Param("channel") String channel, @Param("rows") List<Receipt> rows,
                       @Param("start") long start, @Param("end") long end);
    void findMissingReceipts(@Param("batch") String batch, @Param("channel") String channel,
                             @Param("start") long start, @Param("end") long end);
    void reserveDay(@Param("day") LocalDate day, @Param("operator") String operator);
    void buildDetail(@Param("day") LocalDate day, @Param("start") long start, @Param("end") long end,
                     @Param("sinceLocal") java.time.LocalDateTime sinceLocal,
                     @Param("untilLocal") java.time.LocalDateTime untilLocal);
    void buildTotal(@Param("day") LocalDate day);
    Map<String, Object> summarizeRevenueTotals(@Param("fromSec") long fromSec, @Param("untilSec") long untilSec);
    List<Map<String, Object>> summarizeRevenueByChannel(@Param("fromSec") long fromSec, @Param("untilSec") long untilSec);
    List<Map<String, Object>> summarizeRevenueByCategory(@Param("fromSec") long fromSec, @Param("untilSec") long untilSec);

    /** 代理排行榜：窗口内直属订单、去重付费、复购≥2单及新绑转化聚合。 */
    List<Map<String, Object>> aggregateAgentOrderStats(
            @Param("fromSec") long fromSec,
            @Param("untilSec") long untilSec,
            @Param("sinceLocal") java.time.LocalDateTime sinceLocal,
            @Param("untilLocal") java.time.LocalDateTime untilLocal,
            @Param("agentIds") java.util.Collection<Long> agentIds);

    List<Map<String, Object>> countNewBoundPlayersByAgent(
            @Param("sinceLocal") java.time.LocalDateTime sinceLocal,
            @Param("untilLocal") java.time.LocalDateTime untilLocal,
            @Param("agentIds") java.util.Collection<Long> agentIds);

    List<Map<String, Object>> countTotalBoundPlayersByAgent(
            @Param("agentIds") java.util.Collection<Long> agentIds);

    List<Map<String, Object>> sumWindowCommissionByAgents(
            @Param("sinceLocal") java.time.LocalDateTime sinceLocal,
            @Param("untilLocal") java.time.LocalDateTime untilLocal,
            @Param("agentIds") java.util.Collection<Long> agentIds);

    List<Map<String, Object>> sumLifetimeCommissionByAgents(
            @Param("agentIds") java.util.Collection<Long> agentIds);

    List<Map<String, Object>> sumPendingSettlementsByAgents(
            @Param("agentIds") java.util.Collection<Long> agentIds);

    /** VIP 流失预警：回溯窗口内累计付费达标且最近付费已沉默的候选玩家（双索引有界下推）。 */
    List<Map<String, Object>> findVipChurnCandidates(
            @Param("lookbackFromSec") long lookbackFromSec,
            @Param("untilSec") long untilSec,
            @Param("cutoffSec") long cutoffSec,
            @Param("minPaidYuan") BigDecimal minPaidYuan,
            @Param("candidateLimit") int candidateLimit);

    List<Map<String, Object>> findLastHundredPlayByUids(@Param("uids") java.util.Collection<Long> uids);

    List<Map<String, Object>> findLastFriendPlayByUids(@Param("uids") java.util.Collection<Long> uids);

    List<Map<String, Object>> findLastDouniuPlayByShard(
            @Param("shard") int shard,
            @Param("uids") java.util.Collection<Long> uids);

    List<Map<String, Object>> countOpenCasesByUids(@Param("uids") java.util.Collection<Long> uids);

    /** 批量统计每个父级代理名下的直属下级代理总数（走 idx_tpuser_parent_id）。 */
    List<Map<String, Object>> countDirectSubAgentsByParents(@Param("parentIds") java.util.Collection<Long> parentIds);

    /** 支付转化漏斗与疑似掉单诊断（双分支走 idx_tporders_status_create_at 索引）。 */
    Map<String, Object> paymentFunnelTotals(
            @Param("fromSec") long fromSec,
            @Param("untilSec") long untilSec,
            @Param("staleCutoffSec") long staleCutoffSec,
            @Param("excludeManual") boolean excludeManual,
            @Param("channel") String channel);

    List<Map<String, Object>> paymentFunnelByChannel(
            @Param("fromSec") long fromSec,
            @Param("untilSec") long untilSec,
            @Param("excludeManual") boolean excludeManual,
            @Param("channel") String channel);

    List<Map<String, Object>> paymentFunnelByProduct(
            @Param("fromSec") long fromSec,
            @Param("untilSec") long untilSec,
            @Param("excludeManual") boolean excludeManual,
            @Param("channel") String channel);

    List<Map<String, Object>> paymentFunnelByHour(
            @Param("fromSec") long fromSec,
            @Param("untilSec") long untilSec,
            @Param("excludeManual") boolean excludeManual,
            @Param("channel") String channel);

    List<Map<String, Object>> listStalePendingOrders(
            @Param("fromSec") long fromSec,
            @Param("staleCutoffSec") long staleCutoffSec,
            @Param("excludeManual") boolean excludeManual,
            @Param("channel") String channel);

    List<Map<String, Object>> listRepeatFailedPayers(
            @Param("fromSec") long fromSec,
            @Param("untilSec") long untilSec,
            @Param("excludeManual") boolean excludeManual,
            @Param("channel") String channel);

    List<Map<String, Object>> findOrderCasesByOrderIds(@Param("orderIds") java.util.Collection<String> orderIds);
}
