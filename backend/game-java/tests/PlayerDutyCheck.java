import com.j.joker.game.niuniu.util.Json;
import java.net.http.HttpClient;
import java.sql.Connection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

/** 在临时空库验证档案只看本玩家、原单唯一转单、待办经办和原业务结办。 */
public class PlayerDutyCheck {
    static final String DUTY="ops/workbench/duty/";
    static void check(boolean condition,String why) { if(!condition) throw new AssertionError(why); }
    static long insert(Connection db,String statement,Object... args) throws Exception {
        HallOperationsCheck.sql(db,statement,args);
        return HallOperationsCheck.value(db,"SELECT LAST_INSERT_ID()");
    }
    static Map<String,Object> object(HttpClient actor,String path,Object input) throws Exception {
        return Json.parseObject(OperationsCheck.call(actor,path,input,200));
    }
    @SuppressWarnings("unchecked")
    static List<Map<String,Object>> rows(HttpClient actor,String kind,String query) throws Exception {
        return (List<Map<String,Object>>)Json.parse(OperationsCheck.call(actor,DUTY+kind+query,null,200));
    }
    static boolean contains(List<Map<String,Object>> rows,long id) {
        return rows.stream().anyMatch(row->((Number)row.get("id")).longValue()==id);
    }
    static void post(HttpClient actor,String path,Map<String,?> fields,int status) throws Exception {
        OperationsCheck.call(actor,path,fields,status);
    }

    static void player(Connection db,HttpClient admin,HttpClient finance,HttpClient support) throws Exception {
        long uid=insert(db,"INSERT INTO t_user(nick_name,state) VALUES('档案回归','0')");
        String root="ops/workbench/players/"+uid;
        String profile=root+"/profile";
        String insertOrder="INSERT INTO ims_tporders(order_no,player_id,good_type,ordersstatus,price) VALUES(?,?,0,1,10)";
        long paid=insert(db,insertOrder,"PROFILE-PAID",uid);
        long old=insert(db,insertOrder,"PROFILE-OLD",uid);
        long other=insert(db,insertOrder,"PROFILE-OTHER",uid+1);
        long hidden=insert(db,insertOrder,"PROFILE-HIDDEN",uid);
        HallOperationsCheck.sql(db,"INSERT INTO joker_ops_order_edit(order_id,note,hidden) VALUES(?,'测试',1)",hidden);
        HallOperationsCheck.sql(db,"INSERT INTO ims_tpcard(joker_order_id,userid) VALUES(?,?)",paid,uid);
        HallOperationsCheck.sql(db,"INSERT INTO joker_ops_card_issue(request_id,operator_name,kind,uid,cards,reason,balance_after) VALUES (?,'admin','direct',?,2,'到账',2),(?,'admin','direct',?,3,'待审',NULL),(?,'admin','stock',?,4,'同编号代理库存',4)",
                UUID.randomUUID().toString(),uid,UUID.randomUUID().toString(),uid,UUID.randomUUID().toString(),uid);
        var all=object(admin,profile,null);
        String orderList=all.get("orders").toString();
        check(((List<?>)all.get("orders")).size()==2 && orderList.contains("已关联发卡流水") && orderList.contains("无关联发卡流水")
                && !orderList.contains("PROFILE-HIDDEN")&&!orderList.contains("PROFILE-OTHER"),"档案订单、来源凭证或隐藏过滤有误");
        check(((List<?>)all.get("issued")).size()==1 && all.get("issued").toString().contains("到账"),"档案不能把待审记录当作已到账");
        var supportView=object(support,profile,null);
        check(supportView.containsKey("tickets")&&supportView.containsKey("rooms")&&!supportView.containsKey("orders")&&!supportView.containsKey("issued")&&!supportView.containsKey("gifts"),"档案必须限定岗位");
        OperationsCheck.call(finance,profile,null,403);
        OperationsCheck.call(OperationsCheck.client(),profile,null,401);
        String create=root+"/orders/"+paid+"/case";
        post(support,create,Map.of(),403);
        post(admin,root+"/orders/"+other+"/case",Map.of(),404);
        post(admin,root+"/orders/"+hidden+"/case",Map.of(),404);
        long id;
        try(var pool=Executors.newFixedThreadPool(2)) {
            var results=pool.invokeAll(List.<Callable<Map<String,Object>>>of(()->object(admin,create,Map.of()),()->object(admin,create,Map.of())));
            var first=results.getFirst().get();
            check(first.equals(results.getLast().get()),"同一原订单不能建两张工单");
            id=((Number)first.get("id")).longValue();
        }
        check(contains(rows(support,"cases","?scope=unclaimed"),id),"工单应即时进入待办");
        post(support,"ops/workbench/cases/"+id+"/assignment",Map.of("next","support"),200);
        check(contains(rows(support,"cases","?scope=mine"),id),"值班工单必须沿用原负责人");
        post(support,"ops/cases/"+id+"/resolve",Map.of("resolution","已核实"),200);
        check(!contains(rows(support,"cases","?scope=mine"),id),"原工单结案后仍在待办");
        check(object(admin,create,Map.of()).get("id").equals(id),"结案后重复转单应打开历史工单");
        // 避免给其后的财务核查留下本测试构造的未归属收款。
        HallOperationsCheck.sql(db,"UPDATE ims_tporders SET joker_channel='qilin' WHERE orderid IN (?,?,?,?)",paid,old,other,hidden);
    }

