package com.j.joker.mapper;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 客服服务质量、重开/乒乓转派、快捷回复话术采纳与历史反馈/投诉转化漏斗只读 Mapper。
 * 严格零新表、MySQL 5.7 兼容、零财务/订单/代理表（100% support 安全）。
 */
@Mapper
public interface SupportQualityMapper {

    List<Map<String, Object>> listWindowCases(@Param("fromSec") long fromSec, @Param("limit") int limit);

    List<Map<String, Object>> listWindowCaseEvents(@Param("sinceLocal") LocalDateTime sinceLocal, @Param("limit") int limit);

    List<Map<String, Object>> listRecentChatSessions(@Param("sinceLocal") LocalDateTime sinceLocal, @Param("limit") int limit);

    List<Map<String, Object>> listRecentStaffChatMessages(@Param("sinceLocal") LocalDateTime sinceLocal, @Param("limit") int limit);

    List<Map<String, Object>> listQuickReplies(@Param("limit") int limit);

    List<Map<String, Object>> listRecentFeedbackWithCases(@Param("sinceLocal") LocalDateTime sinceLocal, @Param("limit") int limit);

    List<Map<String, Object>> listRecentComplaintsWithCases(@Param("sinceLocal") LocalDateTime sinceLocal, @Param("limit") int limit);

    List<Map<String, Object>> lookupUserIdentities(@Param("uids") Collection<Long> uids);
}
