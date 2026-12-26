package com.j.joker.mapper;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Param;

/**
 * 玩法场次热度、局均耗卡与异常解散诊断聚合 Mapper（零新表、全索引扫描、严禁读取百人底牌与财务表）。
 */
public interface PlaystyleDiagnosticsMapper {

    List<Map<String, Object>> friendTableWindowStats(
            @Param("fromMs") long fromMs,
            @Param("untilMs") long untilMs);

    List<Map<String, Object>> friendReplayWindowStats(
            @Param("fromUtc") LocalDateTime fromUtc,
            @Param("untilUtc") LocalDateTime untilUtc);

    Map<String, Object> douniuActivityWindowStats(
            @Param("fromLocal") LocalDateTime fromLocal,
            @Param("untilLocal") LocalDateTime untilLocal);

    Map<String, Object> douniuRoundWindowStats(
            @Param("fromLocal") LocalDateTime fromLocal,
            @Param("untilLocal") LocalDateTime untilLocal);

    /** 严格仅读取 id/tid/receipt/closed_at，绝不读取 cards 底牌字段。 */
    List<Map<String, Object>> listClosedHundredRounds(
            @Param("fromMs") long fromMs,
            @Param("untilMs") long untilMs,
            @Param("rowCap") int rowCap);

    List<Map<String, Object>> friendHourlyProfile(
            @Param("fromMs") long fromMs,
            @Param("untilMs") long untilMs);

    List<Map<String, Object>> douniuHourlyProfile(
            @Param("fromLocal") LocalDateTime fromLocal,
            @Param("untilLocal") LocalDateTime untilLocal);
}
