package com.j.joker.operations;

import com.j.joker.datasource.FlexStore;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static com.j.joker.datasource.FlexStore.field;
import static com.j.joker.datasource.FlexStore.select;
import static com.mybatisflex.core.query.QueryMethods.*;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/ops/audit")
public class AuditHistory {
    private static final int PAGE_SIZE = 50;
    private static final Map<String,String> ISSUES = Map.of("房卡direct", "房卡直接派发", "房卡stock", "代理库存充值", "房卡agent", "从代理库存派发");
    private static final Pattern REQUEST_ID = Pattern.compile("[a-zA-Z0-9_-]{12,64}");
    private final OperationsController auth;
    private final FlexStore db;

    AuditHistory(OperationsController auth, FlexStore db) {
        this.auth = auth;
        this.db = db;
    }

    @ModelAttribute void noCache(HttpServletResponse res) {
        res.setHeader("Cache-Control", "no-store");
    }

    record Page(List<Map<String, Object>> rows, String nextBefore) {}

    @GetMapping("/search")
    public Page search(HttpServletRequest req, @RequestParam(required=false) LocalDate start,
                       @RequestParam(required=false) LocalDate end, @RequestParam(defaultValue="") String operator,
                       @RequestParam(defaultValue="") String action, @RequestParam(defaultValue="") String reference,
                       @RequestParam(required=false) Long before) {
        auth.permit(req, "audit");
        if ((start != null && end != null && start.isAfter(end)) || (before != null && before <= 0)
                || operator.length() > 64 || action.length() > 40 || reference.length() > 120
                || (start != null && start.getYear() > 9999) || (end != null && end.getYear() > 9999)) {
            throw new ResponseStatusException(BAD_REQUEST, "请核对操作日期与筛选条件");
        }
        var q = select("joker_ops_audit", "id", "operator_name", "action", "subject", "detail")
            .select(unixTimestamp(field("created_at")).as("created_at"));
        // 营业日以北京时间定义；数据库将起止秒数换为连接时区，避免午夜记录漏查。
        if (start != null) {
            long from = AgentDailyReports.start(start);
            q.and(from > 0 && from <= Integer.MAX_VALUE
                    ? field("created_at").ge(fromUnixTime(number(from))) : unixTimestamp(field("created_at")).ge(from));
        }
        if (end != null) {
            long until = AgentDailyReports.start(end.plusDays(1));
            q.and(until > 0 && until <= Integer.MAX_VALUE
                    ? field("created_at").lt(fromUnixTime(number(until))) : unixTimestamp(field("created_at")).lt(until));
        }
        if (!operator.isBlank()) q.and(field("operator_name").eq(operator.strip()));
        if (!action.isBlank()) {
            var match = field("action").like(literalKey(action));
            for (var label : ISSUES.entrySet()) {
                if (label.getValue().contains(action.strip())) match = match.or(field("action").eq(label.getKey()));
            }
            q.and(match);
        }
        if (!reference.isBlank()) {
            String ref = reference.strip();
            q.and(field("subject").eq(ref).or(field("detail").like(literalKey(ref))));
        }
        if (before != null) q.and(field("id").lt(before));
        var rows = db.list(q.orderBy(field("id").desc()).limit(PAGE_SIZE + 1));
        String next = rows.size() > PAGE_SIZE ? rows.get(PAGE_SIZE - 1).get("id").toString() : null;
        if (next != null) rows.removeLast();
        for (var row : rows) {
            row.put("id", row.get("id").toString());
            if (ISSUES.containsKey(row.get("action"))) {
                row.put("action", ISSUES.get(row.get("action")));
                // 旧派发审计以请求号结尾；仅识别规范的完整编号，避免关联错单。
                String detail = (String) row.get("detail");
                int sep = detail.lastIndexOf(" · ");
                if (sep >= 0) {
                    String key = detail.substring(sep + 3);
                    if (REQUEST_ID.matcher(key).matches()) row.put("card_request_id", key);
                }
            }
        }
        return new Page(rows,next);
    }

    private static String literalKey(String key) {
        return key.strip().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    @GetMapping("/card-receipt")
    public Map<String,Object> cardReceipt(HttpServletRequest req, @RequestParam String requestId) {
        auth.permit(req, "audit");
        auth.permit(req, "issue");
        if (!REQUEST_ID.matcher(requestId).matches()) throw new ResponseStatusException(BAD_REQUEST);
        var rows = db.list(select("joker_ops_card_issue","request_id","kind","uid","agent_id","cards","balance_after",
                    "operator_name","reason","created_at").where(field("request_id").eq(requestId))
                    .and(field("balance_after").isNotNull()));
        if (rows.isEmpty()) throw new ResponseStatusException(NOT_FOUND,"未找到已到账的派发记录");
        return rows.getFirst();
    }
}
