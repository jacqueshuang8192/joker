package com.j.joker.mapper;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 代理网络留存衰减、新代理冷启动漏斗与三级分佣结构效率只读 Mapper（零新表、MySQL 5.7 兼容）。
 * 严格供持有 {@code agents}/{@code ledger} 权限的运营后台及代理自助门户（限定 {@code parentid = selfId}）使用，绝不向 support 开放。
 */
@Mapper
public interface AgentHealthMapper {

    List<Map<String, Object>> listActiveAgents(@Param("parentId") Long parentId, @Param("limit") int limit);

    List<Map<String, Object>> aggregateDualWindowReports(@Param("agentIds") List<Long> agentIds,
                                                         @Param("prevFromDay") LocalDate prevFromDay,
                                                         @Param("curFromDay") LocalDate curFromDay,
                                                         @Param("untilDay") LocalDate untilDay);

    List<Map<String, Object>> aggregateTodayOrdersByAgents(@Param("agentIds") List<Long> agentIds,
                                                           @Param("fromSec") long fromSec,
                                                           @Param("untilSec") long untilSec);

    List<Map<String, Object>> aggregateAgentBoundPlayers(@Param("agentIds") List<Long> agentIds,
                                                         @Param("curSinceLocal") LocalDateTime curSinceLocal,
                                                         @Param("prevSinceLocal") LocalDateTime prevSinceLocal);

    List<Map<String, Object>> aggregateAgentDispatches(@Param("agentIds") List<Long> agentIds,
                                                       @Param("curFromSec") long curFromSec,
                                                       @Param("prevFromSec") long prevFromSec,
                                                       @Param("untilSec") long untilSec);

    List<Map<String, Object>> aggregateAgentSettlementMix(@Param("agentIds") List<Long> agentIds,
                                                          @Param("sinceLocal") LocalDateTime sinceLocal,
                                                          @Param("untilLocal") LocalDateTime untilLocal);

    Map<String, Object> findGlobalCommissionRates();

    Map<String, Object> aggregateGlobalCommissionMix(@Param("sinceLocal") LocalDateTime sinceLocal,
                                                     @Param("untilLocal") LocalDateTime untilLocal,
                                                     @Param("limit") int limit);

    Map<String, Object> aggregateScopedAgentTierIncome(@Param("agentId") long agentId,
                                                       @Param("sinceLocal") LocalDateTime sinceLocal,
                                                       @Param("untilLocal") LocalDateTime untilLocal);
}
