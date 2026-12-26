package com.j.joker.operations;

import com.j.joker.datasource.FlexStore;
import com.j.joker.mapper.FinanceMapper;
import com.mybatisflex.core.row.Row;
import java.time.LocalDate;
import java.time.ZoneId;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import static com.j.joker.datasource.FlexStore.field;
import static com.j.joker.datasource.FlexStore.select;

/** 北京时间营业日结：每个营业日独立事务，进程重启后从上次提交的位置继续。 */
@Service
public class AgentDailyReports {
    static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Shanghai");
    static final String DAY = "joker_agent_report_day", TOTAL = "joker_agent_report_total", DETAIL = "joker_agent_report_detail";
    private static final String CURSOR = "joker_agent_report_cursor";
    private final FlexStore db;
    private final FinanceMapper mapper;
    private final TransactionTemplate transactions;
    private final boolean pureJava;

    AgentDailyReports(FlexStore db, FinanceMapper mapper, TransactionTemplate transactions,
                      @Value("${JOKER_PURE_JAVA:false}") boolean pureJava) {
        this.db = db;
        this.mapper = mapper;
        this.transactions = transactions;
        this.pureJava = pureJava;
    }

    static long start(LocalDate day) { return day.atStartOfDay(BUSINESS_ZONE).toEpochSecond(); }

    // 多副本通过游标行锁分工；每轮限定补算天数，避免长时间占用调度线程。
    @Scheduled(initialDelay = 30000, fixedDelay = 300000)
    public void catchUp() {
        if (!pureJava) return;
        LocalDate today = LocalDate.now(BUSINESS_ZONE);
        for (int i=0; i<7; i++) {
            boolean generated = Boolean.TRUE.equals(transactions.execute(status -> {
                var cursor = db.one(select(CURSOR, "next_day").where(field("id").eq(1)).forUpdate());
                LocalDate next = LocalDate.parse(cursor.getString("next_day"));
                if (!next.isBefore(today)) return false;
                generate(next, "system", false);
                db.update(CURSOR, Row.of("next_day", next.plusDays(1)), field("id").eq(1));
                return true;
            }));
            if (!generated) break;
        }
    }

    // 自动和手动任务都必须在外层事务中执行；同一天的读者只能看到一份完整结果。
    @org.springframework.transaction.annotation.Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void generate(LocalDate day, String operator, boolean overwrite) {
        mapper.reserveDay(day, operator);
        var filter = field("business_day").eq(day);
        var run = db.one(select(DAY, "generated_at").where(filter).forUpdate());
        if (!overwrite && run.get("generated_at") != null) return;
        db.delete(TOTAL, filter);
        db.delete(DETAIL, filter);
        mapper.buildDetail(day, start(day), start(day.plusDays(1)),
                day.atStartOfDay(), day.plusDays(1).atStartOfDay());
        mapper.buildTotal(day);
        db.update(DAY, Row.of("generated_by",operator).set("generated_at",com.mybatisflex.core.query.QueryMethods.now()),filter);
    }
}
