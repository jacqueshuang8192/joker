package com.j.joker.mapper;

import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Param;

/**
 * 玩家单点关联图谱与同伙穿透分析 Mapper（纯零新表，全量主键/索引有界扫描；财务边查询仅限 ledger 权限）。
 */
public interface PlayerRelationMapper {
    Map<String, Object> findAnchor(@Param("uid") long uid);

    List<Map<String, Object>> findSameIpAlts(@Param("uid") long uid, @Param("ips") List<String> ips);

    List<Long> listRecentFriendCodes(@Param("uid") long uid);

    List<Map<String, Object>> findFriendCoPeers(@Param("uid") long uid, @Param("codes") List<Long> codes);

    List<String> listRecentHundredRoundIds(@Param("uid") long uid);

    List<Map<String, Object>> findHundredCoPeers(@Param("uid") long uid, @Param("roundIds") List<String> roundIds);

    List<Long> listRecentDouniuActivityIds(@Param("shard") int shard, @Param("uid") long uid);

    List<Map<String, Object>> listFreeGameResults(@Param("activityIds") List<Long> activityIds);

    List<Map<String, Object>> listPlayerClubs(@Param("uid") long uid);

    List<Map<String, Object>> listClubDownlines(@Param("uid") long uid, @Param("groupIds") List<Integer> groupIds);

    List<Map<String, Object>> listInviteUpline(@Param("uid") long uid);

    List<Map<String, Object>> listInviteDownlines(@Param("uid") long uid);

    /** 仅限 ledger 权限调用。 */
    List<Map<String, Object>> listGiftOut(@Param("uid") long uid);

    /** 仅限 ledger 权限调用。 */
    List<Map<String, Object>> listGiftIn(@Param("uid") long uid);

    /** 仅限 ledger 权限调用。 */
    List<Map<String, Object>> listRebatePaidByBuyer(@Param("uid") long uid);

    /** 仅限 ledger 权限调用。 */
    List<Map<String, Object>> listRebateReceivedByOwner(@Param("uid") long uid);

    List<Map<String, Object>> lookupPeerProfiles(@Param("uids") List<Long> uids);
}
