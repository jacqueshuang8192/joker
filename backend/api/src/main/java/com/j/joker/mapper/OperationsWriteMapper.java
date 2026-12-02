package com.j.joker.mapper;

import java.math.BigDecimal;
import org.apache.ibatis.annotations.Param;

/** MySQL 原子账务操作。参数由 MyBatis 绑定，事务边界由调用服务控制。 */
public interface OperationsWriteMapper {
    int saveCommissions(@Param("first") int first, @Param("second") int second, @Param("third") int third);
    int syncAgentLinks();
    int reserveIssue(@Param("requestId") String requestId, @Param("operator") String operator,
                     @Param("kind") String kind, @Param("uid") long uid, @Param("agent") long agent,
                     @Param("cards") int cards, @Param("reason") String reason);
    int sharedCardThreshold();
    int creditStock(@Param("id") long id, @Param("cards") int cards);
    int debitStock(@Param("id") long id, @Param("cards") int cards);
    int editOrder(@Param("id") int id, @Param("note") String note, @Param("hidden") boolean hidden,
                  @Param("price") BigDecimal price);
}
