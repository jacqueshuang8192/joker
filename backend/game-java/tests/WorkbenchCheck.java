import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.concurrent.CompletableFuture;
import java.sql.Connection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import static java.lang.System.out;
import com.j.joker.game.niuniu.util.Json;
import com.j.joker.game.tables.domain.FriendRules;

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
            var support=OperationsCheck.login("support");
            catalog(support,finance,guest,db);
            promotionArticles(admin,support,guest);
            roles(admin,db);agency(admin,db);order(admin,db);concurrentOrders(admin,db);
        }
        out.println("Verified operations reporting, live access revocation, agency isolation, exactly-once card allocation and paid-order audit.");
    }

    private static void promotionArticles(HttpClient admin, HttpClient support, HttpClient guest) throws Exception {
        String title = "promo-" + UUID.randomUUID();
        var draft = Map.of("title", title, "content", "推广正文", "published", "0");
        String adminList = "workbench/reports/articles?key=" + title;
        String publicList = "workbench/reports/publishedArticles?key=" + title;
        post(support, "content/articles", Map.of("values", draft), 403);
        post(admin, "content/articles", Map.of("values", Map.of("title", "x".repeat(161),
                "content", "标题超出上限", "published", "1")), 400);
        post(admin, "content/articles", Map.of("values", draft), 200);
        var drafts = (List<?>) Json.parse(get(admin, adminList, 200));
        check(drafts.size() == 1, "推广中心应列出刚创建的草稿");
        var saved = (Map<?,?>) drafts.getFirst();
        long id = ((Number) saved.get("id")).longValue();
        check("推广正文".equals(saved.get("content")), "草稿正文已保存");
        get(support, adminList, 403);
        check(((List<?>) Json.parse(get(support, publicList, 200))).isEmpty(), "推广只读岗位不可见草稿");
        get(guest, "article/" + id, 404);

        post(admin, "content/articles", Map.of("id", id, "values",
                Map.of("title", title, "content", "推广正文", "published", "1")), 200);
        check(get(support, publicList, 200).contains(title), "发布后可在推广中心分享");
        check("推广正文".equals(Json.parseObject(get(guest, "article/" + id, 200)).get("content")),
                "未登录访客可以阅读已发布文章");
        post(admin, "content/articles", Map.of("id", id, "values", draft), 200);
        get(guest, "article/" + id, 404);
        post(admin, "content/articles/delete", Map.of("id", id), 200);
    }

    private static Map<Integer,Map<?,?>> catalogByLevel(HttpClient operator) throws Exception {
        var catalog = Json.parseObject(get(operator, "workbench/game-catalog", 200));
        check(Boolean.TRUE.equals(catalog.get("pureJava")), "纯 Java 部署标志");
        var byLevel = new HashMap<Integer,Map<?,?>>();
        for (Object item : (List<?>) catalog.get("games")) {
            var game = (Map<?,?>) item;
            int level = ((Number) game.get("level")).intValue();
            check(byLevel.put(level, game) == null, "目录场次编号重复 " + level);
            check(game.get("name") instanceof String name && !name.isBlank(), "缺少玩法名称 " + level);
        }
        return byLevel;
    }

    private static void catalog(HttpClient support, HttpClient finance, HttpClient guest, Connection db) throws Exception {
        get(guest, "workbench/game-catalog", 401);
        get(finance, "workbench/game-catalog", 403);
        var games = catalogByLevel(support);
        check(games.size() == FriendRules.values().length + 4, "好友桌、牛牛和三个百人玩法均须列出");
        var bull = games.get(302);
        check(bull != null && "douniu".equals(bull.get("category")) && "牛牛".equals(bull.get("name")), "牛牛目录");
        for (var rules : FriendRules.values()) {
            var game = games.get(rules.level);
            check(game != null && "friend".equals(game.get("category"))
                    && ((Number) game.get("seats")).intValue() == rules.seats, "好友场次或人数错误 " + rules.level);
        }
        var names = Map.of(324, "斗地主", 9324, "斗地主·明牌加倍", 325, "跑得快", 9325, "双人跑得快",
                9425, "三人飘分跑得快", 342, "常德跑胡子", 9342, "柳州字牌", 101, "百人龙虎", 102, "百人神兽", 9103, "百家乐");
        for (var entry : names.entrySet())
            check(games.containsKey(entry.getKey()) && entry.getValue().equals(games.get(entry.getKey()).get("name")),
                    "场次名称应与玩家入口相同 " + entry.getKey());
        for (int level : List.of(101, 102, 9103)) {
            var game = games.get(level);
            check("hundred".equals(game.get("category")) && ((Number) game.get("tableCount")).intValue() == 2,
                    "百人玩法应含经典桌和拼庄桌 " + level);
        }

        // 旧菜单允许自定义记录；将测试库的两张百家乐桌暂时移出该场次，检查目录确实统计当前配置。
        int legacy = 7373321;
        HallOperationsCheck.sql(db, "INSERT INTO t_game(game_Id,level,name) VALUES(?,?,?)", legacy, legacy, "历史自定义游戏");
        try {
            HallOperationsCheck.sql(db, "UPDATE joker_hundred_room SET level_id=? WHERE level_id=9103", legacy);
            var changed = catalogByLevel(support);
            check(!changed.containsKey(legacy) && changed.size() == games.size(), "历史记录不能冒充纯 Java 已实现的玩法");
            check(((Number) changed.get(9103).get("tableCount")).intValue() == 0, "未配置牌桌时仍应展示百家乐和实际桌数");
            var oldRows = (List<?>) Json.parse(get(support, "workbench/reports/games?key=" + legacy, 200));
            check(oldRows.size() == 1 && "历史自定义游戏".equals(((Map<?,?>) oldRows.getFirst()).get("name")), "旧目录仍应查询 t_game");
        } finally {
            HallOperationsCheck.sql(db, "UPDATE joker_hundred_room SET level_id=9103 WHERE level_id=?", legacy);
            HallOperationsCheck.sql(db, "DELETE FROM t_game WHERE game_Id=?", legacy);
        }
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
