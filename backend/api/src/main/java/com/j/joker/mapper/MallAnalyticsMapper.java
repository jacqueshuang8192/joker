package com.j.joker.mapper;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Param;

/**
 * 商城 SKU 转化与奖池活动参与洞察只读聚合 Mapper（零新表、严格索引与主键尾窗边界）。
 */
public interface MallAnalyticsMapper {

    /** 1. 充值商品目录（ims_tpgoods，主键倒序有界上限）。 */
    List<Map<String, Object>> listRechargeCatalog(@Param("limit") int limit);

    /** 2. 充值商品窗口销售/复购/GMV 聚合（仅 canViewRevenue=true 时调用，双索引 UNION ALL 命中 epoch 秒）。 */
    List<Map<String, Object>> aggregateRechargeSkus(
            @Param("fromSec") long fromSec,
            @Param("untilSec") long untilSec);

    /** 3. 积分商城目录（t_goods，主键倒序有界上限）。 */
    List<Map<String, Object>> listPointsCatalog(@Param("limit") int limit);

    /** 4. 积分兑换窗口扫描（主键倒序有界尾窗，杜绝无索引 time 全表扫）。 */
    List<Map<String, Object>> listRecentExchanges(
            @Param("sinceLocal") LocalDateTime sinceLocal,
            @Param("untilLocal") LocalDateTime untilLocal,
            @Param("limit") int limit);

    /** 5. 积分兑换当前待核销积压按商品聚合（命中 idx_exchange_status_id(status, id)）。 */
    List<Map<String, Object>> countPendingExchangesByGoods();

    /** 6. 奖池列表（附带游戏名称，PK 关联 t_game）。 */
    List<Map<String, Object>> listAwardPools(@Param("limit") int limit);

    /** 7. 奖池总报名人数与窗口新增报名（命中 PRIMARY KEY (pool_id, uid)，TIMESTAMP 走 FROM_UNIXTIME）。 */
    List<Map<String, Object>> aggregateAwardPoolEntries(
            @Param("poolIds") Collection<Long> poolIds,
            @Param("fromSec") long fromSec,
            @Param("untilSec") long untilSec);

    /** 8. 奖池窗口每日报名速度（严格按北京时间营业日索引计算）。 */
    List<Map<String, Object>> dailyAwardPoolSignups(
            @Param("poolIds") Collection<Long> poolIds,
            @Param("fromSec") long fromSec,
            @Param("untilSec") long untilSec);

    /** 9. 跨奖池重复参与人数与独立参与玩家总数（限定在已加载 poolIds 内）。 */
    Map<String, Object> summarizeCrossPoolParticipants(@Param("poolIds") Collection<Long> poolIds);
}
