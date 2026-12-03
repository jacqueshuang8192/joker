import com.j.joker.game.niuniu.util.Json;
import com.j.joker.game.tables.domain.FriendRules;
import java.net.http.HttpClient;
import java.sql.Connection;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;

/** 使用一次性整栈的真实岗位、工单和归档牌谱，验证并发和隐私边界。 */
public class OperationsDeskCheck {
    static final String BASE="ops/workbench/cases";
    static void check(boolean ok,String why) { if(!ok) throw new AssertionError(why); }
    static List<?> get(HttpClient who,String path) throws Exception {
        return (List<?>)Json.parse(OperationsCheck.call(who,path,null,200));
    }
    static void sql(Connection db,String stmt,Object... args) throws Exception { HallOperationsCheck.sql(db,stmt,args); }
    static long value(Connection db,String stmt) throws Exception { return HallOperationsCheck.value(db,stmt); }

    static void queue(Connection db,HttpClient support,HttpClient admin,HttpClient finance) throws Exception {
        long sample=710000001;
        for(int i=0;i<101;i++) sql(db,"INSERT INTO joker_ops_case(uid,opened_by,category,description) VALUES(?,'support','测试','积压')",sample);
        String list="ops/cases?uid="+sample;
        var first=get(support,list);
        check(first.size()==100,"兼容旧查询的 100 条上限");
        var last=(Map<?,?>)first.getLast();
        var older=get(support,list+"&before="+last.get("id"));
        check(older.size()==1,"应能翻页查询第 101 张工单");
        long oldId=((Number)((Map<?,?>)older.getFirst()).get("id")).longValue();
        check(get(support,"ops/cases?state=all&id="+oldId).size()==1,"按工单号检索");
        check(get(support,"ops/cases?uid="+(sample+1)+"&id="+oldId).isEmpty(),"UID 与单号需同时匹配");

        String sourceText="匿名历史反馈".repeat(125);
        sql(db,"INSERT INTO t_feedback(content,date) VALUES(?,NOW())",sourceText);
        long feedback=value(db,"SELECT LAST_INSERT_ID()");
        var source=Map.of("id",feedback,"kind","feedback");
        String convert=BASE+"/from-source";
        OperationsCheck.call(finance,convert,source,403);
        long caseId;
        try(var pool=Executors.newFixedThreadPool(2)) {
            var attempts=pool.invokeAll(List.<Callable<String>>of(
                    ()->OperationsCheck.call(admin,convert,source,200),()->OperationsCheck.call(support,convert,source,200)));
            var a=Json.parseObject(attempts.getFirst().get());
            check(a.equals(Json.parseObject(attempts.getLast().get())),"同一个反馈被重复转单");
            caseId=((Number)a.get("id")).longValue();
        }
        var ticket=(Map<?,?>)get(support,"ops/cases?id="+caseId).getFirst();
        check(ticket.get("uid")==null && sourceText.equals(ticket.get("description")),"转单必须保留匿名 UID 及完整原文");
        sql(db,"INSERT INTO ims_tpcomplaint(user_id,advice) VALUES(?,?)",sample,"充值反馈");
        long complaint=value(db,"SELECT LAST_INSERT_ID()");
        var converted=Json.parseObject(OperationsCheck.call(support,convert,Map.of("id",complaint,"kind","complaints"),200));
        check(!converted.get("id").equals(ticket.get("id")),"不同来源不能共用工单");
        String path=BASE+"/"+caseId;
        var targets=get(support,BASE+"/operators");
        check(targets.containsAll(List.of("admin","support"))&&!targets.contains("finance"),"仅展示可接单的岗位");
        OperationsCheck.call(support,path+"/assignment",Map.of("next","support"),200);
        OperationsCheck.call(admin,path+"/assignment",Map.of("next","admin"),409);
        OperationsCheck.call(support,path+"/assignment",Map.of("next","finance","previous","support"),400);
        OperationsCheck.call(support,path+"/assignment",Map.of("next","admin","previous","support"),200);
        OperationsCheck.call(admin,path+"/notes",Map.of("text","已联系玩家"),200);
        OperationsCheck.call(admin,"ops/cases/"+caseId+"/resolve",Map.of("resolution","已核对"),200);
        OperationsCheck.call(admin,path+"/notes",Map.of("text","迟到的更新"),409);
        var events=get(support,path+"/history");
        check(events.size()==5 && events.toString().contains("已联系玩家") && events.toString().contains("已核对"),"处理历史记录不完整");
        check(get(support,"ops/cases?id="+caseId+"&state=resolved").size()==1,"结单后检索");
        OperationsCheck.call(finance,path+"/history",null,403);
        OperationsCheck.call(OperationsCheck.client(),"ops/cases",null,401);
    }

