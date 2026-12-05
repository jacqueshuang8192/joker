package com.j.joker.mapper;

import com.j.joker.model.TPointChangeRecord;
import org.apache.ibatis.annotations.Param;
import com.j.joker.core.mapper.EntityMapper;

import java.util.List;


public interface TPointChangeRecordMapper extends EntityMapper<TPointChangeRecord> {


    Integer addOne(@Param("tab") Integer tab,@Param("clubId") Integer clubId, @Param("uid") Integer uid,
                   @Param("type") Integer type, @Param("beforePoint") Integer beforePoint,
                   @Param("changePoint") Integer changePoint, @Param("nowPoint") Integer nowPoint,
                   @Param("operator") Integer operator, @Param("activityId") Integer activityId,
                   @Param("index") Integer index, @Param("remarkInfo") String remarkInfo, @Param("changeTime") String changeTime);

    List<TPointChangeRecord> selectChangeRecord(@Param("tab") int tab, @Param("clubId") Integer clubId, @Param("uid") Integer uid, @Param("types") List<Integer> types, @Param("startInex") int startInex, @Param("pageSize") Integer pageSize);

    Integer selectChangeRecordCount(@Param("tab") int tab, @Param("clubId") Integer clubId, @Param("uid") Integer uid, @Param("types") List<Integer> types);
}