import com.j.joker.game.niuniu.util.Json;
import java.net.http.HttpClient;
import java.sql.Connection;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;

/** 空库真实接口回归：按营业日还原牌局、排期变化以及分享渠道的并发计数。 */
public class ActivityOperationsCheck {
    private static String call(HttpClient c,String path,Object body,int status) throws Exception {
        return OperationsCheck.call(c,"ops/"+path,body,status);
    }
    private static List<?> list(HttpClient c,String path) throws Exception {
        return (List<?>)Json.parse(call(c,path,null,200));
    }
    private static Map<?,?> find(List<?> rows,String key,Object value) {
        return rows.stream().map(r->(Map<?,?>)r).filter(r->String.valueOf(value).equals(String.valueOf(r.get(key))))
                .findFirst().orElseThrow(()->new AssertionError("缺少 "+key+"="+value));
    }
    private static void expect(Object value,Object expected) {
        if (!Objects.equals(Objects.toString(value,null),Objects.toString(expected,null)))
            throw new AssertionError("期望 "+expected+" 实际 "+value);
    }
    private static void sql(Connection c,String statement,Object... args) throws Exception {
        HallOperationsCheck.sql(c,statement,args);
    }
    private static long last(Connection db) throws Exception {
        return HallOperationsCheck.value(db,"SELECT LAST_INSERT_ID()");
    }
    private static void channels(Connection db,HttpClient admin,HttpClient support,HttpClient finance,HttpClient guest) throws Exception {
        sql(db,"INSERT INTO joker_ops_article(title,content,published) VALUES('渠道回归','正文',1)"); long a=last(db);
        sql(db,"INSERT INTO joker_ops_article(title,content,published) VALUES('其他文章','正文',1)"); long other=last(db);
        String path="promotion/articles/"+a+"/channels";
        var name=Map.of("name","会员群");
        try {
            call(guest,path,null,401);call(finance,path,name,403);
            String token=(String)Json.parseObject(call(support,path,name,200)).get("token");
            expect(Json.parseObject(call(support,path,name,200)).get("token"),token);
            call(guest,"article/"+a,null,200);
            call(guest,"article/"+other+"?channel="+token,null,200);
            call(guest,"article/"+a+"?channel=unknown",null,200);
            try(var threads=Executors.newFixedThreadPool(4)) {
                List<Future<String>> visits=new ArrayList<>();
                for(int i=0;i<8;i++)visits.add(threads.submit(()->call(guest,"article/"+a+"?channel="+token,null,200)));
                for(var visit:visits)visit.get();
            }
            var row=find(list(support,path),"token",token);
            expect(row.get("visits"),8);
            if(row.get("last_visited_at")==null)throw new AssertionError("漏记访问时间");
            sql(db,"UPDATE joker_ops_article SET published=0 WHERE id=?",a);
            call(guest,"article/"+a+"?channel="+token,null,404);
            call(support,path,name,404);
            call(support,path,null,404);
            expect(find(list(admin,path),"token",token).get("visits"),8);
        } finally {sql(db,"DELETE FROM joker_ops_article WHERE id IN (?,?)",a,other);}
    }
    private static void schedule(Connection db,HttpClient admin,HttpClient finance) throws Exception {
        String tag="schedule-"+UUID.randomUUID();
        String insert="INSERT INTO t_announcement(name,type,content,status,start_date,end_date) VALUES(?,2,'排期回归',?,?,?)";
        try {
            sql(db,insert,tag+"-live","2","2001-01-01","2090-01-01");
            sql(db,insert,tag+"-upcoming","2","2090-01-02","2091-01-01");
            sql(db,insert,tag+"-draft","1","2001-01-01","2090-01-01");
            sql(db,insert,tag+"-ended","2","2001-01-01","2001-02-01");
            sql(db,insert,tag+"-invalid","2",null,"2090-01-01");
            for(String phase:List.of("upcoming","live","ended","draft","invalid")) {
                var rows=list(admin,"content/news?phase="+phase);
                expect(find(rows,"name",tag+"-"+phase).get("phase"),phase);
                if(rows.stream().anyMatch(r->!phase.equals(((Map<?,?>)r).get("phase"))))throw new AssertionError("混入其他排期");
            }
            var original=find(list(admin,"content/news?phase=upcoming"),"name",tag+"-upcoming");
            if (!original.keySet().containsAll(List.of("record_id","start_date","end_date","rich_content")))
                throw new AssertionError("公告编辑字段必须沿用蛇形键和原主键");
            var updated=Map.of("name",tag+"-upcoming","type","2","content","编辑后","status","2",
                    "start_date","2090-01-02T00:00:00","end_date","2091-01-01T00:00:00");
            call(admin,"content/news",Map.of("id",original.get("record_id"),"values",updated),200);
            var changed=find(list(admin,"content/news?phase=upcoming"),"record_id",original.get("record_id"));
            expect(changed.get("content"),"编辑后");
            expect(HallOperationsCheck.value(db,"SELECT COUNT(*) FROM t_announcement WHERE name='"+tag+"-upcoming'"),1);
            call(finance,"content/news?phase=upcoming",null,403);
            call(admin,"content/news?phase=unknown",null,400);
            // 公告走已登录大厅 HTTP 接口，无需申请 TCP 游戏连接或开桌凭据。
            var account=Map.of("username","Notice_"+UUID.randomUUID().toString().substring(0,8),
                    "password",UUID.randomUUID().toString(),"device",2);
            HallRoomCheck.post("/playerUser/username/register",account,true);
            var login=(Map<?,?>)HallRoomCheck.post("/playerUser/username/login",account,true);
            var params=Map.of("type","2","XYUid",login.get("userId"),"XYToken",login.get("token"));
            String first=Json.write(HallRoomCheck.post("/baseData/queryAnnouncements",params,false));
            if(!first.contains(tag+"-live") || first.contains(tag+"-upcoming"))throw new AssertionError("大厅走马灯排期");
            // 模拟时钟穿过发布窗口，期间不经由运营写接口清缓存。
            sql(db,"UPDATE t_announcement SET end_date='2002-01-01' WHERE name=?",tag+"-live");
            sql(db,"UPDATE t_announcement SET start_date='2001-01-01' WHERE name=?",tag+"-upcoming");
            String second=Json.write(HallRoomCheck.post("/baseData/queryAnnouncements",params,false));
            if(second.contains(tag+"-live") || !second.contains(tag+"-upcoming"))throw new AssertionError("走马灯仍引用过期缓存");
        } finally {sql(db,"DELETE FROM t_announcement WHERE name LIKE ?",tag+"%");}
    }
    private static void activity(Connection db,HttpClient support,HttpClient finance) throws Exception {
        String testDay="2014-10-09";
        long start=LocalDate.parse(testDay).atStartOfDay(ZoneId.of("Asia/Shanghai")).toEpochSecond();
        int first=86_000_001, second=86_000_002;
        int club=839761, retiredTid=(101 << 16) | 217;
        String uuid=UUID.randomUUID().toString(), older=UUID.randomUUID().toString(), hundred=UUID.randomUUID().toString();
        String path="activity-days?day="+testDay;
        sql(db,"INSERT INTO t_activity(level,group_id,create_date) VALUES(302,?,FROM_UNIXTIME(?))",club,start);
        long bull=last(db);
        try {
            for(int code:List.of(first,second)) {
                sql(db,"INSERT INTO joker_friend_table(code,level,owner_uid,create_key,journal,created_ms) VALUES(?,324,99,?,'{}',?)",code,uuid+code,(start+(code==first?0:86400))*1000);
                sql(db,"INSERT INTO joker_friend_seat(code,uid,level,position) VALUES(?,41,324,0),(?,42,324,1)",code,code);
                sql(db,"INSERT INTO joker_friend_round_score(code,round_no,uid,points) VALUES(?,1,41,1),(?,1,42,-1)",code,code);
                sql(db,"INSERT INTO joker_friend_replay(code,round_no,deal_no,journal,outcome,archived_at) VALUES(?,1,1,'{}','REDEAL','2014-10-08 16:00:00'),(?,1,2,'{}','SETTLED','2014-10-09 15:59:59')",code,code);
            }
            sql(db,"INSERT INTO joker_friend_replay(code,round_no,deal_no,journal,outcome,archived_at) VALUES(?,2,1,'{}','DISSOLVED','2014-10-08 16:00:00'),(?,2,1,'{}','DISSOLVED','2014-10-09 16:00:00')",first,second);
            sql(db,"INSERT INTO joker_douniu_settlement(round_id,game_id,balances) VALUES(?,1,'41:100:104,42:100:96,43:100:105,44:100:95,0:100:100,99:5:5')",uuid);
            sql(db,"INSERT INTO t_free_game_round(activity_id,level,group_id,round_index,end_time,content,douniu_round_id) VALUES(?,302,?,1,FROM_UNIXTIME(?),?,?)",bull,club,start,Json.write(Map.of("userinfos",List.of(Map.of("uid",41),Map.of("uid",42)),
                    "side",Map.of("dealer",44,"positions",List.of(Map.of("uid",43,"amount",5,"seat",0))))),uuid);
            // 早期战绩只存座位，旁观下注者仍能由本局余额凭据恢复，跨局玩家只计一次。
            sql(db,"INSERT INTO joker_douniu_settlement(round_id,game_id,balances) VALUES(?,1,'41:104:104,42:96:91,45:50:55')",older);
            sql(db,"INSERT INTO t_free_game_round(activity_id,level,group_id,round_index,end_time,content,douniu_round_id) VALUES(?,302,?,2,FROM_UNIXTIME(?),?,?)",bull,club,start+1,Json.write(Map.of("userinfos",List.of(Map.of("uid",41),Map.of("uid",42)))),older);
            sql(db,"INSERT INTO joker_hundred_room(tid,level_id,banker_seats) VALUES(?,101,1)",retiredTid);
            sql(db,"INSERT INTO joker_hundred_round(id,tid,deadline,area_limit,bankers,cards,receipt,closed_at) VALUES(?,?,1,100,'[]','[]',?,?)",hundred,retiredTid,"[{\"uid\":41},{\"uid\":42}]",start*1000);
            // 删除配置模拟桌子退役；已结算的局仍按协议桌号还原到原来的百人场。
            sql(db,"DELETE FROM joker_hundred_room WHERE tid=?",retiredTid);
            call(finance,path,null,403);
            var report=Json.parseObject(call(support,path,null,200));
            var games=(List<?>)report.get("games");
            var friend=(Map<?,?>)find(games,"level",324).get("counts");
            expect(friend.get("opened"),1);expect(friend.get("rounds"),2);expect(friend.get("players"),2);expect(friend.get("dissolved"),1);
            if (!((List<?>)friend.get("partial")).contains("opened")) throw new AssertionError("历史覆盖区间丢失");
            var hundredCounts=(Map<?,?>)find(games,"level",101).get("counts");
            expect(hundredCounts.get("opened"),null);expect(hundredCounts.get("dissolved"),null);
            expect(hundredCounts.get("rounds"),1);expect(hundredCounts.get("players"),2);
            var byClub=Json.parseObject(call(support,path+"&club="+club+"&level=302",null,200));
            var room=find((List<?>)byClub.get("rooms"),"code",bull);
            expect(room.get("kind"),"activity");
            var c=(Map<?,?>)room.get("counts");
            expect(c.get("opened"),1);expect(c.get("rounds"),2);expect(c.get("players"),5);
            var other=Json.parseObject(call(support,path+"&club="+(club+1)+"&level=302",null,200));
            expect(((List<?>)other.get("rooms")).size(),0);
            var filtered=Json.parseObject(call(support,path+"&level=324&summaryOnly=true",null,200));
            expect(((List<?>)filtered.get("games")).size(),1);expect(((List<?>)filtered.get("rooms")).size(),0);
            expect(find((List<?>)filtered.get("games"),"level",324).get("name"),"斗地主");
            var detail=Json.parseObject(call(support,path+"&level=324",null,200));
            expect(((List<?>)detail.get("rooms")).size(),2);
            expect(find((List<?>)detail.get("rooms"),"code",first).get("kind"),"friend");
            call(support,path+"&club="+club+"&level=324",null,400);
        } finally {
            sql(db,"DELETE FROM joker_friend_replay WHERE code IN (?,?)",first,second);
            sql(db,"DELETE FROM joker_friend_round_score WHERE code IN (?,?)",first,second);
            sql(db,"DELETE FROM joker_friend_seat WHERE code IN (?,?)",first,second);
            sql(db,"DELETE FROM joker_friend_table WHERE code IN (?,?)",first,second);
            sql(db,"DELETE FROM joker_hundred_round WHERE id=?",hundred);
            sql(db,"DELETE FROM joker_hundred_room WHERE tid=?",retiredTid);
            sql(db,"DELETE FROM t_free_game_round WHERE douniu_round_id IN (?,?)",uuid,older);
            sql(db,"DELETE FROM joker_douniu_settlement WHERE round_id IN (?,?)",uuid,older);
            sql(db,"DELETE FROM t_activity WHERE activity_id=?",bull);
        }
    }
    public static void main(String[] args) throws Exception {
        var admin=OperationsCheck.login("admin"); var support=OperationsCheck.login("support");
        var finance=OperationsCheck.login("finance"); var guest=OperationsCheck.client();
        try(Connection db=VariantsWireCheck.db()) {
            channels(db,admin,support,finance,guest);
            schedule(db,admin,finance);
            activity(db,support,finance);
        }
        System.out.println("已验证公告排期、渠道并发访问、历史下限与三类玩法按北京时间的开房/结算/参玩明细。");
    }
}
