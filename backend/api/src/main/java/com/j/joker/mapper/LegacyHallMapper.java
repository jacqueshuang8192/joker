package com.j.joker.mapper;

import org.apache.ibatis.annotations.Param;

import java.util.List;

/** 大厅房间归属及活动资格均在变更事务内重新检查。 */
public interface LegacyHallMapper {
    record OwnedRoom(long id, Integer status) {}

    record AwardPool(String poolId, String gameId, String title, String endsAt, int enrolled) {}

    OwnedRoom lockOwnedRoom(
            @Param("activity") long activity,
            @Param("owner") long owner,
            @Param("code") String code);

    Long lockActiveRoom(@Param("code") String code);

    List<AwardPool> openPools(@Param("uid") long uid, @Param("before") long before);

    Long lockOpenPool(@Param("game") long game, @Param("pool") Long pool);

    int enroll(@Param("pool") long pool, @Param("uid") long uid);
}