    static void access(HttpClient admin,String path,Map<String,?> fields) throws Exception {
        OperationsCheck.call(admin,"ops/access/"+path,fields,200);
    }

    static Map<?,?> ticket(HttpClient admin,long id) throws Exception {
        return (Map<?,?>)get(admin,"ops/cases?state=all&id="+id).getFirst();
    }

    static void changeAccount(HttpClient admin,long id,String name,long role,boolean enabled) throws Exception {
        access(admin,"accounts",Map.of("id",id,"login",name,"roleId",role,"enabled",enabled));
    }

    static void staffChanges(Connection db,HttpClient admin) throws Exception {
        String before="desk_shift_old",after="desk_shift_new",secret=UUID.randomUUID().toString();
        access(admin,"roles",Map.of("title","交接测试客服","permissions",List.of("tickets")));
        access(admin,"roles",Map.of("title","交接测试查询员","permissions",List.of("players")));
        long deskRole=value(db,"SELECT id FROM joker_ops_role WHERE title='交接测试客服'");
        long readerRole=value(db,"SELECT id FROM joker_ops_role WHERE title='交接测试查询员'");
        access(admin,"accounts",Map.of("login",before,"roleId",deskRole,"enabled",true,"password",secret));
        var owner=OperationsCheck.client();
        OperationsCheck.call(owner,"ops/login",Map.of("username",before,"password",secret),200);
        long account=value(db,"SELECT id FROM joker_ops_account WHERE login='desk_shift_old'");
        sql(db,"INSERT INTO joker_ops_case(uid,opened_by,category,description) VALUES(71008651,'admin','测试','交接中')");
        long pending=value(db,"SELECT LAST_INSERT_ID()");
        sql(db,"INSERT INTO joker_ops_case(uid,opened_by,category,description) VALUES(71008651,'admin','测试','保留署名')");
        long closed=value(db,"SELECT LAST_INSERT_ID()");
        String assign=BASE+"/"+pending+"/assignment";
        OperationsCheck.call(owner,assign,Map.of("next",before),200);
        OperationsCheck.call(owner,BASE+"/"+closed+"/assignment",Map.of("next",before),200);
        OperationsCheck.call(owner,"ops/cases/"+closed+"/resolve",Map.of("resolution","交班前结单"),200);
        changeAccount(admin,account,after,deskRole,true);
        check(after.equals(ticket(admin,pending).get("assignee")),"账号改名须带走未结工单");
        var old=ticket(admin,closed);
        check(before.equals(old.get("assignee"))&&before.equals(old.get("resolved_by")),"改名不应改写历史结单署名");
        check(value(db,"SELECT COUNT(*) FROM joker_ops_case_event WHERE case_id="+pending+" AND action='认领' AND operator_name='desk_shift_old'")==1,
                "原认领事件的操作者必须保留旧登录名");
        changeAccount(admin,account,after,readerRole,true);
        check(ticket(admin,pending).get("assignee")==null,"调到无权限岗位仍占有工单");
        OperationsCheck.call(admin,assign,Map.of("next",after),400);
        changeAccount(admin,account,after,deskRole,true);
        OperationsCheck.call(admin,assign,Map.of("next",after),200);
        access(admin,"roles",Map.of("id",deskRole,"title","交接测试客服","permissions",List.of("players")));
        check(ticket(admin,pending).get("assignee")==null,"撤销岗位客服权限应释放工单");
        OperationsCheck.call(admin,assign,Map.of("next",after),400);
        access(admin,"roles",Map.of("id",deskRole,"title","交接测试客服","permissions",List.of("tickets")));
        OperationsCheck.call(admin,assign,Map.of("next",after),200);
        changeAccount(admin,account,after,deskRole,false);
        check(ticket(admin,pending).get("assignee")==null,"停用账号应释放工单");
        changeAccount(admin,account,after,deskRole,true);

        // 指派先提交时停用必须释放；停用先提交时指派必须被拒绝。两种顺序下最终结果一致。
        try(var pool=Executors.newFixedThreadPool(2)) {
            var start=new CountDownLatch(1);
            var disabled=pool.submit(()->{start.await();changeAccount(admin,account,after,deskRole,false);return true;});
            var assigned=pool.submit(()->{
                start.await();
                var req=java.net.http.HttpRequest.newBuilder(java.net.URI.create("http://127.0.0.1:8080/hbiInterface/"+assign))
                        .header("X-Joker-Ops","1").header("Content-Type","application/json")
                        .POST(java.net.http.HttpRequest.BodyPublishers.ofString(Json.write(Map.of("next",after)))).build();
                return admin.send(req,java.net.http.HttpResponse.BodyHandlers.discarding()).statusCode();
            });
            start.countDown();
            disabled.get();
            check(Set.of(200,400).contains(assigned.get()),"并发指派和停用应有确定结果");
        }
        check(ticket(admin,pending).get("assignee")==null,"并发指派给已停用员工");
        changeAccount(admin,account,after,deskRole,true);
        OperationsCheck.call(admin,assign,Map.of("next",after),200);
        access(admin,"accounts/delete",Map.of("id",account));
        check(ticket(admin,pending).get("assignee")==null,"已删除账号的工单应可重新认领");
        OperationsCheck.call(admin,assign,Map.of("next","support"),200);
        check(value(db,"SELECT COUNT(*) FROM joker_ops_case_event WHERE case_id="+pending+" AND action='释放工单'")>=4,
                "换岗、撤权、停用及删除均须追加交接记录");
        access(admin,"roles/delete",Map.of("id",deskRole)); access(admin,"roles/delete",Map.of("id",readerRole));
    }

