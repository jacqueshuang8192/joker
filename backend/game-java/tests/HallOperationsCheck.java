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
    private static void checkAwardPools(Connection db, HallRoomCheck.Client player, HallRoomCheck.Client guest) throws Exception {
        String insert = "INSERT INTO joker_award_pool(game_id,title,starts_at,ends_at,enabled) "
                + "VALUES(333,?,NOW()-INTERVAL 1 DAY,NOW()+INTERVAL 1 DAY,1)";
        for (int i=0; i<5; i++) sql(db,insert,"同期活动 "+i);
        long newest=value(db,"SELECT MAX(id) FROM joker_award_pool WHERE game_id=333");
        var page=(Map<?,?>)player.request("/game/awardPools",Map.of());
        var pools=(List<?>)page.get("pools");
        if (pools.size()!=4 || !Boolean.TRUE.equals(page.get("hasMore"))) throw new AssertionError(page);
        var chosen=(Map<?,?>)pools.get(1);
        var form=Map.of("poolId",chosen.get("poolId"),"gameId",333);
        player.request("/game/applyGameAwardPool",form);
        player.request("/game/applyGameAwardPool",form);
        player.request("/game/applyGameAwardPool",Map.of("gameId",333)); // 兼容只传玩法编号的旧客户端
        long uid=player.uid();
        if (value(db,"SELECT COUNT(*) FROM joker_award_pool_entry WHERE uid="+uid+" AND pool_id IN ("+
                chosen.get("poolId")+","+newest+")")!=2) throw new AssertionError("报名活动或幂等错误");
        var personal=(List<?>)((Map<?,?>)player.request("/game/awardPools",Map.of())).get("pools");
        var other=(List<?>)((Map<?,?>)guest.request("/game/awardPools",Map.of())).get("pools");
        if (!"1".equals(((Map<?,?>)personal.get(1)).get("enrolled").toString())
                || !"0".equals(((Map<?,?>)other.get(1)).get("enrolled").toString())) throw new AssertionError("玩家报名状态混淆");
        var next=(Map<?,?>)player.request("/game/awardPools",Map.of("before",((Map<?,?>)pools.get(3)).get("poolId")));
        if (((List<?>)next.get("pools")).isEmpty()) throw new AssertionError("遗漏下一页活动");
        denied(guest,"/game/applyGameAwardPool",Map.of("gameId",302,"poolId",chosen.get("poolId")));
        sql(db,"UPDATE joker_award_pool SET enabled=0 WHERE id=?",chosen.get("poolId"));
        denied(guest,"/game/applyGameAwardPool",form);
    }

    private static long walletNumber(HallRoomCheck.Client player,String field) throws Exception {
        var summary=(Map<?,?>)player.request("/wallet/summary",Map.of());
        return Long.parseLong(summary.get(field).toString());
    }

    private static String dailyStatus(HallRoomCheck.Client player) throws Exception {
        var groups=(Map<?,?>)player.request("/task/getTaskList",Map.of());
        var group=(Map<?,?>)groups.get("1");
        var daily=(Map<?,?>)((List<?>)group.get("task")).getFirst();
        return daily.get("status").toString();
    }

    private static void verifyDailyRollover(Connection db, HallRoomCheck.Client player) throws Exception {
        sql(db,"INSERT INTO t_task(task_id,parent_id,status,task_name) VALUES(1,0,1,'每日')");
        sql(db,"INSERT INTO t_task(task_id,parent_id,status,task_name,gift) VALUES(6,1,1,'每日奖励',?)","{\"roomCard\":2}");
        if (!"2".equals(dailyStatus(player))) throw new AssertionError("daily task unavailable");
        var claim=Map.of("taskId",6,"squence",0);
        long cards=walletNumber(player,"cardCount");
        player.request("/task/playerApplyTask",claim);
        player.request("/task/playerApplyTask",claim);
        if (!"1".equals(dailyStatus(player)) || walletNumber(player,"cardCount")!=cards+2) throw new AssertionError("daily replay");
        // 将两张当日回执移到昨天，保留永久进度行，模拟隔天重开客户端。
        sql(db,"UPDATE t_player_sharegift_record SET create_time=NOW()-INTERVAL 1 DAY WHERE player_id=? AND type=8",player.uid());
        sql(db,"UPDATE joker_hall_receipt SET request_id=CONCAT('6-0-',CURRENT_DATE()-INTERVAL 1 DAY) WHERE uid=? AND action='task' AND request_id=CONCAT('6-0-',CURRENT_DATE())",player.uid());
        if (!"2".equals(dailyStatus(player))) throw new AssertionError("daily task unavailable next day");
        player.request("/task/playerApplyTask",claim);
        if (walletNumber(player,"cardCount")!=cards+4) throw new AssertionError("next-day wallet");
    }

    private static void verifyHistoricalCommission(Connection db, HallRoomCheck.Client player,
                                                   HallRoomCheck.Client other) throws Exception {
        String live = "INSERT INTO ims_tpgold(userid,isower,owerincome,createtime) VALUES(?,?,?,?)";
        sql(db,live,player.uid(),1,200,"2008-02-28 23:59:59");
        sql(db,live,player.uid(),1,30,"2008-02-29 00:00:00");
        sql(db,live,player.uid(),1,12,"2008-02-29 23:59:59");
        sql(db,live,player.uid(),0,900,"2008-02-29 12:00:00");
        sql(db,live,other.uid(),1,500,"2008-02-29 12:00:00");
        sql(db,live,player.uid(),1,5,"2008-03-01 00:00:00");
        sql(db,"INSERT INTO ims_tpplayergoldreport(player,date,gold_count) VALUES(?,'2008-02-28',100)",
                player.uid());
        var february=(Map<?,?>)player.request("/gold/getPlayerCommissionList",Map.of("year",2008,"month",2));
        var days=(List<?>)february.get("everyDay");
        if (days.size()!=2 || !"142".equals(february.get("count").toString()))
            throw new AssertionError("归档与未归档的历史收益应逐日合并");
        var leapDay=(Map<?,?>)days.get(0);
        var archived=(Map<?,?>)days.get(1);
        if (!"2008-02-29".equals(leapDay.get("date")) || !"42".equals(leapDay.get("goldCount").toString())
                || !"2008-02-28".equals(archived.get("date")) || !"100".equals(archived.get("goldCount").toString()))
            throw new AssertionError("数据库营业日跨天、闰月或分人统计错误");
        var march=(Map<?,?>)player.request("/gold/getPlayerCommissionList",Map.of("year",2008,"month",3));
        if (!"5".equals(march.get("count").toString()))
            throw new AssertionError("月末最后一笔与次月首笔应分开统计");
    }

    /** 同时从后台和普通大厅读回公告，验证富文本和旧客户端正文始终一致。 */
    private static void checkAnnouncement(HallRoomCheck.Client player) throws Exception {
        var admin = OperationsCheck.login("admin");
        String name = "rich-notice-" + UUID.randomUUID();
        String rich = """
                {"type":"doc","content":[{"type":"heading","content":[{"type":"text","text":"维护安排"}]},
                {"type":"bullet","content":[{"type":"text","text":"请稍候","marks":[{"type":"bold"}]}]}]}
                """;
        var values = new HashMap<String,String>(Map.of("name",name,"type","3","content","兼容文本由服务器派生",
                "rich_content",rich,"status","2","start_date","2020-01-01T00:00:00","end_date","2099-01-01T00:00:00"));
        OperationsCheck.call(admin,"ops/content/news",Map.of("values",values),200);
        var items = (List<?>)com.j.joker.game.niuniu.util.Json.parse(OperationsCheck.call(admin,"ops/content/news",null,200));
        Map<?,?> row = items.stream().map(x -> (Map<?,?>)x).filter(x -> name.equals(x.get("name"))).findFirst().orElseThrow();
        Object id = row.get("record_id");
        try {
            String plain = "维护安排\n• 请稍候";
            if (!plain.equals(row.get("content")) || !row.get("rich_content").toString().contains("bold"))
                throw new AssertionError("后台公告预览未保留段落");
            Map<?,?> seen = playerAnnouncement(player,name);
            if (!plain.equals(seen.get("content")) || !row.get("rich_content").equals(seen.get("richContent")))
                throw new AssertionError("大厅与旧客户端正文不一致");
            values.put("rich_content",rich.replace("bold","unknownMark"));
            OperationsCheck.call(admin,"ops/content/news",Map.of("id",id,"values",values),400);
            values.remove("rich_content");
            values.put("content",plain);
            OperationsCheck.call(admin,"ops/content/news",Map.of("id",id,"values",values),200);
            if (playerAnnouncement(player,name).get("richContent")==null) throw new AssertionError("旧后台丢失格式");
            values.put("content","新版普通正文 < >");
            OperationsCheck.call(admin,"ops/content/news",Map.of("id",id,"values",values),200);
            seen=playerAnnouncement(player,name);
            if (!values.get("content").equals(seen.get("content")) || seen.get("richContent")!=null)
                throw new AssertionError("旧 API 替换正文后残留格式");
        } finally {
            OperationsCheck.call(admin,"ops/content/news/delete",Map.of("id",id),200);
        }
    }

    private static Map<?,?> playerAnnouncement(HallRoomCheck.Client player,String name) throws Exception {
        for (Object group : (List<?>)player.request("/baseData/queryAnnouncements",Map.of("type","3")))
            for (Object item : (List<?>)group)
                if (item instanceof Map<?,?> row && name.equals(row.get("name"))) return row;
        throw new AssertionError("大厅未显示新公告");
    }

    public static void main(String[] args)throws Exception{
        var a=HallRoomCheck.Client.register();var b=HallRoomCheck.Client.register();var uid=a.uid();
        checkAnnouncement(a);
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
            sql(db,"INSERT INTO ims_tpgold(userid,isower,owerincome) VALUES(?,1,3000000000)",uid);
            sql(db,"INSERT INTO ims_tpplayergoldreport(player,date,gold_count) VALUES(?,CURRENT_DATE,27)",uid);
            var statement=(Map<?,?>)a.request("/gold/getPlayerCommissionList",Map.of(
                    "year",value(db,"SELECT YEAR(CURRENT_DATE)"), "month",value(db,"SELECT MONTH(CURRENT_DATE)")));
            var days=(List<?>)statement.get("everyDay");
            if (days.size()!=1 || !"3000000000".equals(statement.get("count").toString())
                    || !"3000000000".equals(((Map<?,?>)days.getFirst()).get("goldCount").toString()))
                throw new AssertionError("当月收益应包含当天大额收益且当天仅列一次");
            verifyHistoricalCommission(db,a,b);
            for(String path:List.of("/freeGame/queryGroupGameByOwner","/freeGame/queryActivitiesByOwner","/fortune/getAdvertList","/queryPlayerWaiWeiHistory","/game/queryGameTypeByGold","/game/queryGameConfig"))
                a.request(path,Map.of("provinceId",1,"agentId",1));
            denied(a,"/freeGame/queryFreeGameVersion",Map.of("gameId",2));
            var transfer=Map.of("roomCard",4,"toUserId",b.uid(),"requestId",key);
            a.request("/fortune/giftRoomCard",transfer);a.request("/fortune/giftRoomCard",transfer);
            if(value(db,"SELECT COUNT(*) FROM t_gift_room_card WHERE type=0 AND user_id="+uid)!=1)throw new AssertionError("card gift");
            int[] config={3,4,5,6,2};
            String[] names={"giftOfPlayerFirstLogin","sharSendCardEveryDay","sharSendGoldEveryDay","bindPromoterSendCard","giftOfPlayerFirstLogin2Gold"};
            for(int i=0;i<names.length;i++)sql(db,"INSERT INTO t_config(k,v) VALUES(?,?)",names[i],config[i]);
            if (walletNumber(a,"welcomeGold")!=2 || walletNumber(a,"welcomeCards")!=3) throw new AssertionError("welcome offer");
            a.request("/userFirstLoginSentCard",Map.of());a.request("/userFirstLoginSentCard",Map.of());
            if (walletNumber(a,"firstLogin")!=1 || Long.parseLong(((Map<?,?>)a.request("/playerUser/getUserInfo4GameServer",Map.of())).get("isFirstLogin").toString())!=1) throw new AssertionError("welcome flag");
            a.request("/roomCard/giftRoomCardEveryDay",Map.of());a.request("/roomCard/giftRoomCardEveryDay",Map.of());
            a.request("/userBindingPromoter",Map.of("promoterId",b.uid()));
            b.request("/queryPromoterList",Map.of());
            var claimed=(Map<?,?>)b.request("/getRoomcard",Map.of("userId",uid));
            if (walletNumber(a,"promoterId")!=b.uid() || walletNumber(b,"yaoqingRoomcards")!=Long.parseLong(claimed.get("referralTotal").toString())) throw new AssertionError("referral display");

            denied(a,"/getRoomcard",Map.of("userId",b.uid()));
            sql(db,"INSERT INTO t_task(task_id,squence,parent_id,status,gift,task_term) VALUES(5,7,2,1,'12',10)");
            denied(a,"/task/playerApplyTask",Map.of("taskId",5,"squence",7));
            // 旧版可能已经保存进行中的任务，达标后应更新原行且只发一次奖励。
            String progressTable = "t_player_task" + Math.floorMod(uid,10);
            sql(db,"INSERT INTO "+progressTable+"(player_id,task_id,squence,status) VALUES(?,5,7,0)",uid);
            sql(db,"UPDATE t_user SET recharge_gold=10 WHERE userid=?",uid);
            a.request("/task/playerApplyTask",Map.of("taskId",5,"squence",7));
            a.request("/task/playerApplyTask",Map.of("taskId",5,"squence",7));
            if (value(db,"SELECT COUNT(*) FROM "+progressTable+" WHERE task_id=5 AND squence=7 AND player_id="+uid)!=1 ||
                    value(db,"SELECT status FROM "+progressTable+" WHERE task_id=5 AND squence=7 AND player_id="+uid)!=1)
                throw new AssertionError("未沿用已有任务进度行");
            if(LegacyFlowsCheck.money(uid)!=initial-8)throw new AssertionError("repeated reward");
            sql(db,"INSERT INTO t_goods(name,price,category_type,status) VALUES('local',9,'1','1')");
            long goods=value(db,"SELECT MAX(goods_id) FROM t_goods");
            sql(db,"INSERT INTO t_free_game_total(user_id,total) VALUES(?,10)",uid);
            var exchange=Map.of("goodsId",goods,"requestId",key);
            if(!a.request("/goods/exchange",exchange).equals(a.request("/goods/exchange",exchange)))throw new AssertionError("exchange replay");
            sql(db,"INSERT INTO t_exchange_history(user_id,goods_name,time) VALUES(?,'旧记录','2001-02-03 12:00:00')",uid);
            var exchanges=(List<?>)a.request("/goods/queryExchangeHistory",Map.of());
            var latest=(Map<?,?>)exchanges.getFirst();
            if (exchanges.size()!=2 || !(latest.get("time") instanceof Number millis)
                    || millis.longValue()<1000000000000L || "旧记录".equals(latest.get("goodsName")))
                throw new AssertionError("商城须以毫秒返回最近的兑换记录");
            if(value(db,"SELECT total FROM t_free_game_total WHERE user_id="+uid)!=1)throw new AssertionError("points");
            if (walletNumber(a,"points")!=1 || walletNumber(a,"gold")!=initial-8 || walletNumber(a,"repositoryMony")!=60) throw new AssertionError("wallet summary");
            verifyDailyRollover(db,a);
            denied(a,"/playerRegister2Agent",Map.of("loginName","agent"+uid,"passWord",UUID.randomUUID().toString(),"phone","13900000000"));
            checkAwardPools(db, a, b);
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
        System.out.println("Verified hall routes with player sessions, wallet balances, duplicate requests, referrals, exchange, prize pool enrollment and room ownership.");
    }
}
