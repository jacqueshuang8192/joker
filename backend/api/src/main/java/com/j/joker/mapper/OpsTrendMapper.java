package com.j.joker.mapper;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Param;

/**
 * 运营多日趋势看板与积分商城核销时效分析只读聚合 Mapper（纯零新表索引有界查询）。
 */
public interface OpsTrendMapper {
    List<Map<String, Object>> dailyRevenue(
            @Param("fromSec") long fromSec,
            @Param("untilSec") long untilSec);

    List<Map<String, Object>> dailyNewUsers(
            @Param("sinceLocal") LocalDateTime sinceLocal,
            @Param("untilLocal") LocalDateTime untilLocal);

    List<Map<String, Object>> dailyDouniuRounds(
            @Param("sinceLocal") LocalDateTime sinceLocal,
            @Param("untilLocal") LocalDateTime untilLocal);

    List<Map<String, Object>> dailyHundredRounds(
            @Param("fromSec") long fromSec,
            @Param("fromMs") long fromMs,
            @Param("untilMs") long untilMs);

    List<Map<String, Object>> dailyNewCases(
            @Param("fromSec") long fromSec,
            @Param("untilSec") long untilSec);

    List<Map<String, Object>> dailyResolvedCases(
            @Param("sinceLocal") LocalDateTime sinceLocal,
            @Param("untilLocal") LocalDateTime untilLocal);

    Map<String, Object> redemptionPendingSummary(
            @Param("cutoff24h") LocalDateTime cutoff24h,
            @Param("cutoff72h") LocalDateTime cutoff72h);

    List<Map<String, Object>> redemptionPendingByGoods(
            @Param("cutoff24h") LocalDateTime cutoff24h);

    Map<String, Object> redemptionWindowSummary(
            @Param("sinceLocal") LocalDateTime sinceLocal,
            @Param("todayLocal") LocalDateTime todayLocal);

    List<Map<String, Object>> redemptionWindowByGoods(
            @Param("sinceLocal") LocalDateTime sinceLocal);

    List<Map<String, Object>> redemptionWindowByOperator(
            @Param("sinceLocal") LocalDateTime sinceLocal);
}
