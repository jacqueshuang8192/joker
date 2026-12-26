package com.j.joker.mapper;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Param;

/**
 * 玩家注册队列滚存留存、付费转化与累计 LTV 聚合 Mapper（纯零新表，严守索引边界与财务权限隔离）。
 */
public interface CohortAnalyticsMapper {
    List<Map<String, Object>> cohortRetention(
            @Param("fromLocal") LocalDateTime fromLocal,
            @Param("untilLocal") LocalDateTime untilLocal,
            @Param("channel") String channel,
            @Param("agentId") Long agentId);

    List<Map<String, Object>> channelRetentionSummary(
            @Param("fromLocal") LocalDateTime fromLocal,
            @Param("untilLocal") LocalDateTime untilLocal,
            @Param("todayStr") String todayStr);

    List<Map<String, Object>> cohortRevenue(
            @Param("fromLocal") LocalDateTime fromLocal,
            @Param("untilLocal") LocalDateTime untilLocal,
            @Param("fromDayStr") String fromDayStr,
            @Param("fromSec") long fromSec,
            @Param("untilSec") long untilSec,
            @Param("channel") String channel,
            @Param("agentId") Long agentId);

    List<Map<String, Object>> channelRevenueSummary(
            @Param("fromLocal") LocalDateTime fromLocal,
            @Param("untilLocal") LocalDateTime untilLocal,
            @Param("fromDayStr") String fromDayStr,
            @Param("todayStr") String todayStr,
            @Param("fromSec") long fromSec,
            @Param("untilSec") long untilSec);
}
