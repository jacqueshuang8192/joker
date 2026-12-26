package com.j.joker.mapper;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 百人场庄家生态、门区下注结构与限红利用率只读 Mapper（严格零新表、MySQL 5.7 兼容、零财务表）。
 * 严禁查询 joker_hundred_round.cards，100% support 安全。
 */
@Mapper
public interface HundredEcologyMapper {

    List<Map<String, Object>> listHundredRooms();

    List<Map<String, Object>> listClosedHundredRounds(@Param("fromMs") long fromMs,
                                                      @Param("untilMs") long untilMs,
                                                      @Param("tid") Integer tid,
                                                      @Param("limit") int limit);

    List<Map<String, Object>> aggregateAreaOrdersByRoundIds(@Param("roundIds") Collection<String> roundIds);

    List<Map<String, Object>> listLiveBankerQueue(@Param("tid") Integer tid);

    List<Map<String, Object>> lookupUsers(@Param("uids") Collection<Long> uids);
}
