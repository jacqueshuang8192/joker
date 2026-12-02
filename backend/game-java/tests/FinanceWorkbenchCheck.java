import com.j.joker.game.niuniu.util.Json;
import java.net.http.HttpClient;
import java.sql.Connection;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 一次性 MySQL 的真实 API 回归，核对业务日边界、账单差异、账务只读与日报幂等。 */
public class FinanceWorkbenchCheck {
    private static final String ROOT="workbench/finance/";
    private static final LocalDate DAY=LocalDate.of(2001,2,3);
    private static final ZoneId ZONE=ZoneId.of("Asia/Shanghai");
    private static final long START=DAY.atStartOfDay(ZONE).toEpochSecond();
    private static final long END=DAY.plusDays(1).atStartOfDay(ZONE).toEpochSecond();

    private static void check(boolean success,String reason) { if(!success)throw new AssertionError(reason); }
    private static String get(HttpClient client,String url,int status)throws Exception {return WorkbenchCheck.get(client,ROOT+url,status);}
    private static String post(HttpClient client,String url,Object params,int status)throws Exception {return WorkbenchCheck.post(client,ROOT+url,params,status);}
    private static Map<String,Object> bill(String csv) {return Map.of("csv",csv,"channel","qilin","day",DAY.toString());}

    private static void seedOrder(Connection db,String suffix,String channel,int state,long callback,int agent)throws Exception {
        HallOperationsCheck.sql(db,"INSERT INTO ims_tporders(order_no,player_id,parentid,price,ordersstatus,callback_time,joker_channel) VALUES(?,801,?,12.5,?,?,?)",
                "FIN-"+suffix,agent,state,callback,channel);
    }
    private static void permissions(HttpClient admin,Connection db)throws Exception {
        WorkbenchCheck.post(admin,"access/roles",Map.of("title","财务只读回归","permissions",List.of("ledger")),200);
        long id=HallOperationsCheck.value(db,"SELECT id FROM joker_ops_role WHERE title='财务只读回归'");
        String password=UUID.randomUUID().toString();
        WorkbenchCheck.post(admin,"access/accounts",Map.of("login","finro_test","roleId",id,"password",password,"enabled",true),200);
        var reader=OperationsCheck.client();
        WorkbenchCheck.post(reader,"login",Map.of("username","finro_test","password",password),200);
        get(reader,"batches",200);
        post(reader,"batches",bill("order_no,amount"),403);
        get(reader,"unassigned",200);
        post(reader,"unassigned/1/attribute",Map.of("channel","qilin","evidence","对账单"),403);
        post(reader,"batches/"+"0".repeat(64)+"/recheck",Map.of("requestId",UUID.randomUUID().toString()),403);
        post(reader,"items/1/resolve",Map.of("note","已核实"),403);
        post(reader,"agent-days",Map.of("day",DAY.toString()),403);
    }
    private static void attribution(HttpClient finance,Connection db)throws Exception {
        LocalDate historical=DAY.minusDays(2);
        long timestamp=historical.atStartOfDay(ZONE).toEpochSecond();
        seedOrder(db,"UNASSIGNED",null,1,timestamp,1);
        seedOrder(db,"OPEN",null,0,timestamp,1);
        long id=HallOperationsCheck.value(db,"SELECT orderid FROM ims_tporders WHERE order_no='FIN-UNASSIGNED'");
        long pending=HallOperationsCheck.value(db,"SELECT orderid FROM ims_tporders WHERE order_no='FIN-OPEN'");
        String listing=get(finance,"unassigned?day="+historical,200);
        check(listing.contains("FIN-UNASSIGNED") && !listing.contains("FIN-OPEN"),"历史已付款待归属范围");
        var input=Map.of("day",historical.toString(),"channel","qilin","csv","order_no,amount");
        String first=(String)Json.parseObject(post(finance,"batches",input,200)).get("id");
        String original="batches/"+first;
        check(get(finance,original+"?filter=all",200).equals("[]"),"初次零收款快照");

        var attribution=Map.of("channel","qilin","evidence","核对银行回执 FIN-202");
        String assign="unassigned/"+id+"/attribute";
        post(finance,"unassigned/"+pending+"/attribute",attribution,409);
        post(finance,assign,Map.of("channel","fake","evidence","test"),400);
        post(finance,assign,Map.of("channel","qilin","evidence",""),400);
        post(finance,assign,attribution,200);
        post(finance,assign,attribution,200);
        post(finance,assign,Map.of("channel","biqi","evidence","其他凭证"),409);
        check(!get(finance,"unassigned?day="+historical,200).contains("FIN-UNASSIGNED"),"已归属订单仍在待办队列");
        check(HallOperationsCheck.value(db,"SELECT COUNT(*) FROM joker_ops_audit WHERE action='登记历史订单渠道' AND subject='"+id+"' AND detail LIKE '%FIN-202%'")==1,"渠道登记重复或未留痕");

        check(first.equals(Json.parseObject(post(finance,"batches",input,200)).get("id")),"重复上传不应替换旧快照");
        var recheck=Map.of("requestId",UUID.randomUUID().toString());
        String next=(String)Json.parseObject(post(finance,original+"/recheck",recheck,200)).get("id");
        check(!next.equals(first) && next.equals(Json.parseObject(post(finance,original+"/recheck",recheck,200)).get("id")),"显式复核未生成幂等的新批次");
        String fresh=get(finance,"batches/"+next+"?filter=open",200);
        check(fresh.contains("FIN-UNASSIGNED") && fresh.contains("missing_receipt") && get(finance,original+"?filter=all",200).equals("[]"),"复核应反映新归属而保留原快照");
        check(HallOperationsCheck.value(db,"SELECT COUNT(*) FROM joker_ops_audit WHERE action='复核渠道账单' AND subject='"+next+"' AND detail LIKE '%"+first+"%'")==1,"复核缺少原批次关联");
    }
    public static void main(String[] args)throws Exception {
        var finance=OperationsCheck.login("finance");
        get(OperationsCheck.client(),"batches",401);
        get(OperationsCheck.login("support"),"batches",403);
        try(var db=VariantsWireCheck.db()) {
            permissions(OperationsCheck.login("admin"),db);
            attribution(finance,db);
            seedOrder(db,"OK","qilin",1,START,773201);
            seedOrder(db,"AMOUNT","qilin",1,END-1,773201);
            seedOrder(db,"PENDING","qilin",0,0,773201);
            seedOrder(db,"MISSED","qilin",1,START+1,773202);
            seedOrder(db,"NEXT","qilin",1,END,773201);
            seedOrder(db,"CHANNEL","biqi",1,START+1,773201);
            seedOrder(db,"DUP","qilin",1,START+1,1);
            seedOrder(db,"DUP","qilin",1,START+2,1);
            long order=HallOperationsCheck.value(db,"SELECT orderid FROM ims_tporders WHERE order_no='FIN-OK'");
            HallOperationsCheck.sql(db,"INSERT INTO ims_tpcard(joker_order_id,userid,money,agentid,agentincome,parentid,parentincome,grandparentid,surplus) VALUES(?,801,1250,773201,150,773202,50,1,1050)",order);
            HallOperationsCheck.sql(db,"INSERT INTO joker_ops_order_edit(order_id,hidden,note) VALUES(?,1,'隐去展示')",order);

            var rows=List.of("FIN-OK,12.50","FIN-AMOUNT,11.11","FIN-PENDING,12.50","FIN-NEXT,12.50",
                    "FIN-CHANNEL,12.50","FIN-UNKNOWN,5.00","FIN-DUP,12.50");
            String header="order_no,amount\n";
            String batch=(String)Json.parseObject(post(finance,"batches",bill(header+String.join("\n",rows)),200)).get("id");
            String duplicate=(String)Json.parseObject(post(finance,"batches",bill("\uFEFF"+header+String.join("\r\n",rows.reversed())),200)).get("id");
            check(batch.equals(duplicate),"账单重复导入");
            post(finance,"batches",bill(header+"ABC,20\nABC,20"),400);
            String details=get(finance,"batches/"+batch+"?filter=all",200);
            for(String result:List.of("matched","missing_order","missing_receipt","unpaid","channel","date","amount","ambiguous"))
                check(details.contains("\"result\":\""+result+"\""),"缺少对账结果 "+result);
            check(((List<?>)Json.parse(details)).size()==8,"逐笔对账数量");
            String diff=get(finance,"batches/"+batch+"?filter=open&orderNo=FIN-AMOUNT",200);
            long item=((Number)((Map<?,?>)((List<?>)Json.parse(diff)).getFirst()).get("id")).longValue();
            post(finance,"items/"+item+"/resolve",Map.of("note","已和渠道确认金额"),200);
            post(finance,"items/"+item+"/resolve",Map.of("note","已和渠道确认金额"),200);
            post(finance,"items/"+item+"/resolve",Map.of("note","覆盖其他结论"),409);
            check(get(finance,"batches/"+batch+"?filter=resolved",200).contains("已和渠道确认金额"),"核查结论不可追溯");
            check(HallOperationsCheck.value(db,"SELECT COUNT(*) FROM ims_tporders WHERE order_no='FIN-AMOUNT' AND price=12.5 AND ordersstatus=1")==1,"账单核查改写了原账");

            for(int pass=0;pass<2;pass++)post(finance,"agent-days",Map.of("day",DAY.toString()),200);
            check(HallOperationsCheck.value(db,"SELECT COUNT(*) FROM joker_agent_report_total WHERE business_day='2001-02-03' AND agent_id=773201 AND order_count=3 AND payer_count=1 AND paid_amount=37.50 AND commission_cents=150")==1,"直属到账或分佣重复");
            check(HallOperationsCheck.value(db,"SELECT COUNT(*) FROM joker_agent_report_total WHERE business_day='2001-02-03' AND agent_id=773202 AND order_count=1 AND paid_amount=12.50 AND commission_cents=50")==1,"上级返佣不应放大充值额");
            check(get(finance,"agent-days?day="+DAY+"&agent=773201",200).contains("37.5"),"代理日报查询");
            String evidence=get(finance,"agent-details?day="+DAY+"&agent=773201",200);
            check(evidence.contains("FIN-OK") && !evidence.contains("FIN-NEXT") && !evidence.contains("FIN-PENDING"),"营业日与已付凭据");
            post(finance,"agent-days",Map.of("day",LocalDate.now(ZONE).toString()),400);
            // CI 首次启动时迁移将游标置于上一营业日，自动任务在启动后 30 秒首次运行。
            LocalDate yesterday=LocalDate.now(ZONE).minusDays(1);
            String automatic="SELECT COUNT(*) FROM joker_agent_report_day WHERE business_day='"+yesterday+"' AND generated_by='system' AND generated_at IS NOT NULL";
            for(int attempt=0;attempt<25 && HallOperationsCheck.value(db,automatic)==0;attempt++)Thread.sleep(2000);
            check(HallOperationsCheck.value(db,automatic)==1,"自动日报未生成");
            check(HallOperationsCheck.value(db,"SELECT COUNT(*) FROM joker_agent_report_cursor WHERE next_day>'"+yesterday+"'")==1,"自动补算游标未推进");
            exactOrderNumbers(finance,db);
        }
        System.out.println("已验证支付对账、差异登记、财务只读权限、自动日报、重复补算和订单回溯。");
    }

