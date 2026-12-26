package com.j.joker.operations;

import com.j.joker.datasource.FlexStore;
import com.j.joker.mapper.FinanceMapper;
import com.j.joker.service.charge.PaymentChannels;
import com.j.joker.mapper.FinanceMapper.Receipt;
import com.mybatisflex.core.query.QueryWrapper;
import com.mybatisflex.core.row.Row;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.*;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static com.j.joker.datasource.FlexStore.field;
import static com.j.joker.datasource.FlexStore.select;
import static com.j.joker.operations.AgentDailyReports.*;
import static com.mybatisflex.core.query.QueryMethods.now;
import static org.springframework.http.HttpStatus.*;

/** 财务工作台仅读取原始订单和已入账分佣。核查结果与付款、发卡使用独立的存储。 */
@RestController
@RequestMapping("/ops/workbench/finance")
public class FinanceWorkbench {
    private static final String BATCH="joker_recon_batch", ITEM="joker_recon_item";
    private final FlexStore db;
    private final FinanceMapper mapper;
    private final AgentDailyReports reports;
    private final OperationsController access;
    private final AgentLeaderboardService leaderboard;
    private final VipChurnService vipChurn;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private PaymentFunnelService paymentFunnel;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private EconomyBalanceService economyBalance;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private ReconSettlementSlaService reconSla;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private RoomOwnerRebateService roomOwnerRebate;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private AgentHealthService agentHealth;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private FirstPayLifecycleService firstPayLifecycle;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private AgentMemberCardBurnService memberCardBurn;

    FinanceWorkbench(FlexStore db, FinanceMapper mapper, AgentDailyReports reports,
                     OperationsController access, AgentLeaderboardService leaderboard,
                     VipChurnService vipChurn) {
        this.db=db; this.mapper=mapper; this.reports=reports; this.access=access;
        this.leaderboard=leaderboard; this.vipChurn=vipChurn;
    }
    @ModelAttribute void noCache(HttpServletResponse response) { response.setHeader("Cache-Control","no-store"); }

    private static void require(boolean valid,String message) { if(!valid) throw new ResponseStatusException(BAD_REQUEST,message); }
    private static void pastDay(LocalDate day) {
        require(day!=null && !day.isBefore(LocalDate.of(1970,1,1)) && day.isBefore(LocalDate.now(BUSINESS_ZONE)), "请选择已经结束的北京时间营业日");
    }
    private List<Map<String,Object>> page(QueryWrapper query,int page) {
        require(page>=0 && page<=1000000, "页码超出范围");
        return db.list(query.limit(50L*page,51));
    }

    public record ImportRequest(LocalDate day,String channel,String csv) {}
    public record Resolution(String note) {}
    public record Generation(LocalDate day) {}
    public record Attribution(String channel, String evidence) {}
    public record Recheck(String requestId) {}

