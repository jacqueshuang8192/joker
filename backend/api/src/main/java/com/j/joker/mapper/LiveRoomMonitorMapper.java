package com.j.joker.mapper;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Param;

/**
 * 实时牌桌与百人场运行态势只读聚合（纯零新表，全部走主键/复合索引有界扫描；严禁读取未开奖百人局的 cards 牌面字段）。
 */
public interface LiveRoomMonitorMapper {
    List<Map<String, Object>> listHundredRooms();

    List<Map<String, Object>> listHundredRoundsByIds(@Param("roundIds") Collection<String> roundIds);

    List<Map<String, Object>> aggregateOpenHundredOrdersByArea(@Param("roundIds") Collection<String> roundIds);

    List<Map<String, Object>> aggregateOpenHundredTotals(@Param("roundIds") Collection<String> roundIds);

    List<Map<String, Object>> aggregateOpenHundredHolds(@Param("roundIds") Collection<String> roundIds);

    List<Map<String, Object>> listHundredBankerQueue();

    List<Map<String, Object>> aggregateHundredClosed24h(@Param("from24hMs") long from24hMs, @Param("nowMs") long nowMs);

    List<Map<String, Object>> aggregateHundredOrders24h(@Param("from24hMs") long from24hMs, @Param("nowMs") long nowMs);

    List<Map<String, Object>> summarizeFriendPhases();

    List<Map<String, Object>> listActiveFriendTables(
            @Param("phase") String phase,
            @Param("level") Integer level,
            @Param("limit") int limit);

    List<Map<String, Object>> aggregateFriendSeats(@Param("codes") Collection<Long> codes);

    List<Map<String, Object>> listActiveDouniuActivities(
            @Param("since48hLocal") LocalDateTime since48hLocal,
            @Param("limit") int limit);

    List<Map<String, Object>> listFreeGameActivityMeta(@Param("activityIds") Collection<Long> activityIds);

    List<Map<String, Object>> aggregateDouniuRounds(@Param("activityIds") Collection<Long> activityIds);

    List<Map<String, Object>> lookupUserNickNames(@Param("uids") Collection<Long> uids);
}
