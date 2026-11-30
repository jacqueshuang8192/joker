import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.concurrent.CompletableFuture;
import java.sql.Connection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import static java.lang.System.out;
import com.j.joker.game.niuniu.util.Json;

/** 只在纯 Java 隔离编排执行，核对岗位撤权、代理数据范围、重复派卡和已结算订单的更正。 */
public class WorkbenchCheck {
    static String get(HttpClient client,String path,int status)throws Exception { return OperationsCheck.call(client,"ops/"+path,null,status); }
    static String post(HttpClient client,String path,Object body,int status)throws Exception { return OperationsCheck.call(client,"ops/"+path,body,status); }
    static void check(boolean ok,String note){if(!ok)throw new AssertionError(note);}

    public static void main(String[] args)throws Exception {
        var admin=OperationsCheck.login("admin");
        var finance=OperationsCheck.login("finance");
        var guest=OperationsCheck.client();
        for(String kind:List.of("members","agents","applications","rebates","agentReports","clubs","unions","clubMembers","promoters","orders","issued","complaints","feedback","articles","tests","games"))
            get(admin,"workbench/reports/"+kind+"?page=0",200);
        get(guest,"workbench/overview",401);get(finance,"workbench/reports/members",403);
        post(finance,"workbench/orders/delete",Map.of("id",1,"note","权限测试"),403);
        try(var db=VariantsWireCheck.db()){
            roles(admin,db);agency(admin,db);order(admin,db);concurrentOrders(admin,db);
        }
        out.println("Verified operations reporting, live access revocation, agency isolation, exactly-once card allocation and paid-order audit.");
    }
    static void roles(HttpClient admin,Connection db)throws Exception{
        var secret=UUID.randomUUID().toString();
        post(admin,"access/roles",Map.of("title","现场核验岗位","permissions",List.of("tickets")),200);
        long role=HallOperationsCheck.value(db,"SELECT id FROM joker_ops_role WHERE title='现场核验岗位'");
        post(admin,"access/accounts",Map.of("login","test_case_user","roleId",role,"password",secret,"enabled",true),200);
        var custom=OperationsCheck.client();
        post(custom,"login",Map.of("username","test_case_user","password",secret),200);
        get(custom,"cases",200);get(custom,"access",403);get(custom,"workbench/reports/orders",403);
        post(admin,"access/roles",Map.of("id",role,"title","现场核验岗位","permissions",List.of("orders")),200);
        get(custom,"cases",403);get(custom,"workbench/reports/orders",200);
        long account=HallOperationsCheck.value(db,"SELECT id FROM joker_ops_account WHERE login='test_case_user'");
        post(admin,"access/roles/delete",Map.of("id",role),409);
        post(admin,"access/accounts/delete",Map.of("id",account),200);
        get(custom,"session",401);post(admin,"access/roles/delete",Map.of("id",role),200);
    }
    static void agency(HttpClient admin,Connection db)throws Exception{
        String password=UUID.randomUUID().toString();
        HallOperationsCheck.sql(db,"INSERT INTO t_user(userid,nick_name,card_count,joker_card_sql,agent_id) VALUES (7321001,'代理',0,1,1),(7321002,'本人会员',17,1,7321001),(7321003,'其他会员',99,1,222)");
        HallOperationsCheck.sql(db,"INSERT INTO ims_tpuser(id,userid,username,password,status,typeid,cardcount,parentid) VALUES (7321001,7321001,'ops_agent_test',MD5(?),1,0,25,1)",password);
        var agency=OperationsCheck.client();
        post(agency,"agency/login",Map.of("username","ops_agent_test","password",password),200);
        get(agency,"session",401);get(agency,"access",401);
        String members=get(agency,"agency/lists/members",200);
        check(members.contains("本人会员")&&!members.contains("其他会员"),"会员归属");
        var id=UUID.randomUUID().toString();
        var issue=Map.of("uid",7321002,"cards",6,"requestId",id,"reason","当面派卡");
        post(agency,"agency/cards",issue,200);post(agency,"agency/cards",issue,200);
        post(agency,"agency/cards",Map.of("uid",7321002,"cards",7,"requestId",id,"reason","重用"),409);
        post(agency,"agency/cards",Map.of("uid",7321003,"cards",6,"requestId",UUID.randomUUID().toString(),"reason","跨代理"),403);
        check(HallOperationsCheck.value(db,"SELECT cardcount FROM ims_tpuser WHERE id=7321001")==19,"代理只扣一次");
        check(HallOperationsCheck.value(db,"SELECT card_count FROM t_user WHERE userid=7321002")==23,"会员只入一次");
        HallOperationsCheck.sql(db,"UPDATE ims_tpuser SET status=0 WHERE id=7321001");
        get(agency,"agency/session",401);
        check(get(admin,"workbench/reports/applications?key=7321001",200).contains("ops_agent_test"),"代理申请列表");
    }
    static void order(HttpClient admin,Connection db)throws Exception{
        HallOperationsCheck.sql(db,"INSERT INTO ims_tporders(order_no,player_id,price,ordersstatus) VALUES('WB-PAID',7321002,10.0,1)");
        long order=HallOperationsCheck.value(db,"SELECT LAST_INSERT_ID()");
        post(admin,"workbench/orders/edit",Map.of("id",order,"price",12,"note","账单复核"),200);
        String list=get(admin,"workbench/reports/orders?key=WB-PAID",200);
        check(list.contains("display_price")&&list.contains("账单复核"),"更正数据");
        post(admin,"workbench/orders/delete",Map.of("id",order,"note","重复展示"),200);
        post(admin,"workbench/orders/edit",Map.of("id",order,"price",15,"note","迟到的编辑"),409);
        check(((List<?>)Json.parse(get(admin,"workbench/reports/orders?key=WB-PAID",200))).isEmpty(),"删除后的列表");
        check(HallOperationsCheck.value(db,"SELECT COUNT(*) FROM ims_tporders WHERE order_no='WB-PAID' AND price=10 AND ordersstatus=1")==1,"原支付凭据保留");
        check(HallOperationsCheck.value(db,"SELECT card_count FROM t_user WHERE userid=7321002")==23,"删除订单不回收房卡");
        check(get(admin,"audit",200).contains("重复展示"),"订单删除留痕");
    }
    private static Map<String, Object> orderRequest(String requestId, long uid, long goods) {
        return Map.of("uid", uid, "goodsId", goods, "quantity", 2, "requestId", requestId, "note", "并发订单");
    }