    private static void exactOrderNumbers(HttpClient finance, Connection db) throws Exception {
        LocalDate day = LocalDate.of(2002,5,7);
        long callback = day.atStartOfDay(ZONE).toEpochSecond() + 60;
        for (String suffix : List.of("Exact-Upper", "exact-upper", "Exact-Pad ")) {
            seedOrder(db,suffix,"qilin",1,callback,773299);
        }
        String csv = "order_no,amount\nFIN-Exact-Upper,12.50\nFIN-exact-upper,12.50\nFIN-Exact-Pad,12.50";
        var input = Map.of("csv",csv,"channel","qilin","day",day.toString());
        String batch = (String) Json.parseObject(post(finance,"batches",input,200)).get("id");
        var expected = Map.of("FIN-Exact-Upper","matched","FIN-exact-upper","matched",
                "FIN-Exact-Pad","missing_order","FIN-Exact-Pad ","missing_receipt");
        for (var entry : expected.entrySet()) {
            String encoded = java.net.URLEncoder.encode(entry.getKey(),java.nio.charset.StandardCharsets.UTF_8);
            var rows = (List<?>) Json.parse(get(finance,"batches/"+batch+"?filter=all&orderNo="+encoded,200));
            check(rows.size()==1,"商户单号应精确命中一行 ["+entry.getKey()+"]");
            var row = (Map<?,?>) rows.getFirst();
            check(entry.getKey().equals(row.get("order_no")) && entry.getValue().equals(row.get("result")),
                    "正反向对账的单号或结论不正确："+row);
        }
    }
}
