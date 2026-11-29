package com.j.joker.game;

import com.j.joker.game.niuniu.util.Json;
import java.sql.*;
import java.util.*;
import redis.clients.jedis.Jedis;
import static com.j.joker.game.ClubLedger.update;

/** 大厅的存取、转赠和领取在 data 的同一 SQL 事务内核对资格并保存回执。 */
record HallWallet(Connection db, Jedis redis, String shard, int uid) {
    private static void require(boolean test,String message){if(!test) throw new IllegalArgumentException(message);}
    private String value(String sql,Object... args)throws SQLException{
        try(var q=db.prepareStatement(sql)){
            for(int i=0;i<args.length;i++) q.setObject(i+1,args[i]);
            try(var rs=q.executeQuery()){return rs.next()?rs.getString(1):null;}
        }
    }
    private long number(String sql,Object... args)throws SQLException{
        var s=value(sql,args);
        return s==null?0:Long.parseLong(s);
    }
    private int config(String key)throws SQLException {
        return Math.toIntExact(number("SELECT v FROM t_config WHERE k=? ORDER BY id DESC LIMIT 1",key));
    }
    private void lock(int id)throws SQLException{
        require(id>0 && number("SELECT userid FROM t_user WHERE userid=? AND deprecated=0 FOR UPDATE",id)==id,"玩家不存在");
    }
    private void cards(int id,int delta)throws SQLException{
        if(delta==0)return;
        if(number("SELECT joker_card_sql FROM t_user WHERE userid=?",id)==0){
            String cached=redis.hget("PLAYER_ROOM_CARD",Integer.toString(id));
            update(db,"UPDATE t_user SET card_count=COALESCE(?,card_count,0),joker_card_sql=1 WHERE userid=?",cached,id);
        }
        require(update(db,"UPDATE t_user SET card_count=card_count+? WHERE userid=? AND card_count+? BETWEEN 0 AND 2147483647",delta,id,delta)==1,"房卡余额不足或超限");
    }
    private void coins(int delta)throws SQLException{
        if(delta!=0) require(update(db,"UPDATE "+shard+" SET money=COALESCE(money,0)+? WHERE mid=? AND COALESCE(money,0)+? BETWEEN 0 AND 2147483647",delta,uid,delta)==1,"金币余额不足或超限");
    }
    private Map<String,Object> reward(int card,int gold,int type,int agent)throws SQLException{
        require(card>=0 && gold>=0 && (card>0 || gold>0),"当前未配置领取奖励");
        cards(uid,card);coins(gold);
        update(db,"INSERT INTO t_player_sharegift_record(player_id,card_cound,gold_cound,type,agent_id,create_time) VALUES(?,?,?,?,?,NOW())",uid,card,gold,type,agent);
        return Map.of("msg","领取成功","cardCount",card,"goldCount",gold);
    }

    Map<String,Object> execute(int action,int a,int b,String key,boolean depositBlocked)throws SQLException{
        boolean paired=action==3 || action==7 || action==8;
        if(paired){require(a!=uid,"双方玩家不能相同");lock(Math.min(uid,a));lock(Math.max(uid,a));} else lock(uid);
        String kind=switch(action){
            case 0,1->"vault";case 2->"commission";case 3->"roomCardGift";case 4->"welcome";
            case 5->"dailyShare";case 6->"task";case 7->"bindPromoter";case 8->"promoterReward";case 9->"paidOrderGold";
            default->throw new IllegalArgumentException("未知业务类型");
        };
        String day=value("SELECT CURRENT_DATE()");
        String id=switch(action){case 4,7->"once"; case 5->day;case 6->a+"-"+b+(a==6?"-"+day:"");case 8->""+a;default->key;};
        String signature=action+"/"+a+"/"+b;
        String prior=value("SELECT arguments FROM joker_hall_receipt WHERE uid=? AND action=? AND request_id=?",uid,kind,id);
        if(prior!=null){
            require(prior.equals(signature),"请求编号已用于其他操作");
            return Json.parseObject(value("SELECT result FROM joker_hall_receipt WHERE uid=? AND action=? AND request_id=?",uid,kind,id));
        }
        require(!depositBlocked, "请先退出当前牌桌");
        Map<String,Object> result=switch(action){
            case 0,1,2 -> savings(action,a);
            case 3 -> {
                require(b>0,"房卡数量无效");cards(uid,-b);cards(a,b);
                update(db,"INSERT INTO t_gift_room_card(user_id,to_user_id,roomcard_num,user_roomcard_num,to_user_roomcard_num,create_time,type,remark) SELECT ?,?,?,x.card_count,y.card_count,NOW(),0,'赠送房卡' FROM t_user x JOIN t_user y ON y.userid=? WHERE x.userid=?",uid,a,b,a,uid);
                yield Map.of("userId",a,"count",b);
            }
            case 9 -> {
                require(a>0,"充值数量无效");
                coins(a);
                yield Map.of("count",a);
            }
            case 4 -> {
                require(number("SELECT first_login FROM t_user WHERE userid=?",uid)==0,"首次登录奖励已领取");
                require(!"0".equals(value("SELECT v FROM t_config WHERE k='firstBlood' ORDER BY id DESC LIMIT 1")), "首登奖励未开放");
                var gift=reward(config("giftOfPlayerFirstLogin"),config("giftOfPlayerFirstLogin2Gold"),4,1);
                update(db,"UPDATE t_user SET first_login=1 WHERE userid=?",uid);yield gift;
            }
            case 5 -> daily();
            case 6 -> task(a,b);
            case 7 -> {
                require(number("SELECT COUNT(*) FROM t_yaoqing_bangding WHERE user_id=?",uid)==0 && number("SELECT is_yaoqing FROM t_user WHERE userid=?",uid)==0,"已绑定推荐人");
                update(db,"INSERT INTO t_yaoqing_bangding(user_id,promoter_id,user_name,promoter_name,date,is_getRoomcard) SELECT x.userid,y.userid,x.nick_name,y.nick_name,NOW(),0 FROM t_user x JOIN t_user y ON y.userid=? WHERE x.userid=?",a,uid);
                update(db,"UPDATE t_user SET is_yaoqing=1 WHERE userid=?",uid);
                int count=config("bindPromoterSendCard");require(count>=0,"推荐奖励无效");cards(uid,count);
                yield Map.of("promoterId",a,"cardCount",count);
            }
            case 8 -> {
                require(update(db,"UPDATE t_yaoqing_bangding SET is_getRoomcard=1 WHERE promoter_id=? AND user_id=? AND COALESCE(is_getRoomcard,0)=0",uid,a)==1,"没有可领取的该玩家推荐奖励");
                int count=config("bindPromoterSendCard");require(count>0,"当前未配置推荐奖励");cards(uid,count);
                update(db,"UPDATE t_user SET yaoqing_roomcards=COALESCE(yaoqing_roomcards,0)+? WHERE userid=?",count,uid);
                long total = number("SELECT yaoqing_roomcards FROM t_user WHERE userid=?",uid);
                yield Map.of("cardCount",count,"userId",a,"referralTotal",total);
            }
            default -> throw new IllegalStateException();
        };
        update(db,"INSERT INTO joker_hall_receipt(uid,action,request_id,arguments,result) VALUES(?,?,?,?,?)",uid,kind,id,signature,Json.write(result));
        return result;
    }

