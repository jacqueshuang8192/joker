package com.j.joker.operations;

import com.j.joker.constants.Constants;
import com.j.joker.datasource.FlexStore;
import com.mybatisflex.core.query.QueryWrapper;
import com.mybatisflex.core.row.Row;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import static com.j.joker.datasource.FlexStore.field;
import static com.j.joker.datasource.FlexStore.select;
import static org.springframework.http.HttpStatus.*;

/** 积分商城的线下交付记录，以及按活动隔离的奖池报名名单。 */
@RestController
@RequestMapping("/ops/workbench")
public class RewardOperations {
    private static final String EXCHANGE = "t_exchange_history";
    private static final String ENTRY = "joker_award_pool_entry";
    private static final int PAGE = 50;
    private static final String[] EXCHANGE_COLUMNS = {"id","user_id","goods_name","exchange_code","time",
            "status","fulfilled_by","fulfilled_at"};
    private final OperationsController access;
    private final FlexStore db;

    public RewardOperations(OperationsController access, FlexStore db) {
        this.access = access;
        this.db = db;
    }

    @ModelAttribute
    void noCache(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
    }

    public record Search(String state, Long uid, String code, Long before) {}
    public record Claim(Long id, String code) {}
    public record Redemption(String id, String uid, String goods, String code, String exchangedAt,
                             Integer status, String operator, String fulfilledAt) {}
    public record ExchangePage(List<Redemption> records, boolean more) {}
    public record Entry(String uid, String appliedAt) {}
    public record Roster(long total, List<Entry> records, boolean more) {}

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private static String time(Row row, String field) {
        // Connector/J 将 DATETIME 和 TIMESTAMP 分别映射为 LocalDateTime 和 Timestamp。
        Object value = row.get(field);
        if (value == null) return null;
        return DATE.format(value instanceof LocalDateTime local ? local : ((java.sql.Timestamp)value).toLocalDateTime());
    }

    private static Redemption redemption(Row row) {
        return new Redemption(row.getString("id"), row.getString("user_id"), row.getString("goods_name"),
                row.getString("exchange_code"), time(row, "time"), row.getInt("status"),
                row.getString("fulfilled_by"), time(row, "fulfilled_at"));
    }

    // 查询使用 POST，避免把玩家的兑换码写进反向代理访问日志。
    @PostMapping(value="/redemptions/search", headers="X-Joker-Ops=1", consumes="application/json")
    public ExchangePage redemptions(HttpServletRequest req, @RequestBody Search search) {
        var permissions = access.session(req).permissions();
        if (!permissions.contains("content") && !permissions.contains("fulfill")) throw new ResponseStatusException(FORBIDDEN);
        String state = search.state() == null ? "all" : search.state();
        var q = select(EXCHANGE, EXCHANGE_COLUMNS);
        switch (state) {
            case "pending" -> q.where(field("status").eq(Constants.NOT_SEND));
            case "delivered" -> q.where(field("status").in(Constants.NOT_CONFIRMED, Constants.CONFIRMED));
            case "unknown" -> q.where(field("status").isNull().or(field("status").notIn(0, 1, 2)));
            case "all" -> { }
            default -> throw new ResponseStatusException(BAD_REQUEST, "兑换状态无效");
        }
        if (search.uid() != null) q.and(field("user_id").eq(positive(search.uid())));
        if (search.before() != null) q.and(field("id").lt(positive(search.before())));
        if (search.code() != null) q.and(field("exchange_code").eq(code(search.code())));
        var rows = db.rows(q.orderBy(field("id").desc()).limit(PAGE + 1));
        return new ExchangePage(rows.stream().limit(PAGE).map(RewardOperations::redemption).toList(), rows.size() > PAGE);
    }

