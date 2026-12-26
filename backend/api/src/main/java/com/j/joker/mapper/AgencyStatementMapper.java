package com.j.joker.mapper;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Param;

/**
 * 代理自助分佣对账单（三级瀑布与订单归因）及名下沉睡高价值会员召回 Mapper（零新表、全索引扫描、严格锁定 agentId 防越权）。
 */
public interface AgencyStatementMapper {

    /** 按 L1/L2/L3 三个独立索引分支汇总指定代理的分佣（传入 null 起止时间则汇总历史全量）。 */
    List<Map<String, Object>> sumTierTotals(
            @Param("agentId") long agentId,
            @Param("fromLocal") LocalDateTime fromLocal,
            @Param("untilLocal") LocalDateTime untilLocal);

    /** 按结算类型与审批状态聚合代理历史提现与分佣兑卡单据（走 ix_agent_settlement_agent_time）。 */
    List<Map<String, Object>> sumSettlementBreakdown(@Param("agentId") long agentId);

    /** 分页拉取当前代理本人可得分佣流水（三分支 UNION ALL 走各自索引，绝不返回上下级隐私字段）。 */
    List<Map<String, Object>> listStatementRows(
            @Param("agentId") long agentId,
            @Param("fromLocal") LocalDateTime fromLocal,
            @Param("untilLocal") LocalDateTime untilLocal,
            @Param("tier") String tier,
            @Param("numKey") Long numKey,
            @Param("orderIdFilter") Long orderIdFilter,
            @Param("offset") int offset,
            @Param("limit") int limit);

    /** 严格限定当前代理名下直属活跃正常状态付费会员的沉睡初筛（零机器人、零封禁号、有界 500 人）。 */
    List<Map<String, Object>> findAgentSilentMembers(
            @Param("agentId") long agentId,
            @Param("lookbackFromSec") long lookbackFromSec,
            @Param("untilSec") long untilSec,
            @Param("cutoffSec") long cutoffSec,
            @Param("minPaidYuan") BigDecimal minPaidYuan,
            @Param("candidateLimit") int candidateLimit);
}
