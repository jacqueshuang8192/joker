import java.util.*;
import java.sql.*;

public class HallOperationsCheck {
    static void sql(Connection db,String query,Object... args)throws Exception{
        try(var s=db.prepareStatement(query)){for(int i=0;i<args.length;i++)s.setObject(i+1,args[i]);s.executeUpdate();}
    }
    static long value(Connection db,String query)throws Exception{
        try(var s=db.createStatement();var r=s.executeQuery(query)){if(!r.next())throw new AssertionError(query);return r.getLong(1);}
    }
    static void denied(HallRoomCheck.Client player,String path,Map<String,?> params)throws Exception{
        try{player.request(path,params);}catch(AssertionError expected){return;}
        throw new AssertionError(path+" unexpectedly accepted");
    }
    public static void main(String[] args)throws Exception{
        var a=HallRoomCheck.Client.register();var b=HallRoomCheck.Client.register();var uid=a.uid();
        try(var db=VariantsWireCheck.db()){
            LegacyFlowsCheck.fund(uid,1000,0,db);
            long initial=LegacyFlowsCheck.money(uid);
            var key=UUID.randomUUID().toString();
            var deposit=Map.of("count",100,"type",0,"requestId",key);
            a.request("/gold/save2repository",deposit);a.request("/gold/save2repository",deposit);
            denied(a,"/gold/save2repository",Map.of("count",99,"type",1,"requestId",key));
            String shard="bullfight_gameinfo"+uid%10;
            if(value(db,"SELECT money_repository FROM "+shard+" WHERE mid="+uid)!=100 || LegacyFlowsCheck.money(uid)!=initial-100)throw new AssertionError("vault deposit");
            a.request("/gold/save2repository",Map.of("count",40,"type",1,"requestId",UUID.randomUUID().toString()));
            a.request("/gold/pickUpGold",Map.of("count",33,"requestId",UUID.randomUUID().toString()));
            if(LegacyFlowsCheck.money(uid)!=initial-27)throw new AssertionError("commission");
            a.request("/gold/getPlayerCommissionList",Map.of("year",2025,"month",1));
            for(String path:List.of("/freeGame/queryGroupGameByOwner","/freeGame/queryActivitiesByOwner","/fortune/getAdvertList","/queryPlayerWaiWeiHistory","/game/queryGameTypeByGold","/game/queryGameConfig"))
                a.request(path,Map.of("provinceId",1,"agentId",1));
            denied(a,"/freeGame/queryFreeGameVersion",Map.of("gameId",2));
            var transfer=Map.of("roomCard",4,"toUserId",b.uid(),"requestId",key);
            a.request("/fortune/giftRoomCard",transfer);a.request("/fortune/giftRoomCard",transfer);
            if(value(db,"SELECT COUNT(*) FROM t_gift_room_card WHERE type=0 AND user_id="+uid)!=1)throw new AssertionError("card gift");
            int[] config={3,4,5,6};
            String[] names={"giftOfPlayerFirstLogin","sharSendCardEveryDay","sharSendGoldEveryDay","bindPromoterSendCard"};
            for(int i=0;i<names.length;i++)sql(db,"INSERT INTO t_config(k,v) VALUES(?,?)",names[i],config[i]);
            a.request("/userFirstLoginSentCard",Map.of());a.request("/userFirstLoginSentCard",Map.of());
            a.request("/roomCard/giftRoomCardEveryDay",Map.of());a.request("/roomCard/giftRoomCardEveryDay",Map.of());
            a.request("/userBindingPromoter",Map.of("promoterId",b.uid()));
            b.request("/queryPromoterList",Map.of());b.request("/getRoomcard",Map.of("userId",uid));
            denied(a,"/getRoomcard",Map.of("userId",b.uid()));
            sql(db,"INSERT INTO t_task(task_id,squence,parent_id,status,gift,task_term) VALUES(5,7,2,1,'12',10)");
            denied(a,"/task/playerApplyTask",Map.of("taskId",5,"squence",7));
            sql(db,"UPDATE t_user SET recharge_gold=10 WHERE userid=?",uid);
            a.request("/task/playerApplyTask",Map.of("taskId",5,"squence",7));
            a.request("/task/playerApplyTask",Map.of("taskId",5,"squence",7));
            if(LegacyFlowsCheck.money(uid)!=initial-10)throw new AssertionError("repeated reward");
            sql(db,"INSERT INTO t_goods(name,price,category_type,status) VALUES('local',9,'1','1')");
            long goods=value(db,"SELECT MAX(goods_id) FROM t_goods");
            sql(db,"INSERT INTO t_free_game_total(user_id,total) VALUES(?,10)",uid);
            var exchange=Map.of("goodsId",goods,"requestId",key);
            if(!a.request("/goods/exchange",exchange).equals(a.request("/goods/exchange",exchange)))throw new AssertionError("exchange replay");
            if(value(db,"SELECT total FROM t_free_game_total WHERE user_id="+uid)!=1)throw new AssertionError("points");
            a.request("/playerRegister2Agent",Map.of("loginName","agent"+uid,"passWord",UUID.randomUUID().toString(),"phone","13900000000"));
            sql(db,"INSERT INTO joker_award_pool(game_id,title,starts_at,ends_at,enabled) VALUES(333,'fixture',NOW()-INTERVAL 1 DAY,NOW()+INTERVAL 1 DAY,1)");
            a.request("/game/applyGameAwardPool",Map.of("gameId",333));a.request("/game/applyGameAwardPool",Map.of("gameId",333));
            if(value(db,"SELECT COUNT(*) FROM joker_award_pool_entry WHERE uid="+uid)!=1)throw new AssertionError("award entry");
            sql(db,"INSERT INTO t_activity(owner_id,invite_code,status) VALUES(?,'fixture-room',2)",uid);
            long activity=value(db,"SELECT MAX(activity_id) FROM t_activity");
            for(String path:List.of("/closeFreeGame","/freeGame/closeGroupGameByOwner")){
                denied(b,path,Map.of("activityId",activity,"inviteCode","fixture-room"));
                a.request(path,Map.of("activityId",activity,"inviteCode","fixture-room"));
            }
            sql(db,"UPDATE t_activity SET status=0 WHERE activity_id=?",activity);
            sql(db,"INSERT INTO t_activity_user(userid,activity_id,status) VALUES(?,?,1)",uid,activity);
            a.request("/exitFreeGame",Map.of("invitationCode","fixture-room"));
            denied(b,"/exitFreeGame",Map.of("invitationCode","fixture-room"));
            for(int i=0;i<names.length;i++)sql(db,"DELETE FROM t_config WHERE k=? AND v=?",names[i],config[i]);
        }
        System.out.println("Verified 23 hall routes with player sessions, wallet balances, duplicate requests, referrals, exchange and room ownership.");
    }
}
