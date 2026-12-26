package com.j.joker.mapper;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Param;

/** 不同业务的来源键由服务端选定，游标和筛选先于分页在数据库中执行。 */
public interface DutyMapper {
    record Filter(String kind,String scope,String login,String writer,boolean adminEnabled,boolean financeEnabled,
                  Long before,Long id,String keyword,int limit,LocalDateTime nowLocal,LocalDateTime cutoff24h) {
        private static LocalDateTime bjNow() { return LocalDateTime.now(ZoneId.of("Asia/Shanghai")); }
        public Filter(String kind,String scope,String login,String writer,boolean adminEnabled,boolean financeEnabled,
                      Long before,Long id,String keyword,int limit) {
            this(kind, scope, login, writer, adminEnabled, financeEnabled, before, id, keyword, limit, bjNow(), bjNow().minusHours(24));
        }
        public Filter(String kind,String scope,String login,String writer,boolean adminEnabled,boolean financeEnabled,Long before,Long id) {
            this(kind, scope, login, writer, adminEnabled, financeEnabled, before, id, "", 26);
        }
    }
    List<Map<String,Object>> pending(Filter filter);
    long countPending(Filter filter);
    Long lockPending(@Param("kind") String kind,@Param("id") long id);

    /** 客服工单与在线会话 SLA 效能统计（零新表，按主键有界与北京时间/epoch 参数防时区偏移）。 */
    List<Map<String, Object>> caseSlaByOperator(@Param("fromSec") long fromSec, @Param("untilSec") long untilSec);
    List<Map<String, Object>> caseSlaByCategory(@Param("fromSec") long fromSec, @Param("untilSec") long untilSec);
    List<Map<String, Object>> caseSlaBySource(@Param("fromSec") long fromSec, @Param("untilSec") long untilSec);
    List<Map<String, Object>> caseAgingBuckets();
    List<Map<String, Object>> urgentOpenCases();
    List<Map<String, Object>> caseEventWorkloadByOperator(@Param("sinceLocal") LocalDateTime sinceLocal);
    List<Map<String, Object>> hourlyCaseArrivals(@Param("fromSec") long fromSec, @Param("untilSec") long untilSec);

    List<Map<String, Object>> chatSlaByOperator(@Param("sinceLocal") LocalDateTime sinceLocal,
                                                @Param("cutoff30m") LocalDateTime cutoff30m);
    Map<String, Object> chatBacklogSummary(@Param("cutoff30m") LocalDateTime cutoff30m,
                                           @Param("cutoff24h") LocalDateTime cutoff24h);
    List<Map<String, Object>> chatAgingBuckets(@Param("nowLocal") LocalDateTime nowLocal);
    List<Map<String, Object>> chatMessageWorkloadByOperator(@Param("sinceLocal") LocalDateTime sinceLocal);
    List<Map<String, Object>> hourlyChatPlayerMessages(@Param("sinceLocal") LocalDateTime sinceLocal);

    Map<String, Object> queueBacklogSummary(Filter filter);
    long countCompletedInWindow(@Param("kind") String kind,
                                @Param("fromSec") long fromSec,
                                @Param("sinceLocal") LocalDateTime sinceLocal);
}