    static void duty(Connection db,HttpClient admin,HttpClient finance,HttpClient support) throws Exception {
        long id=insert(db,"INSERT INTO ims_tporders(order_no,ordersstatus,joker_channel,price,create_at) VALUES('DUTY-VERIFY',1,' ',18,UNIX_TIMESTAMP()-200000)");
        String route=DUTY+"unassigned/"+id+"/handoff";
        OperationsCheck.call(support,DUTY+"unassigned",null,403);
        OperationsCheck.call(finance,DUTY+"redemptions",null,403);
        var stale=rows(finance,"unassigned","?scope=stale").stream().filter(row->((Number)row.get("id")).longValue()==id).findFirst().orElseThrow();
        check(((Number)stale.get("pendingHours")).intValue()>=24,"久未跟进的旧收款应显示积压时长");
        post(finance,route,Map.of("action","claim","revision",0),200);
        post(admin,route,Map.of("action","claim","revision",0),409);
        check(contains(rows(finance,"unassigned","?scope=mine"),id)&&!contains(rows(finance,"unassigned","?scope=stale"),id),"认领后的经办人与活动时间有误");
        post(admin,route,Map.of("action","release","revision",1,"note","交回"),409);
        post(finance,route,Map.of("action","release","revision",1,"note","请核对到账凭证"),200);
        check(contains(rows(admin,"unassigned","?scope=unclaimed"),id),"交回操作未释放待办");
        post(admin,route,Map.of("action","note","revision",2,"note","已收到凭证"),200);
        post(finance,"ops/workbench/finance/unassigned/"+id+"/attribute",Map.of("channel","qilin","evidence","值班测试"),200);
        check(!contains(rows(finance,"unassigned","?scope=all"),id),"归属渠道后待办应消失");
        post(finance,route,Map.of("action","claim","revision",3),409);
        long exchange=insert(db,"INSERT INTO t_exchange_history(user_id,goods_name,time,status) VALUES(70001,'核销测试',NOW(),0)");
        check(contains(rows(admin,"redemptions",""),exchange),"兑换待办未出现");
        post(admin,DUTY+"redemptions/"+exchange+"/handoff",Map.of("action","claim","revision",0),200);
        post(admin,"ops/workbench/redemptions/fulfill",Map.of("id",exchange),200);
        check(!contains(rows(admin,"redemptions","?scope=mine"),exchange),"兑换核销后仍在待办");
        String batch=UUID.randomUUID().toString();
        HallOperationsCheck.sql(db,"INSERT INTO joker_recon_batch(id,business_day,channel,created_by,imported) VALUES(?,CURRENT_DATE,'qilin','admin',1)",batch);
        long recon=insert(db,"INSERT INTO joker_recon_item(batch_id,order_no,result) VALUES(?,'DUTY-R','missing_order')",batch);
        check(contains(rows(finance,"recon",""),recon),"对账差异未出现");
        post(finance,"ops/workbench/finance/items/"+recon+"/resolve",Map.of("note","已核对本地台账"),200);
        check(!contains(rows(finance,"recon",""),recon),"对账结论登记后仍在待办");
        for(int i=0;i<27;i++)
            insert(db,"INSERT INTO joker_ops_case(uid,opened_by,category,description,created_at) VALUES(71999999,'admin','分页','测试',NOW()-INTERVAL 3 DAY)");
        var first=rows(support,"cases","?scope=stale");
        check(first.size()==26,"待办应按游标返回下一页标记");
        long cursor=((Number)first.get(24).get("id")).longValue();
        var second=rows(support,"cases","?scope=stale&before="+cursor);
        check(!second.isEmpty()&&!contains(second,cursor)&&((Number)second.getFirst().get("id")).longValue()<cursor,"待办游标分页遗漏或重复");
        OperationsCheck.call(finance,DUTY+"recon?scope=unknown",null,400);
        OperationsCheck.call(admin,DUTY+"unknown",null,404);
    }

