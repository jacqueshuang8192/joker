package com.j.joker.mapper;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Param;

/**
 * 推广裂变与文章渠道归因漏斗只读 Mapper（纯零新表，严格主键/索引有界扫描；订单查询仅在具备财务权限时调用）。
 */
public interface PromotionFunnelMapper {
    List<Map<String, Object>> listRecentBindings(
            @Param("fromLocal") LocalDateTime fromLocal,
            @Param("untilLocal") LocalDateTime untilLocal,
            @Param("limit") int limit);

    List<Map<String, Object>> lookupInviteeProfiles(@Param("uids") List<Long> uids);

    List<Long> lookupFriendPlayedUids(@Param("uids") List<Long> uids);

    List<Long> lookupHundredPlayedUids(@Param("uids") List<Long> uids);

    List<Long> lookupClubJoinedUids(@Param("uids") List<Long> uids);

    /** 仅当调用方持有 orders 或 ledger 权限时方可调用。 */
    List<Map<String, Object>> listWindowPaidOrders(
            @Param("fromSec") long fromSec,
            @Param("untilSec") long untilSec);

    List<Map<String, Object>> listPromoterInvitees(
            @Param("promoterId") long promoterId,
            @Param("offset") int offset,
            @Param("limit") int limit);

    List<Map<String, Object>> listArticleChannels(@Param("limit") int limit);

    List<Map<String, Object>> lookupPromoterUsers(@Param("uids") List<Long> uids);
}
