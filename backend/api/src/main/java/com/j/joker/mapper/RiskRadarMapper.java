package com.j.joker.mapper;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Param;

/**
 * 运营风控异常雷达只读聚合 Mapper（纯零新表查询，全部限定时间窗口与 TOP-20 上界）。
 */
public interface RiskRadarMapper {
    List<Map<String, Object>> findChipRedemptionSpikes(
            @Param("sinceLocal") LocalDateTime sinceLocal,
            @Param("minCount") int minCount,
            @Param("minChips") long minChips);

    List<Map<String, Object>> summarizeChipPurchasesByUids(
            @Param("uids") Collection<Long> uids,
            @Param("sinceLocal") LocalDateTime sinceLocal);

    List<Map<String, Object>> findRebatePairs(
            @Param("sinceLocal") LocalDateTime sinceLocal,
            @Param("minOrders") int minOrders,
            @Param("minRebateGold") long minRebateGold);

    List<Map<String, Object>> findSharedIpClusters(
            @Param("sinceLocal") LocalDateTime sinceLocal,
            @Param("minAccounts") int minAccounts);

    List<Map<String, Object>> findUnpaidOrderFloods(
            @Param("fromSec") long fromSec,
            @Param("untilSec") long untilSec,
            @Param("minUnpaid") int minUnpaid);

    List<Map<String, Object>> countPaidOrdersByUids(
            @Param("uids") Collection<Long> uids,
            @Param("fromSec") long fromSec,
            @Param("untilSec") long untilSec);

    List<Map<String, Object>> findCardOperatorBursts(
            @Param("fromSec") long fromSec,
            @Param("minDispatches") int minDispatches,
            @Param("minCards") long minCards);

    List<Map<String, Object>> findCardRecipientBursts(
            @Param("fromSec") long fromSec,
            @Param("minDispatches") int minDispatches,
            @Param("minCards") long minCards);

    List<Map<String, Object>> findSensitiveAuditBursts(
            @Param("fromSec") long fromSec,
            @Param("actions") Collection<String> actions,
            @Param("minActions") int minActions);

    /** 与同 IP 聚集雷达 1:1 口径对齐的窗口内同 IP 账号明细（O(7000) 有界，上限 100）。 */
    List<Map<String, Object>> findPlayersByIpInWindow(
            @Param("sinceLocal") LocalDateTime sinceLocal,
            @Param("ip") String ip);

    /** 玩家中心按客户端 IP 有界精准检索（O(20000) 最近活跃/新注册样本池，杜绝全表扫）。 */
    List<Map<String, Object>> findMembersByIp(
            @Param("ip") String ip,
            @Param("status") String status,
            @Param("agentId") Long agentId,
            @Param("key") String key,
            @Param("likeKey") String likeKey,
            @Param("numericKey") Long numericKey,
            @Param("offset") int offset,
            @Param("limit") int limit);
}