    private Map<String,Object> savings(int action,int count)throws SQLException{
        require(count>0,"请输入正整数");
        if(action==2){
            require(update(db,"UPDATE t_user SET gift_gold=gift_gold-? WHERE userid=? AND gift_gold>=?",count,uid,count)==1,"可领取收益不足");
            coins(count);
        }else{
            int delta=action==0?count:-count;
            require(update(db,"UPDATE "+shard+" SET money_repository=COALESCE(money_repository,0)+? WHERE mid=? AND COALESCE(money_repository,0)+?>=0",delta,uid,delta)==1,"仓库余额不足");
            coins(-delta);
        }
        update(db,"INSERT INTO repository_access_record(player_id,type,gold_count,create_time) VALUES(?,?,?,NOW())",uid,action==2?3:action,count);
        return Map.of("msg","操作成功","count",count);
    }
    private Map<String,Object> daily()throws SQLException{
        require(number("SELECT COUNT(*) FROM t_player_sharegift_record WHERE player_id=? AND type=1 AND create_time>=CURRENT_DATE()",uid)==0 &&
                number("SELECT COUNT(*) FROM t_user WHERE userid=? AND DATE(birthday)=CURRENT_DATE()",uid)==0,"今天已领取");
        int agent=Math.toIntExact(number("SELECT agent_id FROM t_user WHERE userid=?",uid));
        boolean sponsored=agent>0 && number("SELECT is_share FROM ims_tpuser WHERE id=?",agent)==1;
        int card=config(sponsored?"sharSendCardEveryDay4Agent":"sharSendCardEveryDay");
        int gold=config(sponsored?"sharSendGoldEveryDay4Agent":"sharSendGoldEveryDay");
        var result=reward(card,gold,1,sponsored?agent:1);
        if(sponsored)update(db,"UPDATE ims_tpuser SET usegold_share=COALESCE(usegold_share,0)+? WHERE id=?",gold,agent);
        update(db,"UPDATE t_user SET birthday=NOW(),gift_times=COALESCE(gift_times,0)+1 WHERE userid=?",uid);
        return result;
    }
    private Map<String,Object> task(int task,int stage)throws SQLException{
        require(Set.of(4,5,6).contains(task) && stage>=0 && (task==5 || stage==0),"任务编号无效");
        String filter=" FROM t_task WHERE task_id=? AND squence=? AND parent_id>0 AND status=1";
        String gift=value("SELECT gift"+filter,task,stage);
        require(gift!=null,"任务未开放");
        int term=Math.toIntExact(number("SELECT task_term"+filter,task,stage));
        String progress="t_player_task"+Math.floorMod(uid,10);
        if(task!=6)require(number("SELECT COUNT(*) FROM "+progress+" WHERE player_id=? AND task_id=? AND squence=? AND status=1",uid,task,stage)==0,"奖励已领取");
        Map<String,Object> result;
        if(task==4){
            require(number("SELECT COUNT(*) FROM t_user WHERE agent_id=?",uid)>=term,"尚未达到绑定人数");
            result=Map.of("msg","已完成绑定任务");
        }else if(task==5){
            require(number("SELECT recharge_gold FROM t_user WHERE userid=?",uid)>=term,"尚未达到充值条件");
            result=reward(0,Integer.parseInt(gift),6,1);
        }else{
            require(number("SELECT COUNT(*) FROM t_player_sharegift_record WHERE player_id=? AND type=8 AND create_time>=CURRENT_DATE()",uid)==0,"今天已领取");
            var v=Json.parseObject(gift);
            result=reward(Integer.parseInt(""+v.getOrDefault("roomCard",0)),Integer.parseInt(""+v.getOrDefault("gold",0)),8,1);
        }
        if(number("SELECT COUNT(*) FROM "+progress+" WHERE player_id=? AND task_id=? AND squence=?",uid,task,stage)==0)
            update(db,"INSERT INTO "+progress+"(player_id,task_id,squence,status) VALUES(?,?,?,1)",uid,task,stage);
        else update(db,"UPDATE "+progress+" SET status=1 WHERE player_id=? AND task_id=? AND squence=?",uid,task,stage);
        return result;
    }
}
