package com.j.joker.operations;

import com.j.joker.datasource.FlexStore;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
    static final Map<String,String> ISSUES = Map.of("房卡direct", "房卡直接派发", "房卡stock", "代理库存充值", "房卡agent", "从代理库存派发");
    /** 高危操作动作集合，供风控异常雷达与审计高危预设快捷筛选共用。 */
    static final Set<String> HIGH_RISK_ACTIONS = Set.of(
            "保存运营账号", "保存岗位", "删除岗位", "删除账号", "撤销运营会话",
            "封禁", "解封", "重置密码与恢复码", "解绑玩家微信", "强制玩家下线",
            "房卡direct", "房卡stock", "房卡agent", "房卡直接派发", "代理库存充值", "从代理库存派发",
            "申请大额派卡", "批准大额派卡", "修改派卡复核门槛",
            "更正订单", "删除订单", "审批代理分佣提现", "审批代理分佣兑卡", "驳回代理分佣结算",
            "编辑三级分佣", "重置代理密码", "停用代理账号",
            "渠道设置", "微信登录配置", "注册初始资产", "设置房主返利",
            "登记数据库还原", "删除数据库备份"
    );
    /** 审计动作大类分组映射（含业务领域与跨领域高危预设），供运营人员快速定位审计记录。 */
    static final Map<String, Set<String>> ACTION_CATEGORIES = Map.ofEntries(
            Map.entry("auth_access", Set.of("登录", "修改本人密码", "保存运营账号", "保存岗位", "删除岗位", "删除账号", "撤销运营会话", "修改代理密码", "导出安全治理与权限态势")),
            Map.entry("players", Set.of("封禁", "解封", "初始化用户名", "重置密码与恢复码", "解绑玩家微信", "强制玩家下线", "导出会员列表", "导出VIP流失预警名单", "导出玩家留存与转化队列", "导出玩家关联图谱", "导出玩家账号安全态势报表")),
            Map.entry("cards", Set.of("房卡direct", "房卡stock", "房卡agent", "房卡直接派发", "代理库存充值", "从代理库存派发", "申请大额派卡", "批准大额派卡", "退回大额派卡", "修改派卡复核门槛", "导出大额派卡复核", "导出直属会员补卡商机与派卡动销", "导出代理会员房卡耗损与派卡动销诊断")),
            Map.entry("orders_finance", Set.of("新增待付订单", "更正订单", "删除订单", "导入渠道账单", "复核渠道账单", "登记历史订单渠道", "核查渠道差异", "补算代理日报", "审批代理分佣提现", "审批代理分佣兑卡", "驳回代理分佣结算", "申请分佣提现", "申请分佣兑卡", "导出账务流水查询", "导出未归属渠道订单", "导出对账明细", "导出代理结算台账", "导出代理营业日报", "导出订单台账", "导出代理排行榜", "导出下级业绩排行", "导出代理分佣对账明细", "导出代理沉睡会员召回", "导出VIP流失预警名单", "导出运营趋势数据", "导出代理团队架构", "导出支付转化与掉单诊断", "导出虚拟经济产消报表", "导出玩家留存与转化队列", "导出牌局盈亏与洗分风控", "导出推广归因与渠道漏斗", "导出玩家关联图谱", "导出商城与活动洞察", "导出对账结算与库存周转报表", "导出房主返利与筹码留存报表", "导出代理留存衰减与分佣效率报表", "导出玩家首充转化与商品阶梯升级报表", "导出代理会员房卡耗损与派卡动销诊断")),
            Map.entry("tickets_chat", Set.of("登记工单", "处理工单", "重开工单", "工单认领", "批量认领工单", "批量指派工单", "工单指派", "工单跟进", "工单回复玩家", "反馈转工单", "异常日志转工单", "批量异常日志转工单", "订单转工单", "客服会话转工单", "客服在线回复", "认领客服会话", "转派客服会话", "结束客服会话", "重开客服会话", "导出客服工单", "导出客服会话记录", "导出客服SLA效能报表", "导出客服质量与反馈转化报表", "新增客服快捷回复", "编辑客服快捷回复", "删除客服快捷回复")),
            Map.entry("agents", Set.of("登记代理", "登记下级代理", "通过代理申请", "驳回代理申请", "启用代理账号", "停用代理账号", "重置代理密码", "编辑三级分佣", "同步代理关联", "导出代理列表", "导出代理排行榜", "导出下级业绩排行", "导出代理团队架构", "导出代理分佣对账明细", "导出代理沉睡会员召回", "导出对账结算与库存周转报表", "导出代理留存衰减与分佣效率报表", "导出下级代理健康周报", "导出直属会员补卡商机与派卡动销", "导出代理会员房卡耗损与派卡动销诊断")),
            Map.entry("clubs_rooms", Set.of("清理俱乐部公告", "导出俱乐部成员名册", "导出俱乐部扣费账单", "导出俱乐部保险箱流水", "导出俱乐部健康榜", "导出实时牌桌监控", "导出玩法热度与解散诊断", "导出俱乐部合伙人树与对账", "导出联盟生态与跨俱乐部治理", "导出百人场庄家生态与门区限红报表", "复核好友桌牌谱", "调整百人场参数")),
            Map.entry("content_settings", Set.of("新增内容", "编辑内容", "上下架内容", "删除内容", "创建分享渠道", "删除分享渠道", "导出推广归因与渠道漏斗", "导出商城与活动洞察", "积分兑换核销", "导出积分兑换记录", "导出积分兑换台账", "导出积分兑换分析", "导出奖池报名名单", "渠道设置", "微信登录配置", "客服配置", "修改大厅分享", "注册初始资产", "设置房主返利")),
            Map.entry("system", Set.of("保存测试名单", "移除测试名单", "备份数据库", "备份数据库完成", "备份数据库失败", "校验数据库备份", "登记数据库还原", "取消数据库还原", "删除数据库备份", "认领待办", "交回待办", "值班交接", "导出值班交接单", "导出客户端异常日志", "导出客户端异常聚类诊断", "批量异常日志转工单", "导出经营日报", "导出运营趋势数据", "导出客服SLA效能报表", "导出审计日志", "导出牌局盈亏与洗分风控", "导出玩家关联图谱")),
            Map.entry("high_risk", HIGH_RISK_ACTIONS),
            Map.entry("money_assets", Set.of("房卡direct", "房卡stock", "房卡agent", "房卡直接派发", "代理库存充值", "从代理库存派发", "申请大额派卡", "批准大额派卡", "退回大额派卡", "修改派卡复核门槛", "新增待付订单", "更正订单", "删除订单", "审批代理分佣提现", "审批代理分佣兑卡", "驳回代理分佣结算", "积分兑换核销", "编辑三级分佣", "设置房主返利", "注册初始资产")),
            Map.entry("order_tamper", Set.of("新增待付订单", "更正订单", "删除订单", "登记历史订单渠道")),
            Map.entry("account_security", Set.of("保存运营账号", "保存岗位", "删除岗位", "删除账号", "撤销运营会话", "封禁", "解封", "初始化用户名", "重置密码与恢复码", "解绑玩家微信", "强制玩家下线", "重置代理密码", "停用代理账号", "导出玩家账号安全态势报表")),
            Map.entry("db_danger", Set.of("备份数据库", "备份数据库完成", "备份数据库失败", "校验数据库备份", "登记数据库还原", "取消数据库还原", "删除数据库备份")),
            Map.entry("data_exports", Set.of("导出会员列表", "导出代理列表", "导出账务流水查询", "导出未归属渠道订单", "导出对账明细", "导出代理结算台账", "导出代理营业日报", "导出订单台账", "导出客服工单", "导出客服会话记录", "导出客服SLA效能报表", "导出客服质量与反馈转化报表", "导出大额派卡复核", "导出值班交接单", "导出俱乐部成员名册", "导出俱乐部扣费账单", "导出俱乐部保险箱流水", "导出客户端异常日志", "导出客户端异常聚类诊断", "导出经营日报", "导出运营趋势数据", "导出审计日志", "导出积分兑换记录", "导出积分兑换台账", "导出积分兑换分析", "导出奖池报名名单", "导出代理排行榜", "导出下级业绩排行", "导出代理团队架构", "导出代理分佣对账明细", "导出代理沉睡会员召回", "导出VIP流失预警名单", "导出俱乐部健康榜", "导出实时牌桌监控", "导出玩法热度与解散诊断", "导出支付转化与掉单诊断", "导出虚拟经济产消报表", "导出玩家留存与转化队列", "导出牌局盈亏与洗分风控", "导出推广归因与渠道漏斗", "导出玩家关联图谱", "导出玩家账号安全态势报表", "导出商城与活动洞察", "导出俱乐部合伙人树与对账", "导出安全治理与权限态势", "导出对账结算与库存周转报表", "导出房主返利与筹码留存报表", "导出联盟生态与跨俱乐部治理", "导出代理留存衰减与分佣效率报表", "导出下级代理健康周报", "导出百人场庄家生态与门区限红报表", "导出玩家首充转化与商品阶梯升级报表", "导出直属会员补卡商机与派卡动销", "导出代理会员房卡耗损与派卡动销诊断"))
    );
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
                       @RequestParam(defaultValue="") String category,
                       @RequestParam(defaultValue="") String action, @RequestParam(defaultValue="") String reference,
                       @RequestParam(required=false) Long before) {
        auth.permit(req, "audit");
        return queryPage(start, end, operator, category, action, reference, before);
    }

    private Page queryPage(LocalDate start, LocalDate end, String operator, String category,
                           String action, String reference, Long before) {
        if ((start != null && end != null && start.isAfter(end)) || (before != null && before <= 0)
                || operator.length() > 64 || category.length() > 32 || action.length() > 40 || reference.length() > 120
                || (start != null && start.getYear() > 9999) || (end != null && end.getYear() > 9999)) {
            throw new ResponseStatusException(BAD_REQUEST, "请核对操作日期与筛选条件");
        }
        Set<String> categoryActions = null;
        if (!category.isBlank()) {
            categoryActions = ACTION_CATEGORIES.get(category.strip());
            if (categoryActions == null) {
                throw new ResponseStatusException(BAD_REQUEST, "未知的操作分类");
            }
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
        if (categoryActions != null) q.and(field("action").in(categoryActions));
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
                int sep = detail != null ? detail.lastIndexOf(" · ") : -1;
                if (sep >= 0) {
                    String key = detail.substring(sep + 3);
                    if (REQUEST_ID.matcher(key).matches()) row.put("card_request_id", key);
                }
            } else if ("批准大额派卡".equals(row.get("action"))
                    && row.get("subject") instanceof String subj
                    && REQUEST_ID.matcher(subj).matches()) {
                // 双人复核通过的审计记录以 subject 保存派卡申请单号，直接挂载到账回执查询入口。
                row.put("card_request_id", subj);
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
        auth.permitAny(req, "issue", "issueReview");
        if (!REQUEST_ID.matcher(requestId).matches()) throw new ResponseStatusException(BAD_REQUEST);
        var rows = db.list(select("joker_ops_card_issue","request_id","kind","uid","agent_id","cards","balance_after",
                    "operator_name","reason","created_at","threshold_cards","review_state",
                    "reviewer_name","review_reason","reviewed_at")
                    .where(field("request_id").eq(requestId))
                    .and(field("balance_after").isNotNull()));
        if (rows.isEmpty()) throw new ResponseStatusException(NOT_FOUND,"未找到已到账的派发记录");
        return rows.getFirst();
    }

    /** 导出符合筛选条件的后台审计日志 CSV（最多导出最近 10000 条）。 */
    @GetMapping("/export.csv")
    public void exportCsv(HttpServletRequest req, HttpServletResponse res,
                          @RequestParam(required = false) LocalDate start,
                          @RequestParam(required = false) LocalDate end,
                          @RequestParam(defaultValue = "") String operator,
                          @RequestParam(defaultValue = "") String category,
                          @RequestParam(defaultValue = "") String action,
                          @RequestParam(defaultValue = "") String reference) throws java.io.IOException {
        String who = auth.permit(req, "audit");
        if ((start != null && end != null && start.isAfter(end))
                || operator.length() > 64 || category.length() > 32 || action.length() > 40 || reference.length() > 120
                || (start != null && start.getYear() > 9999) || (end != null && end.getYear() > 9999)) {
            throw new ResponseStatusException(BAD_REQUEST, "请核对操作日期与筛选条件");
        }
        if (!category.isBlank() && !ACTION_CATEGORIES.containsKey(category.strip())) {
            throw new ResponseStatusException(BAD_REQUEST, "未知的操作分类");
        }
        res.setHeader("X-Export-Limit", "10000");
        var out = CsvExport.begin(res, "ops-audit-export.csv");
        CsvExport.writeRow(out, "审计编号", "操作时间", "操作人", "动作", "操作对象", "详情摘要");
        Long before = null;
        int exported = 0;
        while (exported < 10_000) {
            Page page = queryPage(start, end, operator, category, action, reference, before);
            if (page.rows().isEmpty()) break;
            for (var row : page.rows()) {
                Object rawSec = row.get("created_at");
                String ts = "";
                if (rawSec instanceof Number n && n.longValue() > 0) {
                    ts = SupportText.DATE.format(java.time.LocalDateTime.ofInstant(
                            java.time.Instant.ofEpochSecond(n.longValue()), AgentDailyReports.BUSINESS_ZONE));
                }
                CsvExport.writeRow(out,
                        row.get("id"),
                        ts,
                        row.get("operator_name"),
                        row.get("action"),
                        row.get("subject"),
                        row.get("detail"));
                exported++;
                if (exported >= 10_000) break;
            }
            if (page.nextBefore() == null) break;
            before = Long.valueOf(page.nextBefore());
        }
        auth.auditNewTx(who, "导出审计日志", category.isBlank() ? "all" : category.strip(),
                "start=" + start + " · end=" + end + " · 条数=" + exported);
    }
}
