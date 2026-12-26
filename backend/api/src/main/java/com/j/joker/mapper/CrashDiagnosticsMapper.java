package com.j.joker.mapper;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Param;

/**
 * 客户端异常与 Lua 崩溃签名聚类诊断只读 Mapper（纯零新表，严格主键有界扫描）。
 */
public interface CrashDiagnosticsMapper {
    List<Map<String, Object>> listRecentMessages(@Param("limit") int limit);

    List<Map<String, Object>> lookupCasesByGameMessageIds(@Param("sourceIds") Collection<Long> sourceIds);

    List<Map<String, Object>> lookupUsersByIds(@Param("uids") Collection<Long> uids);
}
