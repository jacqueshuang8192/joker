package com.j.joker.mapper;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Param;

/**
 * 牌局异常盈亏、庄闲对倒与 P2P 金币洗分风控 Mapper（纯零新表，严禁查询未开奖底牌）。
 */
public interface GameRiskMapper {
    List<Map<String, Object>> listClosedHundredRounds(
            @Param("fromMs") long fromMs,
            @Param("untilMs") long untilMs,
            @Param("limit") int limit);

    List<Map<String, Object>> listRecentGiftTransfers(
            @Param("sinceLocal") LocalDateTime sinceLocal,
            @Param("limit") int limit);

    Map<String, Object> douniuSystemSideSummary(@Param("fromSec") long fromSec);

    List<Integer> listActiveDouniuClubIds(
            @Param("sinceLocal") LocalDateTime sinceLocal,
            @Param("limit") int limit);

    List<Map<String, Object>> listClubVaultClearings(
            @Param("clubIds") List<Integer> clubIds,
            @Param("fromSec") long fromSec,
            @Param("limit") int limit);

    List<Map<String, Object>> lookupPlayersWithIp(@Param("uids") List<Long> uids);
}