    /** 两列均不允许逗号、双引号或换行，兼容带 BOM 的 UTF-8 文件及表格软件的带引号单元格。 */
    static List<Receipt> parseBill(String csv) {
        require(csv!=null && csv.length()<=4_000_000, "请上传不超过 4 MB 的渠道账单");
        var lines=csv.strip().replaceFirst("^\uFEFF","").lines().iterator();
        require(lines.hasNext() && cells(lines.next()).equals(List.of("order_no","amount")), "表头应为 order_no,amount");
        var contents=new TreeMap<String,Receipt>();
        int line=1;
        while(lines.hasNext()) {
            String raw=lines.next(); line++;
            if(raw.isBlank()) continue;
            var fields=cells(raw);
            require(fields.size()==2 && fields.getFirst().matches("[A-Za-z0-9_:.\\-]{1,255}")
                    && fields.getLast().matches("(?:0|[1-9][0-9]{0,15})(?:\\.[0-9]{1,2})?"), "第 "+line+" 行单号或金额格式无效");
            var amount=new BigDecimal(fields.getLast()).setScale(2);
            require(amount.signum()>0,"第 "+line+" 行收款金额须大于零");
            var receipt=new Receipt(fields.getFirst(),amount);
            require(contents.put(receipt.orderNo(),receipt)==null,"第 "+line+" 行商户单号重复");
        }
        return List.copyOf(contents.values());
    }
    private static List<String> cells(String raw) {
        return Arrays.stream(raw.split(",",-1)).map(String::strip)
                .map(c->c.length()>=2 && c.startsWith("\"") && c.endsWith("\"") ? c.substring(1,c.length()-1) : c).toList();
    }
    private static MessageDigest sha256() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch(NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
    private static String fingerprint(ImportRequest input,List<Receipt> rows) {
            var digest=sha256();
            digest.update((input.day()+":"+input.channel()+"\n").getBytes(StandardCharsets.UTF_8));
            for(var r:rows) digest.update((r.orderNo()+","+r.amount().toPlainString()+"\n").getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest.digest());
    }
    @PostMapping(value="/batches",headers="X-Joker-Ops=1")
    @Transactional
    public Map<String,Object> upload(HttpServletRequest req,@RequestBody ImportRequest input) {
        String operator=access.permit(req,"financeWrite");
        pastDay(input.day()); require(PaymentChannels.supports(input.channel()),"请选择支持的支付渠道");
        var rows=parseBill(input.csv());
        String batch=fingerprint(input,rows);
        mapper.reserveBatch(batch,input.day(),input.channel(),operator);
        var key=field("id").eq(batch);
        var saved=db.one(select(BATCH,"imported","created_at").where(key).forUpdate());
        if(!saved.getBoolean("imported",false)) {
            long start=start(input.day()),end=start(input.day().plusDays(1));
            // 分块绑定，兼容 MySQL 5.7 每次预编译的参数与报文限制。
            for(int i=0;i<rows.size();i+=200)
                mapper.matchReceipts(batch,input.channel(),rows.subList(i,Math.min(i+200,rows.size())),start,end);
            long issues=complete(batch,input.channel(),start,end,rows.size());
            access.audit(operator,"导入渠道账单",batch,input.day()+" · "+input.channel()+" · 收款 "+rows.size()+" 笔，差异 "+issues+" 笔");
        }
        return Map.of("id",batch,"business_day",input.day().toString(),"channel",input.channel(),"created_at",saved.get("created_at"));
    }
    private long complete(String batch,String channel,long from,long until,int count) {
        mapper.findMissingReceipts(batch,channel,from,until);
        long issues=db.count(select(ITEM,"id").where(field("batch_id").eq(batch)).and(field("result").ne("matched")));
        db.update(BATCH, Row.of("bill_count",count).set("issue_count",issues).set("imported",true),field("id").eq(batch));
        return issues;
    }

    @Transactional
    @PostMapping(value="/batches/{original}/recheck",headers="X-Joker-Ops=1")
    public Map<String,Object> recheck(HttpServletRequest req,@PathVariable String original,@RequestBody Recheck command) {
        String who=access.permit(req,"financeWrite");
        require(original.matches("[0-9a-f]{64}") && command.requestId()!=null &&
                command.requestId().matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}"),"复核批次或请求编号无效");
        var sources=db.rows(select(BATCH,"business_day","channel","bill_count").where(field("id").eq(original)));
        if(sources.isEmpty()) throw new ResponseStatusException(NOT_FOUND,"原账单批次不存在");
        var source=sources.getFirst();
        String channel=source.getString("channel");
        LocalDate day=LocalDate.parse(source.getString("business_day"));
        // 使用独立请求号区分主动复核和网络重试；以原批次保存的渠道行（含零行）为准。
        String batch=HexFormat.of().formatHex(sha256().digest(("recheck:"+original+":"+command.requestId()).getBytes(StandardCharsets.UTF_8)));
        mapper.reserveBatch(batch,day,channel,who);
        var current=db.one(select(BATCH,"imported","created_at").where(field("id").eq(batch)).forUpdate());
        if(!current.getBoolean("imported",false)) {
            long from=start(day),until=start(day.plusDays(1)),after=0;
            while(true) {
                var lines=db.rows(select(ITEM,"id","order_no","bill_amount").where(field("batch_id").eq(original))
                        .and(field("bill_amount").isNotNull()).and(field("id").gt(after)).orderBy(field("id").asc()).limit(200));
                if(lines.isEmpty()) break;
                mapper.matchReceipts(batch,channel,lines.stream().map(line -> new Receipt(line.getString("order_no"),line.getBigDecimal("bill_amount"))).toList(),from,until);
                after=lines.getLast().getLong("id");
            }
            long issues=complete(batch,channel,from,until,source.getInt("bill_count"));
            access.audit(who,"复核渠道账单",batch,"原批次 "+original+" · "+day+" · "+channel+" · 差异 "+issues+" 笔");
        }
        return Map.of("id",batch,"business_day",day.toString(),"channel",channel,"created_at",current.get("created_at"));
    }

    private static void exactOrder(QueryWrapper q,String orderNo) {
        if(!orderNo.isBlank()) {
            var number=field("order_no");
            // 先通过索引缩小范围，再按字节区分商户单号的大小写和历史尾空格。
            q.and(number.eq(orderNo)).and(com.mybatisflex.core.query.QueryMethods.cast(number,"BINARY").eq(orderNo));
        }
    }

    @GetMapping("/unassigned")
    @Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
    public Map<String,Object> unassigned(HttpServletRequest req,@RequestParam(defaultValue="") String orderNo,
                                         @RequestParam(required=false) LocalDate day,@RequestParam(defaultValue="0") int page) {
        access.permit(req,"ledger");
        require(orderNo.length()<=255,"商户单号过长");
        var channel=field("joker_channel");
        var q=select("ims_tporders","orderid","order_no","player_id","price","callback_time")
                .where(field("ordersstatus").eq(1)).and(channel.isNull().or(com.mybatisflex.core.query.QueryMethods.trim(channel).eq("")));
        exactOrder(q,orderNo);
        if(day!=null) q.and(field("callback_time").ge(start(day))).and(field("callback_time").lt(start(day.plusDays(1))));
        long count=db.count(q);
        return Map.of("total",count,"rows",page(q.orderBy(field("orderid").desc()),page));
    }

    /** 导出未归属支付渠道的历史已付订单 CSV（最多导出最近 10000 条，供财务线下补录渠道归属）。 */
    @GetMapping("/unassigned.csv")
    public void exportUnassigned(HttpServletRequest req, HttpServletResponse res,
                                 @RequestParam(defaultValue = "") String orderNo,
                                 @RequestParam(required = false) LocalDate day) throws java.io.IOException {
        String who = access.permit(req, "ledger");
        require(orderNo.length() <= 255, "商户单号过长");
        var channel = field("joker_channel");
        var countQuery = select("ims_tporders", "orderid")
                .where(field("ordersstatus").eq(1))
                .and(channel.isNull().or(com.mybatisflex.core.query.QueryMethods.trim(channel).eq("")));
        exactOrder(countQuery, orderNo);
        if (day != null) countQuery.and(field("callback_time").ge(start(day))).and(field("callback_time").lt(start(day.plusDays(1))));
        long total = db.count(countQuery);
        res.setHeader("X-Export-Limit", "10000");
        if (total > 10_000) res.setHeader("X-Export-Truncated", "true");
        access.auditNewTx(who, "导出未归属渠道订单", day == null ? "all" : day.toString(), "预计导出 " + Math.min(total, 10_000L) + " 条");
        var out = CsvExport.begin(res, "unassigned-orders" + (day == null ? "" : ("-" + day)) + ".csv");
        CsvExport.writeRow(out, "订单编号", "商户单号", "玩家UID", "原始金额(元)", "回调到账时间");
        Integer beforeId = null;
        int exported = 0;
        while (exported < 10_000) {
            var q = select("ims_tporders", "orderid", "order_no", "player_id", "price", "callback_time")
                    .where(field("ordersstatus").eq(1))
                    .and(channel.isNull().or(com.mybatisflex.core.query.QueryMethods.trim(channel).eq("")));
            exactOrder(q, orderNo);
            if (day != null) q.and(field("callback_time").ge(start(day))).and(field("callback_time").lt(start(day.plusDays(1))));
            if (beforeId != null) q.and(field("orderid").lt(beforeId));
            var rows = db.rows(q.orderBy(field("orderid").desc()).limit(500));
            if (rows.isEmpty()) break;
            for (var r : rows) {
                beforeId = r.getInt("orderid");
                long cbSec = r.getLong("callback_time", 0L);
                String paidAt = cbSec > 0
                        ? SupportText.DATE.format(java.time.LocalDateTime.ofInstant(java.time.Instant.ofEpochSecond(cbSec), BUSINESS_ZONE))
                        : "";
                CsvExport.writeRow(out, beforeId, r.getString("order_no"), r.get("player_id"), r.get("price"), paidAt);
                exported++;
                if (exported >= 10_000) break;
            }
            if (rows.size() < 500) break;
        }
    }

    @PostMapping(value="/unassigned/{id}/attribute",headers="X-Joker-Ops=1")
    @Transactional
    public void attribute(HttpServletRequest req,@PathVariable int id,@RequestBody Attribution input) {
        String who=access.permit(req,"financeWrite");
        require(id>0 && PaymentChannels.supports(input.channel()),"请选择有效订单和已接入的支付渠道");
        require(input.evidence()!=null && !input.evidence().isBlank() && input.evidence().length()<=180,"请登记用于确认渠道的凭证编号或核查依据（最多 180 字）");
        var key=field("orderid").eq(id);
        var orders=db.rows(select("ims_tporders","ordersstatus","joker_channel").where(key).forUpdate());
        if(orders.isEmpty()) throw new ResponseStatusException(NOT_FOUND,"订单不存在");
        var order=orders.getFirst();
        if(order.getInt("ordersstatus",0)!=1) throw new ResponseStatusException(CONFLICT,"只可认领已付款订单");
        var existing=order.getString("joker_channel");
        if(input.channel().equals(existing)) return;
        if(existing!=null && !existing.isBlank()) throw new ResponseStatusException(CONFLICT,"该订单已经登记其他渠道");
        db.update("ims_tporders",Row.of("joker_channel",input.channel()),key);
        access.audit(who,"登记历史订单渠道",String.valueOf(id),input.channel()+" · 凭证："+input.evidence().strip());
    }

    @GetMapping("/batches")
    public List<Map<String,Object>> batches(HttpServletRequest req,@RequestParam(required=false) LocalDate day,
                                            @RequestParam(defaultValue="0") int page) {
        access.permit(req,"ledger");
        var q=select(BATCH,"id","business_day","channel","bill_count","issue_count","created_by","created_at");
        if(day!=null) q.where(field("business_day").eq(day));
        return page(q.orderBy(field("created_at").desc(),field("id").desc()),page);
    }
    @GetMapping("/batches/{batch}")
    public List<Map<String,Object>> items(HttpServletRequest req,@PathVariable String batch,
                                          @RequestParam(defaultValue="open") String filter,
                                          @RequestParam(defaultValue="") String orderNo,@RequestParam(defaultValue="0") int page) {
        access.permit(req,"ledger");
        require(Set.of("open","resolved","issues","all").contains(filter) && orderNo.length()<=255,"筛选参数无效");
        var q=select(ITEM,"id","order_no","bill_amount","local_id","local_amount","local_paid_at","local_channel","result",
                "resolution","resolved_by","resolved_at").where(field("batch_id").eq(batch));
        if(!filter.equals("all")) q.and(field("result").ne("matched"));
        if(filter.equals("open")) q.and(field("resolution").isNull());
        if(filter.equals("resolved")) q.and(field("resolution").isNotNull());
        exactOrder(q,orderNo);
        return page(q.orderBy(field("id").asc()),page);
    }
    @PostMapping(value="/items/{id}/resolve",headers="X-Joker-Ops=1")
    @Transactional
    public void resolve(HttpServletRequest req,@PathVariable long id,@RequestBody Resolution input) {
        String who=access.permit(req,"financeWrite");
        require(input.note()!=null && !input.note().isBlank() && input.note().length()<=300,"请填写 1 至 300 字的核查结论");
        var key=field("id").eq(id);
        var rows=db.rows(select(ITEM,"resolution","resolved_by","result","order_no").where(key).forUpdate());
        if(rows.isEmpty()) throw new ResponseStatusException(NOT_FOUND,"账单明细不存在");
        var item=rows.getFirst();
        require(!"matched".equals(item.getString("result")),"该行已经核对一致");
        String note=input.note().strip();
        if(item.getString("resolution")!=null) {
            if(note.equals(item.getString("resolution")) && who.equals(item.getString("resolved_by"))) return;
            throw new ResponseStatusException(CONFLICT,"该差异已经处理");
        }
        db.update(ITEM,Row.of("resolution",note).set("resolved_by",who).set("resolved_at",now()),key);
        access.audit(who,"核查渠道差异",String.valueOf(id),item.getString("order_no")+" · "+note);
    }

    @PostMapping(value="/agent-days",headers="X-Joker-Ops=1")
    @Transactional(isolation=Isolation.READ_COMMITTED)
    public void generate(HttpServletRequest req,@RequestBody Generation input) {
        String actor=access.permit(req,"financeWrite");
        pastDay(input.day());
        reports.generate(input.day(),actor,true);
        access.audit(actor,"补算代理日报",input.day().toString(),"按支付及返佣凭据重新汇总");
    }
    @GetMapping("/agent-days")
    @Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
    public Map<String,Object> totals(HttpServletRequest req,@RequestParam LocalDate day,@RequestParam(required=false) Long agent,
                                     @RequestParam(defaultValue="0") int page) {
        access.permit(req,"ledger");
        var q=select(TOTAL,"agent_id","payer_count","order_count","paid_amount","commission_cents").where(field("business_day").eq(day));
        if(agent!=null) q.and(field("agent_id").eq(agent));
        var run=db.list(select(DAY,"generated_at","generated_by").where(field("business_day").eq(day)));
        return Map.of("runs",run,"rows",page(q.orderBy(field("agent_id").asc()),page));
    }
    @GetMapping("/agent-details")
    public List<Map<String,Object>> details(HttpServletRequest req,@RequestParam LocalDate day,@RequestParam long agent,
                                             @RequestParam(defaultValue="0") int page) {
        access.permit(req,"ledger");
        return page(select(DETAIL,"source_kind","source_id","order_no","player_id","direct_orders","paid_amount","commission_cents")
                .where(field("business_day").eq(day)).and(field("agent_id").eq(agent))
                .orderBy(field("source_kind").asc(),field("source_id").asc()),page);
    }

    /** 导出对账批次核查明细 CSV（默认导出全部异常或按 filter 与单号筛选，最多 10000 条）。 */
    @GetMapping("/batches/{batch}/export.csv")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public void exportBatchItems(HttpServletRequest req, HttpServletResponse res,
                                 @PathVariable String batch,
                                 @RequestParam(defaultValue = "issues") String filter,
                                 @RequestParam(defaultValue = "") String orderNo) throws java.io.IOException {
        String who = access.permit(req, "ledger");
        require(batch != null && batch.matches("[0-9a-f]{64}") && Set.of("open", "resolved", "issues", "all").contains(filter)
                && orderNo.length() <= 255, "筛选参数无效");
        var countQ = select(ITEM, "id").where(field("batch_id").eq(batch));
        if (!filter.equals("all")) countQ.and(field("result").ne("matched"));
        if (filter.equals("open")) countQ.and(field("resolution").isNull());
        if (filter.equals("resolved")) countQ.and(field("resolution").isNotNull());
        exactOrder(countQ, orderNo);
        res.setHeader("X-Export-Limit", "10000");
        if (db.count(countQ) > 10_000) res.setHeader("X-Export-Truncated", "true");
        var out = CsvExport.begin(res, "recon-" + batch.substring(0, 12) + "-" + filter + ".csv");
        CsvExport.writeRow(out, "明细编号", "商户单号", "渠道账单金额", "本地订单编号", "本地金额", "本地到账时间戳", "本地登记渠道", "核对结果", "核查结论", "处理人", "处理时间");
        Long afterId = 0L;
        int exported = 0;
        while (exported < 10_000) {
            var q = select(ITEM, "id", "order_no", "bill_amount", "local_id", "local_amount", "local_paid_at", "local_channel",
                    "result", "resolution", "resolved_by", "resolved_at")
                    .where(field("batch_id").eq(batch)).and(field("id").gt(afterId));
            if (!filter.equals("all")) q.and(field("result").ne("matched"));
            if (filter.equals("open")) q.and(field("resolution").isNull());
            if (filter.equals("resolved")) q.and(field("resolution").isNotNull());
            exactOrder(q, orderNo);
            var rows = db.rows(q.orderBy(field("id").asc()).limit(500));
            if (rows.isEmpty()) break;
            for (var r : rows) {
                if (exported >= 10_000) break;
                afterId = r.getLong("id");
                CsvExport.writeRow(out,
                        afterId,
                        r.getString("order_no"),
                        r.get("bill_amount"),
                        r.get("local_id"),
                        r.get("local_amount"),
                        r.get("local_paid_at"),
                        r.getString("local_channel"),
                        r.getString("result"),
                        r.getString("resolution"),
                        r.getString("resolved_by"),
                        r.get("resolved_at"));
                exported++;
            }
            if (rows.size() < 500) break;
        }
        access.auditNewTx(who, "导出对账明细", batch.substring(0, 12), "filter=" + filter + " · 条数=" + exported);
    }

    /** 财务营收与渠道结构汇总（严格读取原始已付订单 ims_tporders，由数据库双索引有界聚合完成，不受展示改价或隐藏影响）。 */
    @GetMapping("/summary")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String, Object> revenueSummary(HttpServletRequest req,
                                              @RequestParam(required = false) LocalDate from,
                                              @RequestParam(required = false) LocalDate to) {
        access.permit(req, "ledger");
        LocalDate today = LocalDate.now(BUSINESS_ZONE);
        LocalDate endDay = to == null ? today : to;
        LocalDate startDay = from == null ? endDay.minusDays(6) : from;
        require(!startDay.isBefore(LocalDate.of(1970, 1, 1))
                && !endDay.isAfter(today.plusDays(1))
                && !startDay.isAfter(endDay)
                && !startDay.plusDays(92).isBefore(endDay), "汇总区间须为 1970-01-01 至今且不超过 93 天");
        long fromSec = start(startDay);
        long untilSec = start(endDay.plusDays(1));
        Map<String, Object> totals = mapper.summarizeRevenueTotals(fromSec, untilSec);
        BigDecimal totalAmount = decimalValue(totals == null ? null : totals.get("total_amount"));
        long totalOrders = longValue(totals == null ? null : totals.get("total_orders"));
        long uniquePayers = longValue(totals == null ? null : totals.get("unique_payers"));
        List<Map<String, Object>> byChannel = new ArrayList<>();
        for (var row : mapper.summarizeRevenueByChannel(fromSec, untilSec)) {
            byChannel.add(Map.of(
                    "channel", Objects.toString(row.get("channel"), "unassigned"),
                    "orderCount", longValue(row.get("order_count")),
                    "amount", decimalValue(row.get("amount")).setScale(2, java.math.RoundingMode.HALF_UP).toPlainString()));
        }
        List<Map<String, Object>> byCategory = new ArrayList<>();
        for (var row : mapper.summarizeRevenueByCategory(fromSec, untilSec)) {
            byCategory.add(Map.of(
                    "category", Objects.toString(row.get("category"), "unknown"),
                    "orderCount", longValue(row.get("order_count")),
                    "amount", decimalValue(row.get("amount")).setScale(2, java.math.RoundingMode.HALF_UP).toPlainString()));
        }
        var pendingAgg = db.rows(QueryWrapper.create()
                .select(new com.mybatisflex.core.query.RawQueryColumn("COUNT(*) AS cnt"),
                        new com.mybatisflex.core.query.RawQueryColumn("COALESCE(SUM(GREATEST(amount_cents, 0)), 0) AS total_cents"))
                .from("joker_agent_settlement")
                .where(field("state").eq("pending")));
        long pendingSettlements = pendingAgg.isEmpty() ? 0L : pendingAgg.getFirst().getLong("cnt", 0L);
        long pendingSettlementCents = pendingAgg.isEmpty() ? 0L : pendingAgg.getFirst().getLong("total_cents", 0L);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("from", startDay.toString());
        out.put("to", endDay.toString());
        out.put("totalAmount", totalAmount.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString());
        out.put("totalOrders", totalOrders);
        out.put("uniquePayers", uniquePayers);
        out.put("byChannel", byChannel);
        out.put("byCategory", byCategory);
        out.put("pendingSettlements", pendingSettlements);
        out.put("pendingSettlementYuan", BigDecimal.valueOf(pendingSettlementCents, 2).toPlainString());
        return out;
    }

    private static BigDecimal decimalValue(Object raw) {
        if (raw == null) return BigDecimal.ZERO;
        if (raw instanceof BigDecimal bd) return bd;
        if (raw instanceof Number n) return BigDecimal.valueOf(n.doubleValue());
        return new BigDecimal(raw.toString());
    }

    private static long longValue(Object raw) {
        return raw instanceof Number n ? n.longValue() : 0L;
    }

    /** 财务查询代理分佣结算申请队列（支持按状态与代理编号过滤）。 */
    @GetMapping("/agent-settlements")
    public List<Map<String, Object>> listAgentSettlements(HttpServletRequest req,
                                                          @RequestParam(defaultValue = "pending") String state,
                                                          @RequestParam(required = false) Long agentId,
                                                          @RequestParam(defaultValue = "0") int page) {
        access.permit(req, "ledger");
        require(Set.of("pending", "approved", "rejected", "all").contains(state), "结算状态筛选无效");
        require(agentId == null || agentId > 0, "代理编号无效");
        var q = QueryWrapper.create()
                .select(
                        field("joker_agent_settlement.id").as("id"),
                        field("joker_agent_settlement.agent_id").as("agent_id"),
                        field("ims_tpuser.username").as("agent_username"),
                        field("ims_tpuser.userid").as("agent_uid"),
                        field("joker_agent_settlement.request_id").as("request_id"),
                        field("joker_agent_settlement.amount_cents").as("amount_cents"),
                        field("joker_agent_settlement.settle_kind").as("settle_kind"),
                        field("joker_agent_settlement.cards_granted").as("cards_granted"),
                        field("joker_agent_settlement.payee_info").as("payee_info"),
                        field("joker_agent_settlement.state").as("state"),
                        field("joker_agent_settlement.reviewer_name").as("reviewer_name"),
                        field("joker_agent_settlement.review_note").as("review_note"),
                        field("joker_agent_settlement.created_at").as("created_at"),
                        field("joker_agent_settlement.reviewed_at").as("reviewed_at"))
                .from("joker_agent_settlement")
                .leftJoin("ims_tpuser").on(field("ims_tpuser.id").eq(field("joker_agent_settlement.agent_id")));
        if (!"all".equals(state)) q.where(field("joker_agent_settlement.state").eq(state));
        if (agentId != null) q.and(field("joker_agent_settlement.agent_id").eq(agentId));
        return page(q.orderBy(field("joker_agent_settlement.id").desc()), page);
    }

    public record SettlementDecision(boolean approve, String note) {}

    /** 财务审批代理分佣提现或分佣兑卡单据：兑卡通过自动入账代理房卡库存，驳回自动退回冻结分佣额度。 */
    @PostMapping(value = "/agent-settlements/{id}/decision", headers = "X-Joker-Ops=1", consumes = "application/json")
    @Transactional
    public void decideAgentSettlement(HttpServletRequest req, @PathVariable long id, @RequestBody SettlementDecision input) {
        String who = access.permit(req, "financeWrite");
        String note = input == null ? null : SupportText.cleanMessage(input.note(), 1, 200);
        require(id > 0 && note != null, "请填写 1 至 200 字的财务审批说明");
        var rows = db.rows(select("joker_agent_settlement",
                "id", "agent_id", "amount_cents", "settle_kind", "cards_granted", "state", "reviewer_name", "review_note")
                .where(field("id").eq(id)).forUpdate());
        if (rows.isEmpty()) throw new ResponseStatusException(NOT_FOUND, "分佣结算单不存在");
        Row item = rows.getFirst();
        String currentState = item.getString("state");
        String targetState = input.approve() ? "approved" : "rejected";
        if (!"pending".equals(currentState)) {
            if (targetState.equals(currentState) && who.equals(item.getString("reviewer_name")) && note.equals(item.getString("review_note"))) {
                return;
            }
            throw new ResponseStatusException(CONFLICT, "该结算单已审批处理");
        }
        long agentId = item.getLong("agent_id");
        long amountCents = Math.max(0L, item.getLong("amount_cents", 0L));
        String kind = item.getString("settle_kind");
        int cardsGranted = Math.max(0, item.getInt("cards_granted", 0));
        var agentRows = db.rows(select("ims_tpuser", "id", "status", "typeid", "cardcount", "settled_commission_cents")
                .where(field("id").eq(agentId)).forUpdate());
        if (agentRows.isEmpty() || agentId <= 1 || agentRows.getFirst().getInt("typeid", 0) != 0) {
            throw new ResponseStatusException(NOT_FOUND, "关联代理账号不存在");
        }
        Row agent = agentRows.getFirst();

        if (input.approve()) {
            if (agent.getInt("status", 0) != 1) {
                throw new ResponseStatusException(CONFLICT, "该代理账号未启用，请先恢复账号状态或驳回结算单");
            }
            if ("stock_exchange".equals(kind) && cardsGranted > 0) {
                int currentCards = Math.max(0, agent.getInt("cardcount", 0));
                int nextCards;
                try {
                    nextCards = Math.addExact(currentCards, cardsGranted);
                } catch (ArithmeticException overflow) {
                    throw new ResponseStatusException(CONFLICT, "代理房卡库存超出上限");
                }
                db.update("ims_tpuser", Row.of("cardcount", nextCards), field("id").eq(agentId));
            }
        } else {
            long currentSettled = Math.max(0L, agent.getLong("settled_commission_cents", 0L));
            long restored = Math.max(0L, currentSettled - amountCents);
            db.update("ims_tpuser", Row.of("settled_commission_cents", restored), field("id").eq(agentId));
        }

        java.time.LocalDateTime reviewedAt = java.time.LocalDateTime.now(BUSINESS_ZONE);
        db.update("joker_agent_settlement",
                Row.of("state", targetState)
                        .set("reviewer_name", who)
                        .set("review_note", note)
                        .set("reviewed_at", reviewedAt),
                field("id").eq(id));
        String actionLabel = input.approve()
                ? ("stock_exchange".equals(kind) ? "审批代理分佣兑卡" : "审批代理分佣提现")
                : "驳回代理分佣结算";
        access.audit(who, actionLabel, String.valueOf(id),
                "代理#" + agentId + " · " + BigDecimal.valueOf(amountCents, 2).toPlainString() + " 元 · " + note);
    }

    /** 导出代理分佣结算审批台账 CSV（支持按审批状态与代理编号筛选）。 */
    @GetMapping("/agent-settlements.csv")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public void exportAgentSettlements(HttpServletRequest req, HttpServletResponse res,
                                       @RequestParam(defaultValue = "all") String state,
                                       @RequestParam(required = false) Long agentId) throws java.io.IOException {
        access.permit(req, "ledger");
        require(Set.of("pending", "approved", "rejected", "all").contains(state), "结算状态筛选无效");
        require(agentId == null || agentId > 0, "代理编号无效");
        var countQ = select("joker_agent_settlement", "id");
        if (!"all".equals(state)) countQ.where(field("state").eq(state));
        if (agentId != null) countQ.and(field("agent_id").eq(agentId));
        res.setHeader("X-Export-Limit", "10000");
        if (db.count(countQ) > 10_000) res.setHeader("X-Export-Truncated", "true");
        var out = CsvExport.begin(res, "agent-settlements-" + state + ".csv");
        CsvExport.writeRow(out, "结算单号", "代理编号", "代理账号", "代理玩家UID", "请求幂等号", "结算类型",
                "结算金额(元)", "兑换房卡数", "收款/套餐说明", "审批状态", "审批人", "审批意见", "申请时间", "审批时间");
        Long beforeId = null;
        int exported = 0;
        while (exported < 10_000) {
            var q = QueryWrapper.create()
                    .select(
                            field("joker_agent_settlement.id").as("id"),
                            field("joker_agent_settlement.agent_id").as("agent_id"),
                            field("ims_tpuser.username").as("agent_username"),
                            field("ims_tpuser.userid").as("agent_uid"),
                            field("joker_agent_settlement.request_id").as("request_id"),
                            field("joker_agent_settlement.amount_cents").as("amount_cents"),
                            field("joker_agent_settlement.settle_kind").as("settle_kind"),
                            field("joker_agent_settlement.cards_granted").as("cards_granted"),
                            field("joker_agent_settlement.payee_info").as("payee_info"),
                            field("joker_agent_settlement.state").as("state"),
                            field("joker_agent_settlement.reviewer_name").as("reviewer_name"),
                            field("joker_agent_settlement.review_note").as("review_note"),
                            field("joker_agent_settlement.created_at").as("created_at"),
                            field("joker_agent_settlement.reviewed_at").as("reviewed_at"))
                    .from("joker_agent_settlement")
                    .leftJoin("ims_tpuser").on(field("ims_tpuser.id").eq(field("joker_agent_settlement.agent_id")));
            if (!"all".equals(state)) q.where(field("joker_agent_settlement.state").eq(state));
            if (agentId != null) q.and(field("joker_agent_settlement.agent_id").eq(agentId));
            if (beforeId != null) q.and(field("joker_agent_settlement.id").lt(beforeId));
            var rows = db.rows(q.orderBy(field("joker_agent_settlement.id").desc()).limit(500));
            if (rows.isEmpty()) break;
            for (var r : rows) {
                beforeId = r.getLong("id");
                String kindLabel = "stock_exchange".equals(r.getString("settle_kind")) ? "兑换房卡库存" : "分佣提现";
                String stateLabel = switch (Objects.toString(r.getString("state"), "")) {
                    case "approved" -> "已通过";
                    case "rejected" -> "已驳回";
                    case "pending" -> "待审批";
                    default -> Objects.toString(r.getString("state"), "");
                };
                CsvExport.writeRow(out,
                        beforeId,
                        r.get("agent_id"),
                        r.getString("agent_username"),
                        r.get("agent_uid"),
                        r.getString("request_id"),
                        kindLabel,
                        BigDecimal.valueOf(r.getLong("amount_cents", 0L), 2).toPlainString(),
                        r.get("cards_granted"),
                        r.getString("payee_info"),
                        stateLabel,
                        r.getString("reviewer_name"),
                        r.getString("review_note"),
                        r.get("created_at"),
                        r.get("reviewed_at"));
                exported++;
                if (exported >= 10_000) break;
            }
            if (rows.size() < 500) break;
        }
        access.auditNewTx(access.session(req).username(), "导出代理结算台账", state,
                "agent=" + (agentId == null ? "全部" : agentId) + " · 条数=" + exported);
    }

    /** 导出指定营业日代理日报汇总 CSV（最多 10000 条）。 */
    @GetMapping("/agent-days.csv")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public void exportAgentDays(HttpServletRequest req, HttpServletResponse res,
                                @RequestParam LocalDate day,
                                @RequestParam(required = false) Long agent) throws java.io.IOException {
        String who = access.permit(req, "ledger");
        var countQ = select(TOTAL, "agent_id").where(field("business_day").eq(day));
        if (agent != null) countQ.and(field("agent_id").eq(agent));
        res.setHeader("X-Export-Limit", "10000");
        if (db.count(countQ) > 10_000) res.setHeader("X-Export-Truncated", "true");
        var out = CsvExport.begin(res, "agent-report-" + day + ".csv");
        CsvExport.writeRow(out, "营业日", "代理编号", "直属付费人数", "直属订单数", "直属付费总额(元)", "应计分佣(分)", "应计分佣(元)");
        Long afterAgent = 0L;
        int exported = 0;
        while (exported < 10_000) {
            var q = select(TOTAL, "agent_id", "payer_count", "order_count", "paid_amount", "commission_cents")
                    .where(field("business_day").eq(day)).and(field("agent_id").gt(afterAgent));
            if (agent != null) q.and(field("agent_id").eq(agent));
            var rows = db.rows(q.orderBy(field("agent_id").asc()).limit(500));
            if (rows.isEmpty()) break;
            for (var r : rows) {
                if (exported >= 10_000) break;
                afterAgent = r.getLong("agent_id");
                long cents = r.getLong("commission_cents", 0L);
                BigDecimal yuan = BigDecimal.valueOf(cents, 2);
                CsvExport.writeRow(out,
                        day.toString(),
                        afterAgent,
                        r.get("payer_count"),
                        r.get("order_count"),
                        r.get("paid_amount"),
                        cents,
                        yuan.toPlainString());
                exported++;
            }
            if (rows.size() < 500) break;
        }
        access.auditNewTx(who, "导出代理营业日报", day.toString(),
                "agent=" + (agent == null ? "全部" : agent) + " · 条数=" + exported);
    }

    /** 代理排行榜与转化漏斗（近 7/30 日 GMV、活跃付费、复购率、绑定转化率及已结/待结分佣）。 */
    @GetMapping("/agent-leaderboard")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String, Object> agentLeaderboard(HttpServletRequest req,
                                                @RequestParam(defaultValue = "7") int days,
                                                @RequestParam(defaultValue = "gmv") String sort,
                                                @RequestParam(required = false) Long parentId,
                                                @RequestParam(defaultValue = "") String key,
                                                @RequestParam(defaultValue = "50") int limit) {
        access.permit(req, "ledger");
        require(limit >= 1 && limit <= 200, "返回条数须在 1 至 200 之间");
        return leaderboard.opsLeaderboard(days, sort, parentId, key, limit);
    }

    /** 导出代理排行榜与转化漏斗 CSV（最多 2000 条并写入独立审计）。 */
    @GetMapping("/agent-leaderboard.csv")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public void exportAgentLeaderboard(HttpServletRequest req, HttpServletResponse res,
                                       @RequestParam(defaultValue = "7") int days,
                                       @RequestParam(defaultValue = "gmv") String sort,
                                       @RequestParam(required = false) Long parentId,
                                       @RequestParam(defaultValue = "") String key) throws java.io.IOException {
        String who = access.permit(req, "ledger");
        Map<String, Object> data = leaderboard.opsLeaderboard(days, sort, parentId, key, 2000);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) data.getOrDefault("rows", List.of());
        var out = CsvExport.begin(res, "agent-leaderboard-" + days + "d.csv");
        leaderboard.writeLeaderboardCsv(out, rows);
        access.auditNewTx(who, "导出代理排行榜", days + "d",
                "sort=" + sort + (parentId != null ? " · parent=" + parentId : "") + " · 条数=" + rows.size());
    }

