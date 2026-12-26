package com.j.joker.mapper;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 房主返利 ROI、筹码买入兑回留存与未领收益负债中心只读 Mapper（严格零新表、MySQL 5.7 兼容）。
 * 所有 {@code DATETIME} 列均使用北京时间 {@link LocalDateTime} 过滤与 {@code DATEDIFF} 分桶，杜绝会话时区漂移。
 */
@Mapper
public interface RoomOwnerRebateMapper {

    Integer findPolicyRate();

    List<Map<String, Object>> aggregateDailyChipPurchases(@Param("fromDay") LocalDate fromDay,
                                                          @Param("sinceLocal") LocalDateTime sinceLocal,
                                                          @Param("untilLocal") LocalDateTime untilLocal);

    List<Map<String, Object>> aggregateDailyChipRedemptions(@Param("fromDay") LocalDate fromDay,
                                                            @Param("sinceLocal") LocalDateTime sinceLocal,
                                                            @Param("untilLocal") LocalDateTime untilLocal);

    List<Map<String, Object>> aggregateDailyRebateClaims(@Param("fromDay") LocalDate fromDay,
                                                         @Param("sinceLocal") LocalDateTime sinceLocal,
                                                         @Param("untilLocal") LocalDateTime untilLocal,
                                                         @Param("limit") int limit);

    List<Map<String, Object>> aggregateTopRebateOwners(@Param("sinceLocal") LocalDateTime sinceLocal,
                                                       @Param("untilLocal") LocalDateTime untilLocal,
                                                       @Param("limit") int limit);

    List<Map<String, Object>> aggregateOwnerClaimsInWindow(@Param("ownerUids") List<Long> ownerUids,
                                                           @Param("sinceLocal") LocalDateTime sinceLocal,
                                                           @Param("untilLocal") LocalDateTime untilLocal,
                                                           @Param("limit") int limit);

    Map<String, Object> summarizeUnclaimedLiability();

    List<Map<String, Object>> listTopUnclaimedOwners(@Param("limit") int limit);

    List<Map<String, Object>> lookupOwnerProfiles(@Param("uids") List<Long> uids);
}
