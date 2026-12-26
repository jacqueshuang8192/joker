package com.j.joker.mapper;

import org.apache.ibatis.annotations.Param;

import com.j.joker.model.TActivity;
import com.j.joker.core.mapper.EntityMapper;

import java.util.List;

public interface TActivityMapper extends EntityMapper<TActivity> {
	
	Integer watchingClub(@Param("uid") Long uid, @Param("activityId") Long activityId);

	boolean canReadRounds(@Param("uid") Long uid, @Param("activityId") Long activityId);

	Long insertActivity(TActivity activity);
	Long selectActivityIdByuserId(@Param("userId") Long userId);
	Integer selectcardSumByuserId(@Param("userId") Long userId);
	int updateIsdeduct(@Param("activityId") Long activityId);

    public int updateStatus22(@Param("activityId") Long activityId);

	List<TActivity> selectByGroupIdAndPlayerId(
			@Param("groupId") Integer groupId,
			@Param("playerId") Integer playerId,
			@Param("dateStr") String dateStr,
			@Param("pageIndex") Integer pageIndex,
			@Param("pageSize") Integer pageSize);

    Integer selectClubTables(@Param("clubId") String clubId, @Param("gameLevel") String gameLevel);

    /** 持行锁读取活动记录，防止多节点并发续房重复开桌扣卡。 */
    TActivity lockById(@Param("activityId") Long activityId);

    /** 查询指定原活动是否已在数据库落盘续开记录（弥补 Redis 缓存窗口与重启失效）。 */
    TActivity findLatestExtended(@Param("extendActivityId") Long extendActivityId);
}