    /** VIP 高价值玩家留存与流失预警雷达（需要 orders 或 ledger 权限，support-only 严格拒绝）。 */
    @GetMapping("/vip-churn")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String, Object> vipChurn(HttpServletRequest req,
                                        @RequestParam(defaultValue = "14") int inactiveDays,
                                        @RequestParam(defaultValue = "10000") long minPaidCents,
                                        @RequestParam(defaultValue = "365") int lookbackDays,
                                        @RequestParam(defaultValue = "normal") String accountState,
                                        @RequestParam(defaultValue = "50") int limit) {
        access.permitAny(req, "orders", "ledger");
        require(limit >= 1 && limit <= 200, "返回条数须在 1 至 200 之间");
        boolean canViewTickets = access.session(req).permissions().contains("tickets");
        return vipChurn.queryChurn(inactiveDays, minPaidCents, lookbackDays, accountState, limit, canViewTickets);
    }

    /** 导出 VIP 流失预警名单 CSV（最多 500 条并写入独立审计）。 */
    @GetMapping("/vip-churn.csv")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public void exportVipChurn(HttpServletRequest req, HttpServletResponse res,
                               @RequestParam(defaultValue = "14") int inactiveDays,
                               @RequestParam(defaultValue = "10000") long minPaidCents,
                               @RequestParam(defaultValue = "365") int lookbackDays,
                               @RequestParam(defaultValue = "normal") String accountState) throws java.io.IOException {
        String who = access.permitAny(req, "orders", "ledger");
        boolean canViewTickets = access.session(req).permissions().contains("tickets");
        Map<String, Object> data = vipChurn.queryChurn(inactiveDays, minPaidCents, lookbackDays, accountState, 500, canViewTickets);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) data.getOrDefault("rows", List.of());
        var out = CsvExport.begin(res, "vip-churn-" + inactiveDays + "d.csv");
        vipChurn.writeChurnCsv(out, rows, canViewTickets);
        access.auditNewTx(who, "导出VIP流失预警名单", inactiveDays + "d",
                "minPaidCents=" + minPaidCents + " · state=" + accountState + " · 条数=" + rows.size());
    }

    /** 支付转化漏斗、渠道成功率与疑似掉单诊断（严格限定 orders/ledger 权限，support-only 严格拒绝）。 */
    @GetMapping("/payment-funnel")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String, Object> paymentFunnel(HttpServletRequest req,
                                             @RequestParam(defaultValue = "7") int days,
                                             @RequestParam(defaultValue = "") String channel,
                                             @RequestParam(defaultValue = "true") boolean excludeManual,
                                             @RequestParam(defaultValue = "15") int staleMinutes) {
        access.permitAny(req, "ledger", "orders");
        if (paymentFunnel == null) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "支付转化诊断服务未就绪");
        boolean canViewTickets = access.session(req).permissions().contains("tickets");
        return paymentFunnel.analyze(days, channel, excludeManual, staleMinutes, canViewTickets);
    }

    /** 导出支付转化与掉单诊断 CSV。 */
    @GetMapping("/payment-funnel.csv")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public void exportPaymentFunnel(HttpServletRequest req, HttpServletResponse res,
                                    @RequestParam(defaultValue = "7") int days,
                                    @RequestParam(defaultValue = "") String channel,
                                    @RequestParam(defaultValue = "true") boolean excludeManual,
                                    @RequestParam(defaultValue = "15") int staleMinutes,
                                    @RequestParam(defaultValue = "channels") String section) throws java.io.IOException {
        String who = access.permitAny(req, "ledger", "orders");
        if (paymentFunnel == null) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "支付转化诊断服务未就绪");
        PaymentFunnelService.validateCsvSection(section);
        boolean canViewTickets = access.session(req).permissions().contains("tickets");
        Map<String, Object> data = paymentFunnel.analyze(days, channel, excludeManual, staleMinutes, canViewTickets);
        var out = CsvExport.begin(res, "payment-funnel-" + section + "-" + days + "d.csv");
        paymentFunnel.writeCsv(out, section, data);
        access.auditNewTx(who, "导出支付转化与掉单诊断", section + "/" + days + "d",
                "channel=" + (channel.isBlank() ? "all" : channel) + " · excludeManual=" + excludeManual);
    }

    /** 全服虚拟经济资产负债与产消监控（严格限定 ledger 财务账务权限，support-only 严格拒绝）。 */
    @GetMapping("/economy")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String, Object> economyBalance(HttpServletRequest req,
                                              @RequestParam(defaultValue = "7") int days,
                                              @RequestParam(defaultValue = "gold") String whaleKind,
                                              @RequestParam(defaultValue = "false") boolean refresh) {
        access.permit(req, "ledger");
        if (economyBalance == null) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "虚拟经济监控服务未就绪");
        return economyBalance.snapshot(days, whaleKind, refresh);
    }

    /** 导出虚拟经济产消台账或大户持仓 CSV。 */
    @GetMapping("/economy.csv")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public void exportEconomyBalance(HttpServletRequest req, HttpServletResponse res,
                                     @RequestParam(defaultValue = "7") int days,
                                     @RequestParam(defaultValue = "gold") String whaleKind,
                                     @RequestParam(defaultValue = "flows") String section) throws java.io.IOException {
        String who = access.permit(req, "ledger");
        if (economyBalance == null) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "虚拟经济监控服务未就绪");
        EconomyBalanceService.validateCsvSection(section);
        Map<String, Object> data = economyBalance.snapshot(days, whaleKind, false);
        var out = CsvExport.begin(res, "economy-" + section + "-" + days + "d.csv");
        economyBalance.writeCsv(out, section, data);
        access.auditNewTx(who, "导出虚拟经济产消报表", section + "/" + days + "d", "whaleKind=" + whaleKind);
    }

    /** 渠道对账覆盖率、差异核查 SLA、代理分佣结算积压与房卡库存周转监控（严格仅限 ledger 财务权限，support 严格 403）。 */
    @GetMapping("/recon-sla")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String, Object> reconSettlementSla(HttpServletRequest req,
                                                  @RequestParam(defaultValue = "14") int days,
                                                  @RequestParam(defaultValue = "") String channel,
                                                  @RequestParam(defaultValue = "false") boolean refresh) {
        access.permit(req, "ledger");
        if (reconSla == null) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "对账结算与库存周转服务未就绪");
        return reconSla.analyze(days, channel, refresh);
    }

    /** 导出对账覆盖率、未处理差异、待审结算或代理库存周转 CSV（严格仅限 ledger 财务权限）。 */
    @GetMapping("/recon-sla.csv")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public void exportReconSettlementSla(HttpServletRequest req, HttpServletResponse res,
                                         @RequestParam(defaultValue = "14") int days,
                                         @RequestParam(defaultValue = "") String channel,
                                         @RequestParam(defaultValue = "coverage") String section) throws java.io.IOException {
        String who = access.permit(req, "ledger");
        if (reconSla == null) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "对账结算与库存周转服务未就绪");
        ReconSettlementSlaService.validateCsvSection(section);
        Map<String, Object> data = reconSla.analyze(days, channel, false);
        var out = CsvExport.begin(res, "recon-sla-" + section.strip() + "-" + days + "d.csv");
        reconSla.writeCsv(out, section, data);
        access.auditNewTx(who, "导出对账结算与库存周转报表", section.strip() + "/" + days + "d",
                "channel=" + (channel.isBlank() ? "all" : channel.strip()));
    }

    /** 房主返利 ROI、筹码买入兑回留存与未领收益负债中心（严格仅限 ledger 财务权限，support 严格 403）。 */
    @GetMapping("/rebate-yield")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String, Object> roomOwnerRebateYield(HttpServletRequest req,
                                                    @RequestParam(defaultValue = "30") int days,
                                                    @RequestParam(defaultValue = "false") boolean refresh) {
        access.permit(req, "ledger");
        if (roomOwnerRebate == null) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "房主返利与筹码留存服务未就绪");
        return roomOwnerRebate.analyze(days, refresh);
    }

    /** 导出房主返利与筹码留存报表 CSV（严格仅限 ledger 财务权限）。 */
    @GetMapping("/rebate-yield.csv")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public void exportRoomOwnerRebateYield(HttpServletRequest req, HttpServletResponse res,
                                           @RequestParam(defaultValue = "30") int days,
                                           @RequestParam(defaultValue = "daily") String section) throws java.io.IOException {
        String who = access.permit(req, "ledger");
        if (roomOwnerRebate == null) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "房主返利与筹码留存服务未就绪");
        RoomOwnerRebateService.validateCsvSection(section);
        Map<String, Object> data = roomOwnerRebate.analyze(days, false);
        var out = CsvExport.begin(res, "rebate-yield-" + section.strip() + "-" + days + "d.csv");
        roomOwnerRebate.writeCsv(out, section, data);
        access.auditNewTx(who, "导出房主返利与筹码留存报表", section.strip() + "/" + days + "d", "days=" + days);
    }

    /** 代理网络留存衰减、冷启动漏斗与三级分佣结构效率分析（严格限定 agents/ledger 权限，support 严格 403）。 */
    @GetMapping("/agent-health")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String, Object> agentHealth(HttpServletRequest req,
                                           @RequestParam(defaultValue = "14") int days,
                                           @RequestParam(defaultValue = "all") String lifecycle,
                                           @RequestParam(required = false) Long parentId,
                                           @RequestParam(defaultValue = "false") boolean refresh) {
        access.permitAny(req, "agents", "ledger");
        if (agentHealth == null) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "代理网络健康分析服务未就绪");
        return agentHealth.analyzeOps(days, lifecycle, parentId, refresh);
    }

    /** 导出代理网络留存衰减、冷启动或三级分佣效率 CSV（严格限定 agents/ledger 权限）。 */
    @GetMapping("/agent-health.csv")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public void exportAgentHealth(HttpServletRequest req, HttpServletResponse res,
                                  @RequestParam(defaultValue = "14") int days,
                                  @RequestParam(defaultValue = "all") String lifecycle,
                                  @RequestParam(required = false) Long parentId,
                                  @RequestParam(defaultValue = "lifecycle") String section) throws java.io.IOException {
        String who = access.permitAny(req, "agents", "ledger");
        if (agentHealth == null) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "代理网络健康分析服务未就绪");
        AgentHealthService.validateCsvSection(section);
        Map<String, Object> data = agentHealth.analyzeOps(days, lifecycle, parentId, false);
        var out = CsvExport.begin(res, "agent-health-" + section.strip() + "-" + days + "d.csv");
        agentHealth.writeCsv(out, section, data, true);
        access.auditNewTx(who, "导出代理留存衰减与分佣效率报表", section.strip() + "/" + days + "d",
                "lifecycle=" + lifecycle + (parentId == null ? "" : (" · parent=" + parentId)));
    }

    /** 玩家首充破冰转化路径、复购周期与商品阶梯升级洞察（严格限定 orders/ledger 权限，support 严格 403）。 */
    @GetMapping("/first-pay-lifecycle")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String, Object> firstPayLifecycle(HttpServletRequest req,
                                                 @RequestParam(defaultValue = "30") int days,
                                                 @RequestParam(defaultValue = "all") String origin,
                                                 @RequestParam(defaultValue = "false") boolean refresh) {
        access.permitAny(req, "orders", "ledger");
        if (firstPayLifecycle == null) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "首充破冰与阶梯升级分析服务未就绪");
        return firstPayLifecycle.analyze(days, origin, refresh);
    }

    /** 导出玩家首充破冰与商品阶梯升级报表 CSV（严格限定 orders/ledger 权限）。 */
    @GetMapping("/first-pay-lifecycle.csv")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public void exportFirstPayLifecycle(HttpServletRequest req, HttpServletResponse res,
                                        @RequestParam(defaultValue = "30") int days,
                                        @RequestParam(defaultValue = "all") String origin,
                                        @RequestParam(defaultValue = "icebreakerSkus") String section) throws java.io.IOException {
        String who = access.permitAny(req, "orders", "ledger");
        if (firstPayLifecycle == null) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "首充破冰与阶梯升级分析服务未就绪");
        FirstPayLifecycleService.validateCsvSection(section);
        Map<String, Object> data = firstPayLifecycle.analyze(days, origin, false);
        var out = CsvExport.begin(res, "first-pay-lifecycle-" + section.strip() + "-" + days + "d.csv");
        firstPayLifecycle.writeCsv(out, section, data);
        access.auditNewTx(who, "导出玩家首充转化与商品阶梯升级报表", section.strip() + "/" + days + "d",
                "origin=" + origin);
    }

    /** 代理直属会员房卡耗损、活跃补卡商机与派卡动销诊断（运营视角，限定 agents/ledger 权限，support 严格 403）。 */
    @GetMapping("/agent-member-burn")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String, Object> agentMemberCardBurn(HttpServletRequest req,
                                                   @RequestParam(defaultValue = "14") int days,
                                                   @RequestParam(required = false) Long agentId,
                                                   @RequestParam(defaultValue = "false") boolean refresh) {
        access.permitAny(req, "agents", "ledger");
        if (memberCardBurn == null) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "代理会员耗卡与派卡动销服务未就绪");
        return memberCardBurn.analyzeOps(days, agentId, refresh);
    }

    /** 导出代理会员房卡耗损与派卡动销诊断 CSV（限定 agents/ledger 权限）。 */
    @GetMapping("/agent-member-burn.csv")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public void exportAgentMemberCardBurn(HttpServletRequest req, HttpServletResponse res,
                                          @RequestParam(defaultValue = "14") int days,
                                          @RequestParam(required = false) Long agentId,
                                          @RequestParam(defaultValue = "topAgents") String section) throws java.io.IOException {
        String who = access.permitAny(req, "agents", "ledger");
        if (memberCardBurn == null) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "代理会员耗卡与派卡动销服务未就绪");
        AgentMemberCardBurnService.validateCsvSection(section, true);
        Map<String, Object> data = memberCardBurn.analyzeOps(days, agentId, false);
        var out = CsvExport.begin(res, "agent-member-burn-" + section.strip() + "-" + days + "d.csv");
        memberCardBurn.writeCsv(out, section, data, true);
        access.auditNewTx(who, "导出代理会员房卡耗损与派卡动销诊断", section.strip() + "/" + days + "d",
                agentId == null ? "all" : ("agent=" + agentId));
    }
}
