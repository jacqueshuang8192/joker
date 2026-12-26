package com.j.joker.mapper;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Param;

/**
 * 俱乐部合伙人拓扑树、分成上限越界稽核与四方清分对账只读 Mapper（零新表、零财务订单表）。
 */
public interface ClubGovernanceMapper {

    /** 1. 按内部 group_id 或对外 show_group_id 精确查找俱乐部元信息。 */
    Map<String, Object> findClubMeta(@Param("clubId") int clubId);

    /** 2. 查询俱乐部成员名册（命中 idx_t_player_group_group_player(group_id, player_id)）。 */
    List<Map<String, Object>> listClubRoster(@Param("clubId") int clubId, @Param("limit") int limit);

    /** 3. 批量 PK 补齐成员昵称与账号封禁状态。 */
    List<Map<String, Object>> lookupUserProfiles(@Param("uids") Collection<Long> uids);

    /** 4. 查询俱乐部玩法分成配置（命中 PRIMARY KEY (club_id, config_id, uid)）。 */
    List<Map<String, Object>> listClubDistributions(@Param("clubId") int clubId);

    /** 5. 查询俱乐部生效玩法模板（主键倒序有界尾窗 10000 行，用于兼容回退）。 */
    List<Map<String, Object>> listClubGameConfigs(@Param("clubId") int clubId, @Param("limit") int limit);

    /** 5b. 按已配置的 config_id 集合直接主键查表，杜绝全局尾窗截断老俱乐部模板。 */
    List<Map<String, Object>> lookupClubGameConfigsByIds(@Param("clubId") int clubId, @Param("configIds") Collection<Integer> configIds);

    /** 6. 窗口内斗牛俱乐部扣费账单汇总（命中 ix_club_bill_club_time(club_id, created_at)，TIMESTAMP 走 FROM_UNIXTIME）。 */
    Map<String, Object> summarizeWindowBills(
            @Param("clubId") int clubId,
            @Param("fromSec") long fromSec,
            @Param("untilSec") long untilSec);

    /** 7. 窗口内扣费明细与未投影卡单对账（由 ix_club_bill_club_time 驱动 PK 关联 joker_douniu_club_debit）。 */
    Map<String, Object> summarizeWindowDebits(
            @Param("clubId") int clubId,
            @Param("fromSec") long fromSec,
            @Param("untilSec") long untilSec);

    /** 8. 窗口内各合伙人分成入账汇总（命中 joker_club_income_time(group_id, profit_time)）。 */
    List<Map<String, Object>> aggregatePartnerProfit(
            @Param("clubId") int clubId,
            @Param("sinceLocal") LocalDateTime sinceLocal,
            @Param("untilLocal") LocalDateTime untilLocal);

    /** 9. 窗口内会长保险箱清分回执汇总（命中 PRIMARY KEY 前导列 club_id，TIMESTAMP 走 FROM_UNIXTIME）。 */
    Map<String, Object> summarizeVaultReceipts(
            @Param("clubId") int clubId,
            @Param("fromSec") long fromSec,
            @Param("untilSec") long untilSec);

    /** 10. 窗口内保险箱存取历史按 4 种类型分组汇总（主键倒序有界尾窗 20000 行，避免无索引全表扫）。 */
    List<Map<String, Object>> summarizeVaultHistoryByType(
            @Param("clubId") int clubId,
            @Param("fromSec") long fromSec,
            @Param("untilSec") long untilSec,
            @Param("scanLimit") int scanLimit);

    long countVaultHistoryTail(@Param("scanLimit") int scanLimit);
}