    static void rooms(Connection db,HttpClient support,HttpClient finance) throws Exception {
        int code=88008652, uid=71008650;
        var rules=FriendRules.LANDLORD;
        var deck=rules.deck(new Random(302));
        var game=rules.start(deck);
        var action=game.automatic(game.currentSeat());
        String journal=Json.write(Map.of("deck",deck,"moves",List.of(Map.of("seat",action.seat(),"action",action.action(),"cards",action.cards()))));
        sql(db,"INSERT INTO joker_friend_table(code,level,owner_uid,create_key,phase,journal,revision,changed_at) "
                +"VALUES(?,?,?,'case-replay','ACTIVE','{}',1,UTC_TIMESTAMP())",code,rules.level,uid);
        try {
            for(int i=0;i<rules.seats;i++) sql(db,"INSERT INTO joker_friend_seat(code,uid,level,position) VALUES(?,?,?,?)",code,uid+i,rules.level,i);
            sql(db,"INSERT INTO joker_friend_replay(code,round_no,deal_no,journal,outcome) VALUES(?,1,1,?,'REDEAL'),(?,2,1,?,'REDEAL')",code,journal,code,journal);
            String base="ops/workbench/friend-rooms", table=base+"/"+code;
            Instant today=Instant.now().truncatedTo(java.time.temporal.ChronoUnit.DAYS);
            String range="&since="+today.minusSeconds(86400)+"&until="+today.plusSeconds(86400);
            check(get(support,base+"?uid="+uid+range).toString().contains(""+code),"UID 加时间没找到好友桌");
            check(get(support,base+"?uid="+(uid+20)+range).isEmpty(),"查房串到其他玩家");
            check(get(support,table+"/deals").isEmpty(),"重发牌后未结算的牌谱不应列出");
            String replay=table+"/replay?round=1&deal=1";
            OperationsCheck.call(support,replay,null,404);
            sql(db,"INSERT INTO joker_friend_replay(code,round_no,deal_no,journal,outcome) VALUES(?,1,2,?,'DISSOLVED')",code,journal);
            check(get(support,table+"/deals").size()==2,"同局封存后应该开放两个片段");
            OperationsCheck.call(finance,replay,null,403);
            OperationsCheck.call(OperationsCheck.client(),replay,null,401);
            var start=Json.parseObject(OperationsCheck.call(support,replay+"&step=0",null,200));
            var end=Json.parseObject(OperationsCheck.call(support,replay+"&step=-1",null,200));
            check(start.containsKey("hands")&&!start.containsKey("move")&&end.containsKey("move")
                    &&((Number)end.get("step")).intValue()==1,"封存牌谱必须能按步查看");
            OperationsCheck.call(support,table+"/replay?round=2&deal=1",null,404);
            check(value(db,"SELECT COUNT(*) FROM joker_ops_audit WHERE action='复核好友桌牌谱' AND subject='"+code+"'")>=2,"查牌谱未留痕");
        } finally {
            // 不留下假活动房，后续的真实牌桌超时扫描会继续运行。
            sql(db,"DELETE FROM joker_friend_replay WHERE code=?",code);
            sql(db,"DELETE FROM joker_friend_seat WHERE code=?",code);
            sql(db,"DELETE FROM joker_friend_table WHERE code=?",code);
        }
    }

