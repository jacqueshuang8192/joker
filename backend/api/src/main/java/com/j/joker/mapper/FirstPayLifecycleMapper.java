package com.j.joker.mapper;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 玩家首充破冰转化路径、复购周期与商品阶梯升级只读 Mapper（严格零新表、MySQL 5.7 兼容）。
 * 仅限 orders / ledger 权限调用，support 严禁触碰。
 */
@Mapper
public interface FirstPayLifecycleMapper {

    List<Long> listWindowBuyerIds(@Param("fromSec") long fromSec,
                                  @Param("untilSec") long untilSec,
                                  @Param("limit") int limit);

    List<Map<String, Object>> listLifetimePaidOrdersForPlayers(@Param("uids") Collection<Long> uids);

    List<Map<String, Object>> lookupPlayerOrigins(@Param("uids") Collection<Long> uids);

    List<Map<String, Object>> listGoodsCatalog();
}
