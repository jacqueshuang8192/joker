package com.j.joker.mapper;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Param;

/**
 * 俱乐部活跃度与营收健康榜只读聚合 Mapper（零新表两阶段有界索引查询）。
 */
public interface ClubLeaderboardMapper {
    List<Integer> findTopRoundClubIds(
            @Param("sinceLocal") LocalDateTime sinceLocal,
            @Param("untilLocal") LocalDateTime untilLocal);

    List<Integer> findRecentTableClubIds(
            @Param("sinceLocal") LocalDateTime sinceLocal,
            @Param("untilLocal") LocalDateTime untilLocal);

    List<Integer> findRecentClubIds(@Param("limit") int limit);

    List<Integer> searchClubIds(
            @Param("key") String key,
            @Param("numericKey") Long numericKey);

    List<Map<String, Object>> aggregateClubMembers(
            @Param("clubIds") Collection<Integer> clubIds,
            @Param("sinceLocal") LocalDateTime sinceLocal);

    List<Map<String, Object>> aggregateClubRounds(
            @Param("clubIds") Collection<Integer> clubIds,
            @Param("sinceLocal") LocalDateTime sinceLocal,
            @Param("untilLocal") LocalDateTime untilLocal);

    List<Map<String, Object>> countLiveClubTables(
            @Param("clubIds") Collection<Integer> clubIds,
            @Param("recentLocal") LocalDateTime recentLocal);

    List<Map<String, Object>> aggregateClubFees(
            @Param("clubIds") Collection<Integer> clubIds,
            @Param("fromSec") long fromSec,
            @Param("untilSec") long untilSec);

    List<Map<String, Object>> aggregateClubVaultCleared(
            @Param("clubIds") Collection<Integer> clubIds,
            @Param("fromSec") long fromSec,
            @Param("untilSec") long untilSec);
}
