import com.j.joker.game.niuniu.util.Json;
import java.net.http.HttpClient;
import java.sql.Connection;
import java.util.*;
import java.util.concurrent.*;

import static java.lang.System.out;

/** 积分履约和活动报名名单的端到端检查。仅在一次性数据库内产生测试兑换和报名。 */
public class FulfillmentCheck {
    static final String BASE = "ops/workbench/";
    static final String SEARCH = BASE + "redemptions/search";
    static final String CLAIM = BASE + "redemptions/fulfill";
    static void check(boolean valid, String message) { if (!valid) throw new AssertionError(message); }

    static Map<String,Object> call(HttpClient client, String path, Object data) throws Exception {
        return Json.parseObject(OperationsCheck.call(client, path, data, 200));
    }

    static List<?> records(Map<?,?> page) { return (List<?>)page.get("records"); }

    static long lastId(Connection db) throws Exception {
        return HallOperationsCheck.value(db, "SELECT LAST_INSERT_ID()");
    }

    static void rolePermissions(Connection db, HttpClient admin) throws Exception {
        String name = "fulfill_" + UUID.randomUUID().toString().substring(0,8);
        String password = UUID.randomUUID().toString();
        OperationsCheck.call(admin,"ops/access/roles",Map.of("title",name,"permissions",List.of("content")),200);
        long role = HallOperationsCheck.value(db,"SELECT id FROM joker_ops_role WHERE title='" + name + "'");
        OperationsCheck.call(admin,"ops/access/accounts", Map.of("roleId",role,"login",name,"password",password,"enabled",true),200);
        var custom = OperationsCheck.client();
        OperationsCheck.call(custom,"ops/login",Map.of("username",name,"password",password),200);
        call(custom,SEARCH,Map.of("state","pending"));
        OperationsCheck.call(custom,CLAIM,Map.of("code","missing"),403);
        OperationsCheck.call(admin,"ops/access/roles",Map.of("id",role,"title",name,"permissions",List.of("fulfill")),200);
        call(custom,SEARCH,Map.of("state","pending"));
        OperationsCheck.call(custom,CLAIM,Map.of("code","missing"),404);
        OperationsCheck.call(custom,BASE+"pools/1/entries.csv",null,403);
    }

    static void redemptions(Connection db, HttpClient admin) throws Exception {
        var player = HallRoomCheck.Client.register();
        HallOperationsCheck.sql(db,"INSERT INTO t_goods(name,price,category_type,status) VALUES('履约测试商品',7,'1','1')");
        long goods = lastId(db);
        HallOperationsCheck.sql(db,"INSERT INTO t_free_game_total(user_id,total) VALUES(?,10)",player.uid());
        var exchange = Map.of("goodsId",goods,"requestId",UUID.randomUUID().toString());
        String code = player.request("/goods/exchange",exchange).toString();
        var page = call(admin, SEARCH, Map.of("state","pending","uid",player.uid(),"code",code));
        check(records(page).size() == 1,"未查到玩家待处理记录");
        var pending = (Map<?,?>)records(page).getFirst();
        check(pending.get("exchangedAt") instanceof String date && date.length()==19 && pending.get("fulfilledAt")==null,
                "混合 DATETIME 和空发放时间的记录未正确展示");
        String id = pending.get("id").toString();
        var byId = Map.of("id",id);
        var byCode = Map.of("code",code);
        OperationsCheck.call(OperationsCheck.client(),CLAIM,byId,401);
        OperationsCheck.call(OperationsCheck.login("support"),CLAIM,byCode,403);
        OperationsCheck.call(admin,CLAIM,Map.of("id",id,"code",code),400);
        try (var threads = Executors.newFixedThreadPool(2)) {
            var attempts = threads.invokeAll(List.<Callable<Map<String,Object>>>of(
                    () -> call(admin,CLAIM,byId), () -> call(admin,CLAIM,byCode)));
            var first = attempts.getFirst().get();
            check(first.equals(attempts.getLast().get()) && "admin".equals(first.get("operator"))
                    && first.get("fulfilledAt")!=null,"重复核销未返回同一张发放凭据");
        }
        check(HallOperationsCheck.value(db,"SELECT COUNT(*) FROM joker_ops_audit WHERE action='积分兑换核销' AND subject='"+id+"'")==1,
                "同一兑换产生了多份核销审计");
        check(player.request("/goods/exchange",exchange).equals(code)
                && HallOperationsCheck.value(db,"SELECT total FROM t_free_game_total WHERE user_id="+player.uid())==3,
                "核销重试影响了玩家资产");
        var mine = (List<?>)player.request("/goods/queryExchangeHistory",Map.of());
        var sent = (Map<?,?>)mine.getFirst();
        check("1".equals(String.valueOf(sent.get("status"))) && sent.get("fulfilledAt") instanceof Number,
                "玩家查询未反映发放状态和时间");

        String insert = "INSERT INTO t_exchange_history(user_id,goods_name,exchange_code,status) VALUES(?,'历史记录',?,?)";
        HallOperationsCheck.sql(db,insert,player.uid(),"legacy-conflict",null);
        long unknown = lastId(db);
        HallOperationsCheck.sql(db,insert,player.uid(),"legacy-conflict",0);
        OperationsCheck.call(admin,CLAIM,Map.of("code","legacy-conflict"),409);
        OperationsCheck.call(admin,CLAIM,Map.of("id",unknown),409);
        call(admin,CLAIM,Map.of("id",lastId(db)));
        HallOperationsCheck.sql(db,insert,player.uid(),null,2);
        var old = call(admin,CLAIM,Map.of("id",lastId(db)));
        check("2".equals(old.get("status").toString()) && old.get("fulfilledAt")==null
                && old.get("operator")==null,"历史已完成记录被改写");
        for(int i=0;i<51;i++) HallOperationsCheck.sql(db,insert,player.uid(),null,0);
        var full=call(admin,SEARCH,Map.of("state","pending","uid",player.uid()));
        check(records(full).size()==50 && Boolean.TRUE.equals(full.get("more")), "兑换列表没有下一页");
        var next=call(admin,SEARCH,Map.of("state","pending","uid",player.uid(),"before",((Map<?,?>)records(full).getLast()).get("id")));
        check(records(next).size()==1 && Boolean.FALSE.equals(next.get("more")),"兑换分页记录丢失");
    }

