package com.j.joker.mapper;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 联盟生态汇总、跨俱乐部玩家重叠与僵尸俱乐部治理只读 Mapper（严格零新表、零财务/订单/代理表，100% support 安全）。
 */
@Mapper
public interface UnionCrossClubMapper {

    List<Map<String, Object>> listUnions(@Param("limit") int limit);

    List<Map<String, Object>> listUnionClubAggregates(@Param("unionIds") List<Integer> unionIds);

    List<Map<String, Object>> listClubs(@Param("limit") int limit);

    List<Map<String, Object>> aggregateClubMemberships(@Param("clubIds") List<Integer> clubIds);

    List<Map<String, Object>> listRecentRealMemberships(@Param("limit") int limit);

    List<Map<String, Object>> aggregateClubRounds(@Param("clubIds") List<Integer> clubIds,
                                                  @Param("sinceLocal") LocalDateTime sinceLocal,
                                                  @Param("untilLocal") LocalDateTime untilLocal);

    List<Map<String, Object>> aggregateClubBills(@Param("clubIds") List<Integer> clubIds,
                                                 @Param("fromSec") long fromSec,
                                                 @Param("untilSec") long untilSec);

    List<Map<String, Object>> aggregateClubActivities(@Param("sinceLocal") LocalDateTime sinceLocal,
                                                      @Param("untilLocal") LocalDateTime untilLocal);

    List<Map<String, Object>> lookupUserIdentities(@Param("uids") List<Long> uids);
}