    @Transactional
    @PostMapping(value="/redemptions/fulfill", headers="X-Joker-Ops=1", consumes="application/json")
    public Redemption fulfill(HttpServletRequest req, @RequestBody Claim claim) {
        String who = access.permit(req, "fulfill");
        if ((claim.id() == null) == (claim.code() == null)) {
            throw new ResponseStatusException(BAD_REQUEST, "请选择一个兑换记录或兑换码");
        }
        var key = claim.id() != null ? field("id").eq(positive(claim.id())) : field("exchange_code").eq(code(claim.code()));
        var rows = db.rows(select(EXCHANGE, EXCHANGE_COLUMNS).where(key).orderBy(field("id").asc()).limit(2).forUpdate());
        if (rows.isEmpty()) throw new ResponseStatusException(NOT_FOUND, "未找到兑换记录");
        if (rows.size() > 1) throw new ResponseStatusException(CONFLICT, "历史兑换码重复，请核对玩家和记录编号");
        var row = rows.getFirst();
        Integer status = row.getInt("status");
        if (Constants.NOT_CONFIRMED.equals(status) || Constants.CONFIRMED.equals(status)) return redemption(row);
        if (!Constants.NOT_SEND.equals(status)) throw new ResponseStatusException(CONFLICT, "历史发放状态不明，请先核实");
        long id = row.getLong("id");
        var update = Row.of("status", Constants.NOT_CONFIRMED).set("fulfilled_by", who)
                .set("fulfilled_at", LocalDateTime.now());
        db.update(EXCHANGE, update, field("id").eq(id));
        access.audit(who, "积分兑换核销", Long.toString(id), "玩家 UID " + row.getString("user_id"));
        return redemption(db.one(select(EXCHANGE, EXCHANGE_COLUMNS).where(field("id").eq(id))));
    }

    private static long positive(long n) {
        if (n <= 0) throw new ResponseStatusException(BAD_REQUEST, "编号必须为正整数");
        return n;
    }

    private static String code(String code) {
        var value = code.strip();
        if (value.isEmpty() || value.length() > 255) throw new ResponseStatusException(BAD_REQUEST, "兑换码无效");
        return value;
    }

    private void checkPool(HttpServletRequest req, long pool) {
        access.permit(req, "content");
        if (db.rows(select("joker_award_pool","id").where(field("id").eq(positive(pool)))).isEmpty()) {
            throw new ResponseStatusException(NOT_FOUND, "奖池活动不存在");
        }
    }

    private QueryWrapper entries(long pool, Long uid, Long after) {
        var q = select(ENTRY, "uid", "applied_at").where(field("pool_id").eq(pool));
        if (uid != null) q.and(field("uid").eq(positive(uid)));
        if (after != null) q.and(field("uid").gt(positive(after)));
        return q;
    }

    @Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
    @GetMapping("/pools/{pool}/entries")
    public Roster roster(HttpServletRequest req, @PathVariable long pool, @RequestParam(required=false) Long uid,
                         @RequestParam(required=false) Long after) {
        checkPool(req, pool);
        long total = db.count(entries(pool, null, null));
        var rows = db.rows(entries(pool, uid, after).orderBy(field("uid").asc()).limit(PAGE + 1));
        var records = rows.stream().limit(PAGE).map(r -> new Entry(r.getString("uid"), time(r, "applied_at"))).toList();
        return new Roster(total, records, rows.size() > PAGE);
    }

    // 单次一致性快照中按复合主键分批输出；CSV 仅包含数值编号和服务端格式化的时间。
    @Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
    @GetMapping("/pools/{pool}/entries.csv")
    public void export(HttpServletRequest req, HttpServletResponse res, @PathVariable long pool,
                       @RequestParam(required=false) Long uid) throws IOException {
        checkPool(req, pool);
        if (uid != null) positive(uid);
        res.setContentType("text/csv;charset=UTF-8");
        res.setHeader("Content-Disposition", "attachment; filename=\"pool-" + pool + "-entries.csv\"");
        res.setHeader("X-Content-Type-Options", "nosniff");
        var out = res.getOutputStream();
        out.write("\uFEFF活动编号,玩家UID,报名时间\r\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        Long after = null;
        while (true) {
            var rows = db.rows(entries(pool, uid, after).orderBy(field("uid").asc()).limit(500));
            for (var row : rows) {
                after = row.getLong("uid");
                out.print(pool + "," + after + "," + time(row, "applied_at") + "\r\n");
            }
            if (rows.size() < 500) break;
        }
    }
}