    static void rosters(Connection db, HttpClient admin) throws Exception {
        String insert = "INSERT INTO joker_award_pool(game_id,title,starts_at,ends_at,enabled) VALUES(333,?,NOW()-INTERVAL 1 DAY,NOW()+INTERVAL 1 DAY,1)";
        HallOperationsCheck.sql(db,insert,"另一个活动");
        long other=lastId(db);
        HallOperationsCheck.sql(db,insert,"=激励活动");
        long pool=lastId(db);
        var player = HallRoomCheck.Client.register();
        var join=Map.of("poolId",pool,"gameId",333);
        player.request("/game/applyGameAwardPool",join);
        player.request("/game/applyGameAwardPool",join);
        String path=BASE+"pools/"+pool+"/entries";
        String entry="INSERT INTO joker_award_pool_entry(pool_id,uid) VALUES(?,?)";
        HallOperationsCheck.sql(db,entry,other,99999999);
        try (var batch=db.prepareStatement(entry)) {
            for(long uid=100000000;uid<100000505;uid++){
                batch.setLong(1,pool);batch.setLong(2,uid);batch.addBatch();
            }
            batch.executeBatch();
        }
        OperationsCheck.call(OperationsCheck.client(),path,null,401);
        OperationsCheck.call(OperationsCheck.login("support"),path+".csv",null,403);
        var first=call(admin,path,null);
        check(((Map<?,?>)records(first).getFirst()).get("appliedAt") instanceof String stamp && stamp.length()==19,
                "名单没有格式化报名时间");
        check(records(first).size()==50 && "506".equals(first.get("total").toString())
                && Boolean.TRUE.equals(first.get("more")),"活动人数或分页有误");
        String after=((Map<?,?>)records(first).getLast()).get("uid").toString();
        var second=call(admin,path+"?after="+after,null);
        check(Long.parseLong(((Map<?,?>)records(second).getFirst()).get("uid").toString()) > Long.parseLong(after),
                "名单分页有重复");
        check(records(call(admin,path+"?uid="+player.uid(),null)).size()==1
                && records(call(admin,path+"?uid=99999999",null)).isEmpty(),"过滤结果包含其他活动或丢失玩家");
        String csv=OperationsCheck.call(admin,path+".csv",null,200);
        check(csv.startsWith("\uFEFF活动编号,玩家UID,报名时间\r\n") && csv.lines().count()==507
                && !csv.contains("=激励") && !csv.contains(",99999999,"),"名单导出跨分页截断、串场或包含不受控列");
        check(OperationsCheck.call(admin,path+".csv?uid="+player.uid(),null,200).lines().count()==2,
                "名单导出未应用 UID 筛选");
        OperationsCheck.call(admin,BASE+"pools/0/entries",null,400);
        HallOperationsCheck.sql(db,"UPDATE joker_award_pool SET enabled=0 WHERE id IN (?,?)",pool,other);
    }

    public static void main(String[] args) throws Exception {
        var admin=OperationsCheck.login("admin");
        try (var db=VariantsWireCheck.db()) {
            rolePermissions(db,admin);
            redemptions(db,admin);
            rosters(db,admin);
        }
        out.println("Verified concurrent redemption fulfillment, player status, legacy records, roster paging and scoped CSV exports.");
    }
}
