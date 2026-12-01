import com.j.joker.game.niuniu.util.Json;
import java.net.*;
import java.net.http.*;
import java.sql.Connection;
import java.util.*;

public class OperationsCheck {
    static HttpClient client() {
        return HttpClient.newBuilder().cookieHandler(new CookieManager(null,CookiePolicy.ACCEPT_ALL)).build();
    }
    static String call(HttpClient client, String path, Object body, int status) throws Exception {
        var req=HttpRequest.newBuilder(URI.create("http://127.0.0.1:8080/hbiInterface/"+path));
        if(body!=null)req.header("X-Joker-Ops","1").header("Content-Type","application/json")
                .POST(HttpRequest.BodyPublishers.ofString(Json.write(body)));
        var result=client.send(req.build(),HttpResponse.BodyHandlers.ofString());
        if(result.statusCode()!=status)throw new AssertionError(path+" HTTP "+result.statusCode()+" expected "+status);
        return result.body();
    }
    static HttpClient login(String role) throws Exception {
        var c=client();
        String result=call(c,"ops/login",Map.of("username",role,"password",System.getenv("JOKER_OPS_"+role.toUpperCase(Locale.ROOT)+"_PASSWORD")),200);
        if(!role.equals(Json.parseObject(result).get("role")))throw new AssertionError("role");
        return c;
    }
    private static void flags(HttpClient c,boolean wx,boolean recharge)throws Exception{
        // 空库使用官方微信模式，两个渠道均未配置外部凭据。
        var actual = Json.parseObject(call(c, "public/channels", null, 200));
        var expected = Map.of("wechatLogin", wx, "recharge", recharge, "wechatMode", "official",
                "wechatOfficial", wx, "wechatRelay", false, "wechatOfficialReady", false, "wechatRelayReady", false);
        if (!actual.equals(expected)) throw new AssertionError("公开渠道配置与预期不符：" + actual.keySet());
    }
    private static void assets(HttpClient guest, HttpClient admin, HttpClient support, HttpClient finance) throws Exception {
        String path="ops/registration-assets";
        call(guest,path,null,401);
        call(finance,path,null,403);
        var baseline=Json.parseObject(call(admin,path,null,200));
        var values=Map.of("coins",81,"roomCards",15,"accountPoints",6,"claimableIncome",7,"totalIncome",8,"referralCards",9);
        call(support,path,values,403);
        var invalid=new HashMap<String,Object>(values);
        invalid.put("coins",-1);call(admin,path,invalid,400);
        invalid.put("coins",0.5);call(admin,path,invalid,400);
        try(var db=VariantsWireCheck.db()) {
            int existing=HallRoomCheck.Client.register().uid();
            call(admin,path,values,200);
            int uid=HallRoomCheck.Client.register().uid();
            try {
                String filter="SELECT COUNT(*) FROM t_user WHERE userid="+uid+
                        " AND card_count=15 AND point=6 AND gift_gold=7 AND gift_gold_count=8 AND yaoqing_roomcards=9";
                if(HallOperationsCheck.value(db,filter)!=1 || LegacyFlowsCheck.money(uid)!=81)
                    throw new AssertionError("new account assets");
                if(LegacyFlowsCheck.money(existing)!=((Number)baseline.get("coins")).intValue())
                    throw new AssertionError("existing account assets changed");
            } finally { call(admin,path,baseline,200); }
        }
    }

