package com.j.joker.mapper;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 代理直属会员房卡耗损、活跃补卡商机与派卡动销诊断只读 Mapper（严格零新表、MySQL 5.7 兼容）。
 * 支持双门户隔离调用：代理端严格限定 {@code agentId = current.id()}，运营端需持有 {@code agents} 或 {@code ledger} 权限。
 */
@Mapper
public interface AgentMemberCardBurnMapper {

    List<Map<String, Object>> listActiveAgents(@Param("agentId") Long agentId, @Param("limit") int limit);

    List<Map<String, Object>> listBoundMembersByAgents(@Param("agentIds") Collection<Long> agentIds, @Param("limit") int limit);

    List<Map<String, Object>> listWindowCardDispatches(@Param("agentIds") Collection<Long> agentIds,
                                                       @Param("fromSec") long fromSec,
                                                       @Param("untilSec") long untilSec,
                                                       @Param("limit") int limit);

    List<Map<String, Object>> aggregateMemberFriendTables(@Param("uids") Collection<Long> uids,
                                                          @Param("sinceLocal") LocalDateTime sinceLocal);

    List<Map<String, Object>> aggregateMemberDouniuActivities(@Param("uids") Collection<Long> uids,
                                                              @Param("sinceLocal") LocalDateTime sinceLocal);

    List<Map<String, Object>> aggregateMemberWindowOrders(@Param("uids") Collection<Long> uids,
                                                          @Param("fromSec") long fromSec,
                                                          @Param("untilSec") long untilSec);
}
