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

    FinanceWorkbench(FlexStore db, FinanceMapper mapper, AgentDailyReports reports, OperationsController access) {
        this.db=db; this.mapper=mapper; this.reports=reports; this.access=access;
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
}
