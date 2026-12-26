package com.j.joker.mapper;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 渠道对账覆盖率、差异核查 SLA 与代理结算/房卡库存周转只读 Mapper（严格零新表、MySQL 5.7 兼容）。
 * 仅由持有 {@code ledger} 权限的财务工作台调用。
 */
@Mapper
public interface ReconSettlementSlaMapper {

    List<Map<String, Object>> listDailyChannelOrders(@Param("fromSec") long fromSec,
                                                     @Param("untilSec") long untilSec,
                                                     @Param("channel") String channel);

    List<Map<String, Object>> listReconBatches(@Param("fromDay") LocalDate fromDay,
                                               @Param("untilDay") LocalDate untilDay,
                                               @Param("channel") String channel);

    List<Map<String, Object>> summarizeReconItemsByBatches(@Param("batchIds") List<String> batchIds,
                                                           @Param("cutoff24hSec") long cutoff24hSec,
                                                           @Param("cutoff72hSec") long cutoff72hSec);

    List<Map<String, Object>> listOpenReconDiscrepancies(@Param("fromDay") LocalDate fromDay,
                                                         @Param("untilDay") LocalDate untilDay,
                                                         @Param("channel") String channel,
                                                         @Param("limit") int limit);

    Map<String, Object> summarizeSettlementPending(@Param("cutoff24h") LocalDateTime cutoff24h,
                                                   @Param("cutoff72h") LocalDateTime cutoff72h);

    List<Map<String, Object>> summarizeSettlementWindow(@Param("sinceLocal") LocalDateTime sinceLocal,
                                                        @Param("untilLocal") LocalDateTime untilLocal);

    List<Map<String, Object>> listPendingSettlements(@Param("limit") int limit);

    Map<String, Object> summarizePendingCardReviews(@Param("cutoff24hSec") long cutoff24hSec);

    List<Map<String, Object>> listActiveAgents(@Param("limit") int limit);

    List<Map<String, Object>> aggregateAgentCardBurns(@Param("agentIds") List<Long> agentIds,
                                                      @Param("fromSec") long fromSec,
                                                      @Param("untilSec") long untilSec);

    List<Map<String, Object>> aggregateAgentReportTotals(@Param("agentIds") List<Long> agentIds,
                                                         @Param("fromDay") LocalDate fromDay,
                                                         @Param("untilDay") LocalDate untilDay);
}
