package com.j.joker.mapper;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 玩家账号安全卫生、认证通道故障与多端登录异常雷达只读 Mapper。
 * 严格零新表、MySQL 5.7 兼容、零财务表，且严禁返回任何密码哈希、恢复码哈希、验证码哈希或明文手机号。
 */
@Mapper
public interface PlayerSecurityRadarMapper {

    List<Map<String, Object>> listRecentLoginHistory(@Param("sinceLocal") LocalDateTime sinceLocal, @Param("limit") int limit);

    List<Long> listRecentRegisteredUids(@Param("sinceLocal") LocalDateTime sinceLocal, @Param("limit") int limit);

    List<Map<String, Object>> lookupPlayerSecurityProfiles(@Param("uids") Collection<Long> uids);

    Map<String, Object> summarizeWechatAccounts();

    List<Map<String, Object>> listWechatRelayFlows(@Param("fromSec") long fromSec, @Param("limit") int limit);

    List<Map<String, Object>> listActivePhoneChallenges(@Param("limit") int limit);

    List<Map<String, Object>> listPlayerSecurityAuditEvents(@Param("fromSec") long fromSec, @Param("limit") int limit);
}
