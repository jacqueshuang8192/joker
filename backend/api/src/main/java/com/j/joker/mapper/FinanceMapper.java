package com.j.joker.mapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.apache.ibatis.annotations.Param;

/** 批量匹配、跨账本汇总和并发占位使用具名 SQL，普通查询由 Flex 构造。 */
public interface FinanceMapper {
    record Receipt(String orderNo, BigDecimal amount) {}
    void reserveBatch(@Param("batch") String batch, @Param("day") LocalDate day,
                      @Param("channel") String channel, @Param("operator") String operator);
    void matchReceipts(@Param("batch") String batch, @Param("channel") String channel, @Param("rows") List<Receipt> rows,
                       @Param("start") long start, @Param("end") long end);
    void findMissingReceipts(@Param("batch") String batch, @Param("channel") String channel,
                             @Param("start") long start, @Param("end") long end);
    void reserveDay(@Param("day") LocalDate day, @Param("operator") String operator);
    void buildDetail(@Param("day") LocalDate day, @Param("start") long start, @Param("end") long end);
    void buildTotal(@Param("day") LocalDate day);
}
