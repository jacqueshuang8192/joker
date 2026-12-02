package com.j.joker.mapper;

import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Param;

/** 不同业务的来源键由服务端选定，游标和筛选先于分页在数据库中执行。 */
public interface DutyMapper {
    record Filter(String kind,String scope,String login,String writer,boolean adminEnabled,boolean financeEnabled,Long before,Long id) {}
    List<Map<String,Object>> pending(Filter filter);
    Long lockPending(@Param("kind") String kind,@Param("id") long id);
}
