package com.j.joker.mapper;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Param;

/**
 * 全服虚拟经济资产负债与房卡/金币/筹码产消只读聚合 Mapper（纯零新表，严格有界查询）。
 */
public interface EconomyBalanceMapper {
    Map<String, Object> playerCardStock();

    Map<String, Object> agentCardStock();

    Map<String, Object> mallPointStock();

    Map<String, Object> shardBalanceStock(@Param("shard") int shard);

    List<Map<String, Object>> topCardWhales(@Param("limit") int limit);

    List<Map<String, Object>> topShardWhales(
            @Param("shard") int shard,
            @Param("column") String column,
            @Param("limit") int limit);

    List<Map<String, Object>> lookupUsersByIds(@Param("uids") List<Long> uids);

    List<Map<String, Object>> paidOrderInflows(
            @Param("fromSec") long fromSec,
            @Param("untilSec") long untilSec);

    List<Map<String, Object>> manualCardDispatches(
            @Param("fromSec") long fromSec,
            @Param("untilSec") long untilSec);

    Map<String, Object> agentStockExchanges(
            @Param("sinceLocal") LocalDateTime sinceLocal,
            @Param("untilLocal") LocalDateTime untilLocal);

    Map<String, Object> roomCardBurn(
            @Param("sinceLocal") LocalDateTime sinceLocal,
            @Param("untilLocal") LocalDateTime untilLocal);

    Map<String, Object> shareGiftInflows(
            @Param("sinceLocal") LocalDateTime sinceLocal,
            @Param("untilLocal") LocalDateTime untilLocal);

    Map<String, Object> chipPurchaseFlows(
            @Param("sinceLocal") LocalDateTime sinceLocal,
            @Param("untilLocal") LocalDateTime untilLocal);

    Map<String, Object> chipRedemptionFlows(
            @Param("sinceLocal") LocalDateTime sinceLocal,
            @Param("untilLocal") LocalDateTime untilLocal);

    Long minDouniuActivityIdSince(@Param("sinceLocal") LocalDateTime sinceLocal);

    Map<String, Object> douniuClubFeeSink(
            @Param("minActivityId") long minActivityId,
            @Param("fromSec") long fromSec,
            @Param("untilSec") long untilSec);

    Map<String, Object> douniuSystemSidePnl(
            @Param("fromSec") long fromSec,
            @Param("untilSec") long untilSec);

    List<String> listHundredReceipts(
            @Param("fromMs") long fromMs,
            @Param("untilMs") long untilMs,
            @Param("limit") int limit);

    Map<String, Object> p2pGoldTransferVolume(
            @Param("sinceLocal") LocalDateTime sinceLocal,
            @Param("untilLocal") LocalDateTime untilLocal);

    List<Map<String, Object>> safeboxFlows(
            @Param("sinceLocal") LocalDateTime sinceLocal,
            @Param("untilLocal") LocalDateTime untilLocal);
}