    private static void rooms(HttpClient guest,HttpClient support,HttpClient finance) throws Exception {
        String closed=UUID.randomUUID().toString(), open=UUID.randomUUID().toString(), bull=UUID.randomUUID().toString();
        int tid=6619137;
        String url="ops/rooms/round?kind=hundred&code="+tid+"&id=";
        try(Connection db=VariantsWireCheck.db()){
            HallOperationsCheck.sql(db,"INSERT INTO t_activity(level,invite_code,status) VALUES(302,'012395',2)");
            long activity=HallOperationsCheck.value(db,"SELECT LAST_INSERT_ID()");
            try {
                HallOperationsCheck.sql(db,"INSERT INTO joker_hundred_round(id,tid,deadline,area_limit,bankers,cards,receipt,closed_at) VALUES(?,?,1,100,'[]','[17,18]','[{\"uid\":11,\"chips\":105,\"turnBlc\":5}]',1000)",closed,tid);
                HallOperationsCheck.sql(db,"INSERT INTO joker_hundred_order(round_id,uid,request_id,area,chips) VALUES(?,11,'ops-test-order',1,5)",closed);
                HallOperationsCheck.sql(db,"INSERT INTO joker_hundred_round(id,tid,deadline,area_limit,bankers,cards) VALUES(?,?,1,100,'[]','[42,43]')",open,tid);
                call(guest,url+closed,null,401);call(finance,url+closed,null,403);
                var page=call(support,"ops/rooms?kind=hundred&code="+tid,null,200);
                if(!page.contains(closed) || page.contains(open) || page.contains("42,43"))
                    throw new AssertionError("hundred closed-round index");
                call(support,url+open,null,404);
                call(support,"ops/rooms/round?kind=hundred&code=6684673&id="+closed,null,404);
                var receipt=call(support,url+closed,null,200);
                if(!receipt.contains("turnBlc") || !receipt.contains("ops-test-order"))throw new AssertionError("hundred receipt");
                HallOperationsCheck.sql(db,"INSERT INTO joker_douniu_settlement(round_id,game_id,balances) VALUES(?,1,'11:100:105')",bull);
                HallOperationsCheck.sql(db,"INSERT INTO t_free_game_round(activity_id,level,round_index,content,end_time,douniu_round_id) VALUES(?,302,1,?,NOW(),?)",
                        activity,Json.write(Map.of("userinfos",List.of(Map.of("uid",11,"xiazhu",2,"score",5)))),bull);
                if(!call(support,"ops/rooms?kind=douniu&code=012395",null,200).contains("012395")
                        || !call(support,"ops/rooms?kind=activity&code="+activity,null,200).contains(bull))
                    throw new AssertionError("bullfight room search");
                var detail=call(support,"ops/rooms/round?kind=activity&code="+activity+"&id="+bull,null,200);
                if(!detail.contains("after_chips") || !detail.contains("xiazhu"))throw new AssertionError("bullfight receipt");
                call(support,"ops/rooms/round?kind=activity&code="+(activity+1)+"&id="+bull,null,404);
                call(support,"ops/cases",Map.of("uid",11,"category","结算争议","description","查询牛牛牌局","roomKind","douniu","room","012395"),200);
                var cases=(List<?>)Json.parse(call(support,"ops/cases",null,200));
                var ticket=(Map<?,?>)cases.getFirst();
                if(!"012395".equals(ticket.get("room_code")) || !"douniu".equals(ticket.get("room_kind")))
                    throw new AssertionError("case reference");
            } finally {
                HallOperationsCheck.sql(db,"DELETE FROM t_free_game_round WHERE douniu_round_id=?",bull);
                HallOperationsCheck.sql(db,"DELETE FROM joker_douniu_settlement WHERE round_id=?",bull);
                HallOperationsCheck.sql(db,"DELETE FROM t_activity WHERE activity_id=?",activity);
                HallOperationsCheck.sql(db,"DELETE FROM joker_hundred_order WHERE round_id=?",closed);
                HallOperationsCheck.sql(db,"DELETE FROM joker_hundred_round WHERE id IN (?,?)",closed,open);
            }
        }
    }
    public static void main(String[] args) throws Exception {
        var guest=client();
        if(!call(guest,"ops/index.html",null,200).contains("渠道开关"))throw new AssertionError("console missing");
        flags(guest,false,false);
        call(guest,"ops/channels/recharge",Map.of("enabled",true),401);
        var support=login("support"); var finance=login("finance"); var admin=login("admin");
        call(support,"ops/channels/wechatLogin",Map.of("enabled",true),403);
        call(finance,"ops/channels/recharge",Map.of("enabled",true),403);
        String pay="sfPay/rongZhouPayOrder?userId=1&goodsId=1&amount=1&payType=Z";
        call(guest,pay,null,403);
        call(guest,"playerUser/wechat/login",Map.of("code","fixture"),403);
        call(admin,"ops/channels/wechatLogin",Map.of("enabled",true),200); flags(guest,true,false);
        var wx=Json.parseObject(call(guest,"playerUser/wechat/login",Map.of("code","fixture"),200));
        if(!"微信渠道尚未配置".equals(wx.get("error")))throw new AssertionError("unconfigured WeChat");
        call(guest,pay,null,403);
        call(admin,"ops/channels/recharge",Map.of("enabled",true),200); flags(guest,true,true);
        call(admin,"ops/channels/wechatLogin",Map.of("enabled",false),200); flags(guest,false,true);
        call(guest,pay,null,503);
        call(admin,"ops/channels/recharge",Map.of("enabled",false),200); flags(guest,false,false);
        call(guest,"sfPay/payOrderCallbackQilin",null,503);
        if(!call(admin,"ops/audit",null,200).contains("渠道设置"))throw new AssertionError("audit");
        call(finance,"ops/ledger?kind=chips&key=1",null,200);
        call(support,"ops/ledger?kind=chips&key=1",null,403);
        call(support,"ops/rooms?code=1000",null,200);
        String policy="ops/room-owner-rebate";
        call(guest,policy,null,401); call(finance,policy,Map.of("ratePercent",30),403);
        if (!"0".equals(Json.parseObject(call(admin,policy,null,200)).get("ratePercent").toString()))
            throw new AssertionError("rebate policy default");
        call(admin,policy,Map.of("ratePercent",101),400);
        call(admin,policy,Map.of("ratePercent",33.5),400);
        call(admin,policy,Map.of("ratePercent",50),200);
        if (!"50".equals(Json.parseObject(call(admin,policy,null,200)).get("ratePercent").toString()))
            throw new AssertionError("rebate rate not saved");
        call(admin,policy,Map.of("ratePercent",0),200);
        assets(guest,admin,support,finance);
        rooms(guest,support,finance);
        call(support,"ops/cases",Map.of("uid",1,"category","结算争议","description","本地工单"),200);
        var cases=(List<?>)Json.parse(call(support,"ops/cases",null,200));
        var id=((Map<?,?>)cases.getFirst()).get("id");
        call(support,"ops/cases/"+id+"/resolve",Map.of("resolution","已核对房间"),200);
        call(support,"ops/cases/"+id+"/resolve",Map.of("resolution","重复处理"),409);
        var fields=Map.of("type","2","version","0.0.42","change_content","测试","status","2","update_url","","mani_url","","is_manual","0");
        call(admin,"ops/content/versions",Map.of("values",fields),200);
        if(!call(guest,"version/queryVersion?type=2&interfaceType=J",null,200).contains("0.0.42"))throw new AssertionError("published hall version");
        call(admin,"ops/logout",Map.of(),200);call(admin,"ops/session",null,401);
        System.out.println("Verified independent channel switches, denied orders, role permissions, case resolution, published version and audit.");
    }
}
