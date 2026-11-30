package com.j.joker.mapper;

import com.j.joker.model.TPlayerTask;
import com.j.joker.model.TTask;
import org.apache.ibatis.annotations.Param;
import com.j.joker.core.mapper.EntityMapper;

import java.util.List;
import com.mybatisflex.core.query.QueryWrapper;
import com.mybatisflex.core.query.QueryColumn;
import static com.mybatisflex.core.query.QueryMethods.currentDate;

/**
 * Created by muzi on 23/11/2017.
 */
public interface TPlayerTaskMapper extends EntityMapper<TPlayerTask> {

    default boolean claimedDailyRewardToday(long uid) {
        // 沿用数据库当天零点，避免 JVM 与 MySQL 时区不同时重复领取。
        var claims = QueryWrapper.create().select(new QueryColumn("id")).from("t_player_sharegift_record")
                .where(new QueryColumn("player_id").eq(uid)).and(new QueryColumn("type").eq(8))
                .and(new QueryColumn("create_time").ge(currentDate())).limit(1);
        return selectObjectByQuery(claims) != null;
    }

    public Integer selectTermIsOk(@Param("l") Long l,
                                  @Param("playerId") Long playerId);


    public void insertOne(@Param("l") long l,
                          @Param("playerId") Long playerId,
                          @Param("count") Long count);

    public List<TTask> selectTask();

    public List<TTask> selectByparentId(@Param("taskId") Integer taskId);

    public TTask selectByTaskId(@Param("i") int i,
                                @Param("i1") int i1);

    public List<TTask> selectByTaskIdNotSquence(@Param("i") int i);

    TPlayerTask selectByTask_id(@Param("l") Long l,
                                @Param("playerId") Long playerId,
                                @Param("i") int i);

    public void updateTaskStatus(@Param("l") long l,
                                 @Param("playerId") Long playerId,
                                 @Param("taskId") int taskId,
                                 @Param("squence") int squence,
                                 @Param("status") int status);

    public void updateSquence(@Param("l") long l,
                              @Param("playerId") Long playerId,
                              @Param("taskId") int taskId,
                              @Param("squence") int squence);

    public TPlayerTask selectPlayerTaskByTask(@Param("playerId") Long playerId,
                                              @Param("l") Long l,
                                              @Param("i") int i,
                                              @Param("i1") int i1);

    TPlayerTask selectPlayerTaskByTaskId(@Param("playerId") Long playerId,
                                         @Param("l") long l,
                                         @Param("i") int i);
}