    private static CompletableFuture<Integer> create(HttpClient admin, Map<String, Object> body) {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:8080/hbiInterface/ops/workbench/orders/create"))
                .header("Content-Type", "application/json").header("X-Joker-Ops", "1")
                .POST(HttpRequest.BodyPublishers.ofString(Json.write(body))).build();
        return admin.sendAsync(request, HttpResponse.BodyHandlers.discarding()).thenApply(HttpResponse::statusCode);
    }

    static void concurrentOrders(HttpClient admin, Connection db) throws Exception {
        HallOperationsCheck.sql(db, "INSERT INTO ims_tpgoods(goodsname,goodsprice,goodsstatus,category_type) VALUES('运营重试测试',3,'1','0')");
        long goods = HallOperationsCheck.value(db, "SELECT LAST_INSERT_ID()");
        String id = UUID.randomUUID().toString();
        var first = orderRequest(id, 7321002, goods);
        var second = orderRequest(id, 7321003, goods);
        var left = create(admin, first);
        var right = create(admin, second);
        check(List.of(left.join(), right.join()).stream().sorted().toList().equals(List.of(200, 409)), "不同玩家共用请求号");
        HallOperationsCheck.sql(db, "UPDATE ims_tpgoods SET goodsstatus='0' WHERE goodsid=?", goods);
        post(admin, "workbench/orders/create", left.join() == 200 ? first : second, 200);
        check(HallOperationsCheck.value(db, "SELECT COUNT(*) FROM ims_tporders WHERE joker_ops_request_id='" + id + "'") == 1,
                "运营单只创建一次");
        check(HallOperationsCheck.value(db, "SELECT COUNT(*) FROM joker_ops_audit WHERE action='新增待付订单' AND subject='OPS-" + id + "'") == 1,
                "新增运营单只记录一次审计");
    }
}