    static Map<?,?> playerJson(HallRoomCheck.Client player,String method,String path,Object body) throws Exception {
        String sep = path.contains("?") ? "&" : "?";
        String url = "http://127.0.0.1:8080/hbiInterface" + path + sep
                + "XYUid=" + player.uid() + "&XYToken=" + java.net.URLEncoder.encode(player.token(), java.nio.charset.StandardCharsets.UTF_8);
        var builder = java.net.http.HttpRequest.newBuilder(java.net.URI.create(url));
        if ("POST".equals(method)) {
            builder.header("Content-Type","application/json")
                    .POST(java.net.http.HttpRequest.BodyPublishers.ofString(Json.write(body==null?Map.of():body)));
        } else {
            builder.GET();
        }
        var res = OperationsCheck.client().send(builder.build(), java.net.http.HttpResponse.BodyHandlers.ofString());
        check(res.statusCode()==200, path + " -> HTTP " + res.statusCode() + " " + res.body());
        var parsed = Json.parseObject(res.body());
        check("0".equals(String.valueOf(parsed.get("returnCode"))), path + " -> " + res.body());
        return (Map<?,?>) parsed.get("data");
    }

    static void customerService(Connection db,HttpClient support,HttpClient admin,HttpClient finance) throws Exception {
        // 1. 客服配置保存与公开接口核验
        var cfg = Json.parseObject(OperationsCheck.call(admin,"ops/support-config",null,200));
        check(Boolean.TRUE.equals(cfg.get("enabled")) && Boolean.TRUE.equals(cfg.get("onlineChatEnabled")),"默认客服配置未开启");
        OperationsCheck.call(admin,"ops/support-config",Map.of(
                "enabled",true,"onlineChatEnabled",true,"ticketEnabled",true,
                "serviceTitle","强运在线客服","serviceHours","每日 08:00 - 24:00",
                "welcomeMessage","您好，客服全天为您服务。","offlineMessage","请提交工单留言。",
                "contactHint","官方微信 qy_service","externalUrl","https://help.example.com/chat",
                "quickQuestionsRaw","怎么核销？|联系客服即可核销。"),200);
        var pub = Json.parseObject(OperationsCheck.call(OperationsCheck.client(),"public/support-config",null,200));
        check("强运在线客服".equals(pub.get("serviceTitle")) && ((List<?>)pub.get("quickQuestions")).size()==1,"公开客服配置未生效");
        OperationsCheck.call(finance,"ops/support-config",null,403);

        // 2. 玩家注册并登录，发送在线客服消息（含 clientMsgId 幂等）
        var player = HallRoomCheck.Client.register();
        var summary0 = playerJson(player,"GET","/support/summary",null);
        check(((Number)summary0.get("totalUnread")).intValue()==0,"初始未读数应为 0");
        String msgKey = "msg_" + UUID.randomUUID().toString().replace("-","").substring(0,16);
        var sent1 = playerJson(player,"POST","/support/chat/send",Map.of("content","请问积分兑换码怎么核销？","clientMsgId",msgKey));
        var sent2 = playerJson(player,"POST","/support/chat/send",Map.of("content","请问积分兑换码怎么核销？","clientMsgId",msgKey));
        check(Boolean.TRUE.equals(sent2.get("duplicate")),"重复 clientMsgId 应幂等去重");
        long sessionId = ((Number)sent1.get("sessionId")).longValue();

        // 3. 客服后台拉取会话队列、阅读清零客服未读、回复玩家（自动认领 + 累加玩家未读）
        OperationsCheck.call(finance,"ops/workbench/chat/sessions",null,403);
        var list = Json.parseObject(OperationsCheck.call(support,"ops/workbench/chat/sessions?status=open&scope=unread",null,200));
        check(list.toString().contains(String.valueOf(player.uid())),"新咨询未出现在待回复客服队列");
        var thread = Json.parseObject(OperationsCheck.call(support,"ops/workbench/chat/sessions/"+sessionId+"/messages",null,200));
        check(((List<?>)thread.get("messages")).size()==1,"会话消息数应为 1");
        OperationsCheck.call(support,"ops/workbench/chat/sessions/"+sessionId+"/reply",Map.of("content","您好，请提供兑换码，我们立即为您核销。"),200);
        var overview = Json.parseObject(OperationsCheck.call(support,"ops/workbench/overview",null,200));
        check(overview.containsKey("unreadChats"),"总览应包含待回复客服计数");

        // 4. 玩家端看到未读红点，拉取消息后清零未读
        var summary1 = playerJson(player,"GET","/support/summary",null);
        check(((Number)summary1.get("chatUnread")).intValue()==1,"客服回复后玩家端未读应为 1");
        var playerMsgs = playerJson(player,"GET","/support/chat/messages?afterId=0&markRead=true",null);
        check(((List<?>)playerMsgs.get("messages")).size()==2,"玩家端应看到双方 2 条对话");
        var summary2 = playerJson(player,"GET","/support/summary",null);
        check(((Number)summary2.get("chatUnread")).intValue()==0,"玩家打开聊天后未读应清零");

        // 5. 客服将在线会话一键转为正式工单，并测试结束/重开会话
        var converted = Json.parseObject(OperationsCheck.call(support,"ops/workbench/chat/sessions/"+sessionId+"/to-case",
                Map.of("category","兑换核销","title","客服转单测试","description","玩家咨询积分核销"),200));
        long chatCaseId = ((Number)converted.get("id")).longValue();
        OperationsCheck.call(support,"ops/workbench/chat/sessions/"+sessionId+"/status",Map.of("status","closed"),200);
        // 玩家在会话关闭后再次发言应自动重开会话
        playerJson(player,"POST","/support/chat/send",Map.of("content","谢谢，已收到工单号"));
        var reopened = Json.parseObject(OperationsCheck.call(support,"ops/workbench/chat/sessions/"+sessionId+"/messages",null,200));
        check("open".equals(((Map<?,?>)reopened.get("session")).get("status")),"玩家再次发言后已结束的会话应自动重开");

        // 6. 玩家自助提交工单（含 requestId 幂等），测试公开回复与内部跟进的隐私隔离
        String reqKey = "tkt_" + UUID.randomUUID().toString().replace("-","").substring(0,16);
        var t1 = playerJson(player,"POST","/support/tickets/create",Map.of(
                "category","结算争议","title","好友桌积分核对","contact","wx_test",
                "roomKind","friend","roomCode","12345678","description","请核对第 3 局积分明细是否准确","requestId",reqKey));
        var t2 = playerJson(player,"POST","/support/tickets/create",Map.of(
                "category","结算争议","title","好友桌积分核对","contact","wx_test",
                "roomKind","friend","roomCode","12345678","description","请核对第 3 局积分明细是否准确","requestId",reqKey));
        long playerCaseId = ((Number)t1.get("id")).longValue();
        check(playerCaseId == ((Number)t2.get("id")).longValue(),"重复 requestId 提交工单必须幂等");
        OperationsCheck.call(support,BASE+"/"+playerCaseId+"/notes",Map.of("text","内部风控备注不可对玩家展示"),200);
        OperationsCheck.call(support,BASE+"/"+playerCaseId+"/reply",Map.of("text","已核对牌谱，确认结算无误，详情如下"),200);
        var summary3 = playerJson(player,"GET","/support/summary",null);
        check(((Number)summary3.get("ticketUnread")).intValue()>=1,"客服公开回复工单后玩家端应有未读提示");
        var detail = playerJson(player,"GET","/support/tickets/"+playerCaseId,null);
        String eventsText = detail.get("events").toString();
        check(eventsText.contains("已核对牌谱") && !eventsText.contains("内部风控备注"),"内部跟进不得泄露给玩家，公开回复必须展示");
        playerJson(player,"POST","/support/tickets/"+playerCaseId+"/reply",Map.of("content","明白了，谢谢核查"));
        OperationsCheck.call(support,"ops/cases/"+playerCaseId+"/resolve",Map.of("resolution","已与玩家核对完毕"),200);
        var myTickets = playerJson(player,"GET","/support/tickets?state=all",null);
        check(myTickets.toString().contains(String.valueOf(playerCaseId)) && myTickets.toString().contains(String.valueOf(chatCaseId)),
                "玩家工单列表应同时展示自助提交工单与客服转单工单");
    }

    public static void main(String[] args)throws Exception {
        var support=OperationsCheck.login("support");
        var admin=OperationsCheck.login("admin");
        var finance=OperationsCheck.login("finance");
        try(var db=VariantsWireCheck.db()) {
            queue(db,support,admin,finance);
            staffChanges(db,admin);
            rooms(db,support,finance);
            customerService(db,support,admin,finance);
        }
        System.out.println("已验证工单跨 100 条翻页、并发转单、负责人冲突、处理历史、在线客服实时对话与玩家自助工单全链路。");
    }
}