    static HttpClient signIn(String name,String password) throws Exception {
        var actor=OperationsCheck.client();
        post(actor,"ops/login",Map.of("username",name,"password",password),200);
        return actor;
    }

    static void staff(Connection db,HttpClient admin) throws Exception {
        String suffix=UUID.randomUUID().toString().substring(0,8);
        String roleName="值班回归"+suffix,login="duty_"+suffix,renamed="shift_"+suffix,password=UUID.randomUUID().toString();
        post(admin,"ops/access/roles",Map.of("title",roleName,"permissions",List.of("financeWrite")),200);
        long role=HallOperationsCheck.value(db,"SELECT id FROM joker_ops_role WHERE title='"+roleName+"'");
        post(admin,"ops/access/accounts",Map.of("login",login,"password",password,"roleId",role,"enabled",true),200);
        long account=HallOperationsCheck.value(db,"SELECT id FROM joker_ops_account WHERE login='"+login+"'");
        long id=insert(db,"INSERT INTO ims_tporders(order_no,ordersstatus,price) VALUES(?,1,5)","SHIFT-"+suffix);
        String path=DUTY+"unassigned/"+id+"/handoff";
        var owner=signIn(login,password);
        post(owner,path,Map.of("action","claim","revision",0),200);
        post(admin,"ops/access/accounts",Map.of("id",account,"login",renamed,"roleId",role,"enabled",true),200);
        owner=signIn(renamed,password);
        var mine=rows(owner,"unassigned","?scope=mine");
        check(mine.stream().anyMatch(row->renamed.equals(row.get("owner"))&&((Number)row.get("id")).longValue()==id),"账号改名后未分配到原账号主键");
        post(admin,"ops/access/roles",Map.of("id",role,"title",roleName,"permissions",List.of("ledger")),200);
        check(contains(rows(admin,"unassigned","?scope=unclaimed"),id),"撤权后待办应该可认领");
        post(owner,path,Map.of("action","note","revision",2,"note","只读不能写"),403);
        post(admin,"ops/access/roles",Map.of("id",role,"title",roleName,"permissions",List.of("financeWrite")),200);
        check(!contains(rows(owner,"unassigned","?scope=mine"),id),"恢复经办权限不应复活旧认领");
        post(owner,path,Map.of("action","claim","revision",2),200);
        post(admin,"ops/access/accounts",Map.of("id",account,"login",renamed,"roleId",role,"enabled",false),200);
        post(admin,"ops/access/accounts",Map.of("id",account,"login",renamed,"roleId",role,"enabled",true),200);
        owner=signIn(renamed,password);
        check(!contains(rows(owner,"unassigned","?scope=mine"),id),"停用后重新启用账号不应复活旧认领");
        post(admin,"ops/access/accounts/delete",Map.of("id",account),200);
        post(admin,"ops/access/roles/delete",Map.of("id",role),200);
        HallOperationsCheck.sql(db,"UPDATE ims_tporders SET joker_channel='qilin' WHERE orderid=?",id);
    }

    public static void main(String[] args) throws Exception {
        var admin=OperationsCheck.login("admin");
        var support=OperationsCheck.login("support");
        var finance=OperationsCheck.login("finance");
        try(var db=VariantsWireCheck.db()) {
            player(db,admin,finance,support);
            duty(db,admin,finance,support);
            staff(db,admin);
        }
        System.out.println("玩家档案、原单转工单、分岗值班交接与原业务结办验证通过");
    }
}
