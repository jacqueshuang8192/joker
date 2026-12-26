package com.j.joker.mapper;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Param;

/**
 * 运营安全治理、职责分离（SoD）、账号卫生与大额派卡复核 SLA 态势只读 Mapper（零新表、全索引查询）。
 */
public interface OpsGovernanceMapper {

    /** 1. 读取所有自定义运营岗位。 */
    List<Map<String, Object>> listRoles(@Param("limit") int limit);

    /** 2. 读取所有自定义运营账号及其岗位关联与安全元数据（不含密码哈希）。 */
    List<Map<String, Object>> listAccounts(@Param("limit") int limit);

    /** 3. 查询指定账号列表在审计表中的最新记录 ID（命中 idx_audit_operator_id(operator_name, id)）。 */
    List<Map<String, Object>> findLatestAuditIdsByOperators(@Param("operators") Collection<String> operators);

    /** 4. 按主键批量读取最新审计时间戳（PK 查询）。 */
    List<Map<String, Object>> lookupAuditTimesByIds(@Param("ids") Collection<Long> ids);

    /** 5. 窗口内按操作人聚合审计态势与北京时间凌晨(00:00-05:59)高危动作（命中 idx_audit_created_id）。 */
    List<Map<String, Object>> aggregateOperatorAuditPosture(
            @Param("fromSec") long fromSec,
            @Param("untilSec") long untilSec,
            @Param("highRiskActions") Collection<String> highRiskActions,
            @Param("exportActions") Collection<String> exportActions);

    /** 6. 读取当前大额派卡复核门槛（PK=1）。 */
    Integer readCardReviewThreshold();

    /** 7. 当前待复核大额派卡积压与超期统计（命中 ix_card_review_queue）。 */
    Map<String, Object> summarizePendingCardReviews(
            @Param("cutoff24hSec") long cutoff24hSec,
            @Param("cutoff72hSec") long cutoff72hSec);

    /** 8. 窗口内大额派卡流转样本（4 分支 UNION ALL 命中 ix_card_review_queue，单窗 5000 条封顶用于精确 P95 与审批对聚合）。 */
    List<Map<String, Object>> listWindowCardIssues(
            @Param("fromSec") long fromSec,
            @Param("untilSec") long untilSec,
            @Param("limit") int limit);
}
