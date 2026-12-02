import com.fasterxml.jackson.databind.*;
import com.j.joker.JokerApiApplication;
import com.j.joker.operations.IdentityProvider;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import javax.sql.DataSource;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;

/** 在一次性业务库启动第二个本地 API。仅替换需要外部账号的短信发送和微信换码。 */
public class ChannelFlowsCheck {
    public static class TestProvider extends IdentityProvider {
        final String openId="fixture_"+UUID.randomUUID().toString();
        final String relaySub="relaysub_"+UUID.randomUUID().toString().replace("-","");
        volatile String delivered;
        volatile int sent;
        private final Set<String> used=ConcurrentHashMap.newKeySet();
        private final Map<String,String> relayVerifiers=new ConcurrentHashMap<>();
        TestProvider(ObjectMapper json){super(json);}
        @Override public void sendSms(String phone,String template,String key,String code){delivered=code;sent++;}
        @Override public String openId(String app,String secret,String code){
            return code.startsWith("valid-") && used.add(code) ? openId : null;
        }
        @Override public RelayStart relayStart(String apiBase,String clientId,String clientSecret,String state,String scope){
            String verifier="ver_"+state;
            relayVerifiers.put(state,verifier);
            return new RelayStart(apiBase+"/api/login.php?t="+state,verifier,600);
        }
        @Override public RelayUser relayExchange(String apiBase,String clientId,String clientSecret,String ticket,String verifier){
            if (!ticket.startsWith("ticket_") || !relayVerifiers.containsValue(verifier)) {
                throw new RelayException("invalid_grant","invalid test grant");
            }
            String sub=ticket.contains("bind") ? "bindsub_"+UUID.randomUUID().toString().replace("-","") : relaySub;
            return new RelayUser(sub,"微信测试号","https://thirdwx.qlogo.cn/test.png","profile");
        }
    }
    @Configuration(proxyBeanMethods=false)
    public static class LocalChannels {
        @Bean @Primary TestProvider testProvider(ObjectMapper json){return new TestProvider(json);}
    }

    final ObjectMapper json=new ObjectMapper();
    final HttpClient http=HttpClient.newBuilder().cookieHandler(new CookieManager(null,CookiePolicy.ACCEPT_ALL)).build();
    final String base;
    final JdbcTemplate db;
    final TestProvider provider;
    ChannelFlowsCheck(ServletWebServerApplicationContext ctx){
        base="http://127.0.0.1:"+ctx.getWebServer().getPort()+"/hbiInterface/";
        db=new JdbcTemplate(ctx.getBean("flexDataSource",DataSource.class));
        provider=ctx.getBean(TestProvider.class);
    }
    static void check(boolean value,String context){if(!value)throw new AssertionError(context);}
    static String encode(String text){return URLEncoder.encode(text,StandardCharsets.UTF_8);}
    String form(Map<String,?> fields){return fields.entrySet().stream().map(e->encode(e.getKey())+"="+encode(e.getValue().toString())).collect(java.util.stream.Collectors.joining("&"));}
    HttpResponse<String> call(String path,Map<String,?> fields,boolean asJson)throws Exception{
        var r=HttpRequest.newBuilder(URI.create(base+path)).timeout(java.time.Duration.ofSeconds(20));
        if(fields!=null){
            r.header("Content-Type",asJson?"application/json":"application/x-www-form-urlencoded").header("X-Joker-Ops","1")
                .POST(HttpRequest.BodyPublishers.ofString(asJson?json.writeValueAsString(fields):form(fields)));
        }
        return http.send(r.build(),HttpResponse.BodyHandlers.ofString());
    }
    JsonNode player(String path,Map<String,?> fields,boolean asJson,boolean expected)throws Exception{
        var r=call(path,fields,asJson);
        check(r.statusCode()==200,path+" HTTP "+r.statusCode());
        var result=json.readTree(r.body());
        check(expected=="0".equals(result.path("returnCode").asText()),path+" "+result.path("error").asText());
        return result.path("data");
    }
    void toggle(String name,boolean on)throws Exception{
        check(call("ops/channels/"+name,Map.of("enabled",on),true).statusCode()==200,"channel update");
    }
    void completeRelayCallback(String flowId, String purpose) throws Exception {
        String state = db.queryForObject("SELECT state FROM joker_wechat_relay_flow WHERE flow_id=?", String.class, flowId);
        String ticket = "ticket_" + purpose + "_" + UUID.randomUUID();
        var callback = call("playerUser/wechat/relay/callback?state=" + encode(state) + "&ticket=" + encode(ticket), null, false);
        check(callback.statusCode() == 200, "微信回调 HTTP " + callback.statusCode());
        // 微信回调的成功页和失败页都返回 200，轮询前先确认本次授权已入库。
        var flow = db.queryForMap("SELECT status,error_message FROM joker_wechat_relay_flow WHERE flow_id=?", flowId);
        check("authorized".equals(flow.get("status")), "微信回调 " + purpose + "：" + flow);
    }
    void identities()throws Exception{
        String phone="139"+String.format(Locale.ROOT,"%08d",new java.security.SecureRandom().nextInt(100000000));
        String initial="test-pass-0",updated="test-pass-1",reset="test-pass-2";
        player("playerUser/quickRegisterByPhone",Map.of("phone",phone,"nickname","测试","passWord",initial),false,true);
        var login=player("userLogin",Map.of("phone",phone,"password",initial,"device",1),false,true);
        long uid=login.path("userId").asLong();check(uid>0 && !login.path("token").asText().isBlank(),"phone session");
        player("playerUser/phone/changePassword",Map.of("phone",phone,"oldPassword",initial,"newPassword",updated),true,true);
        player("playerUser/getUserInfo4GameServer",Map.of("XYUid",uid,"XYToken",login.path("token").asText()),false,false);
        player("userLogin",Map.of("phone",phone,"password",initial,"device",1),false,false);
        player("userLogin",Map.of("phone",phone,"password",updated,"device",1),false,true);
        Map<String,String> address=Map.of("phone",phone);
        String send="playerUser/phone/requestCode", recover="playerUser/phone/resetPassword";
        player(send,address,true,true);player(send,address,true,true);
        check(provider.sent==1 && provider.delivered.matches("[0-9]{6}"),"SMS cooldown");
        String wrong=provider.delivered.equals("000000")?"000001":"000000";
        for(int i=0;i<5;i++)player(recover,Map.of("phone",phone,"code",wrong,"newPassword",reset),true,false);
        player(recover,Map.of("phone",phone,"code",provider.delivered,"newPassword",reset),true,false);
        db.update("UPDATE joker_phone_challenge SET issued_at=NOW()-INTERVAL 10 MINUTE WHERE uid=?",uid);
        player(send,address,true,true);
        db.update("UPDATE joker_phone_challenge SET issued_at=NOW()-INTERVAL 10 MINUTE WHERE uid=?",uid);
        player(recover,Map.of("phone",phone,"code",provider.delivered,"newPassword",reset),true,false);
        player(send,address,true,true);
        var credentials=Map.of("phone",phone,"code",provider.delivered,"newPassword",reset);
        player(recover,credentials,true,true);player(recover,credentials,true,false);
        player("userLogin",Map.of("phone",phone,"password",reset,"device",1),false,true);
        toggle("wechatLogin",true);
        String wx="playerUser/wechat/login";
        player(wx,Map.of("code","invalid"),true,false);
        var account=player(wx,Map.of("code","valid-first"),true,true);
        check(account.path("userId").asLong()>0 && !account.path("token").asText().isBlank(),"WeChat session");
        player("playerUser/getUserInfo4GameServer",Map.of("XYUid",account.path("userId").asLong(),"XYToken",account.path("token").asText()),false,true);
        player(wx,Map.of("code","valid-first"),true,false);
        var nextLogin=player(wx,Map.of("code","valid-second"),true,true);
        check(account.path("userId").equals(nextLogin.path("userId")),"stable WeChat binding");
        check(!account.path("hasUsername").asBoolean() && account.path("wechatBound").asBoolean(),"WeChat user lacks username");
        // 微信用户自行配置/一键初始化用户名后可用用户名登录同一 UID。
        var wxSetup=player("playerUser/account/setupUsername?XYUid="+account.path("userId").asLong()+"&XYToken="+encode(nextLogin.path("token").asText()),
                Map.of("autoGenerate",true),true,true);
        check(!wxSetup.path("username").asText().isBlank() && !wxSetup.path("initialPassword").asText().isBlank()
                && !wxSetup.path("recoveryCode").asText().isBlank(),"auto username setup");
        var wxByUser=player("playerUser/username/login",Map.of("username",wxSetup.path("username").asText(),
                "password",wxSetup.path("initialPassword").asText(),"device",1),true,true);
        check(wxByUser.path("userId").equals(account.path("userId")) && wxByUser.path("wechatBound").asBoolean(),"username login enters same WeChat UID");
        // 后台切换为双模式并配置第三方无限回调 API，验证第三方微信登录和用户名绑定微信。
        check(call("ops/wechat-config",Map.of("mode","both","relayApiBase","https://callback.example.test",
                "relayClientId","0123456789abcdef0123456789abcdef","relayClientSecret","secret0123456789abcdef0123456789",
                "relayScope","profile"),true).statusCode()==200,"wechat relay config");
        var relayStart=player("playerUser/wechat/relay/start",Map.of("device",1),true,true);
        String flowId=relayStart.path("flowId").asText(), pollToken=relayStart.path("pollToken").asText();
        completeRelayCallback(flowId, "login");
        var relayLogin=player("playerUser/wechat/relay/poll",Map.of("flowId",flowId,"pollToken",pollToken),true,true);
        check("completed".equals(relayLogin.path("status").asText()) && relayLogin.path("userId").asLong()>0
                && !relayLogin.path("hasUsername").asBoolean(),"relay login completed");
        // 直接用户名注册的账号未绑定微信，可通过第三方无限回调绑定微信。
        var directUser=shopper();
        var acctStatus=player("playerUser/account/status?XYUid="+directUser.uid()+"&XYToken="+encode(directUser.token()),null,false,true);
        check(acctStatus.path("hasUsername").asBoolean() && !acctStatus.path("wechatBound").asBoolean(),"direct user unbound");
        var bindStart=player("playerUser/account/wechat/relay/start?XYUid="+directUser.uid()+"&XYToken="+encode(directUser.token()),Map.of(),true,true);
        String bindFlow=bindStart.path("flowId").asText(), bindPoll=bindStart.path("pollToken").asText();
        completeRelayCallback(bindFlow, "bind");
        var bindDone=player("playerUser/account/wechat/relay/poll?XYUid="+directUser.uid()+"&XYToken="+encode(directUser.token()),
                Map.of("flowId",bindFlow,"pollToken",bindPoll),true,true);
        check("completed".equals(bindDone.path("status").asText()) && bindDone.path("wechatBound").asBoolean(),"relay bind completed");
        check(call("ops/wechat-config",Map.of("mode","official"),true).statusCode()==200,"restore official mode");
        db.update("UPDATE t_user SET state='0' WHERE userid=?",account.path("userId").asLong());
        player(wx,Map.of("code","valid-third"),true,false);toggle("wechatLogin",false);
    }
    String callback(String order,String uid,String amount,boolean authentic)throws Exception{
        String text="orderid="+order+"&orderuid="+uid+"&paysapi_id=local-pay&price="+amount+"&realprice="+amount+"&token="+com.j.joker.core.util.ConfigUtil.get("qilin.Token");
        String key=HexFormat.of().formatHex(MessageDigest.getInstance("MD5").digest(text.getBytes(StandardCharsets.UTF_8)));
        return call("sfPay/payOrderCallbackQilin?"+form(Map.of("orderid",order,"orderuid",uid,"paysapi_id","local-pay","price",amount,"realprice",amount,"key",authentic?key:"invalid")),null,false).body().trim();
    }
    void payments()throws Exception{
        String name="Pay"+UUID.randomUUID().toString().substring(0,8);
        var credentials=Map.of("username",name,"password",UUID.randomUUID().toString(),"device",1);
        player("playerUser/username/register",credentials,true,true);
        int uid=player("playerUser/username/login",credentials,true,true).path("userId").asInt();
        for(int category:List.of(0,1)){
            String product="local-"+UUID.randomUUID();
            db.update("INSERT INTO ims_tpgoods(goodsname,goodsprice,cardnum,goodsstatus,category_type) VALUES(?,1.25,7,1,?)",product,category);
            int goods=db.queryForObject("SELECT goodsid FROM ims_tpgoods WHERE goodsname=?",Integer.class,product);
            toggle("recharge",true);
            var page=call("sfPay/rongZhouPayOrder?"+form(Map.of("amount",2,"goodsId",goods,"userId",uid,"payType","Z")),null,false);
            check(page.statusCode()==200 && page.body().contains("2.50") && page.body().contains("http://127.0.0.1/local-checkout"),"local checkout "+page.statusCode());
            String order=db.queryForObject("SELECT order_no FROM ims_tporders WHERE goodsid=?",String.class,goods);
            db.update("UPDATE ims_tpgoods SET cardnum=99 WHERE goodsid=?",goods);
            String balance=category==0?"SELECT card_count FROM t_user WHERE userid=?":"SELECT money FROM bullfight_gameinfo"+uid%10+" WHERE mid=?";
            int before=db.queryForObject(balance,Integer.class,uid);
            toggle("recharge",false);
            // 历史待付订单缺少渠道时，付款通知须通过签名、金额和状态校验才可归属。
            if (category==0) db.update("UPDATE ims_tporders SET joker_channel=NULL WHERE order_no=?",order);
            check(!callback(order,""+uid,"2.50",false).equals("success"),"invalid signature");
            check(!callback(order,""+uid,"1.00",true).equals("success"),"wrong amount");
            check(db.queryForObject(balance,Integer.class,uid)==before,"invalid callback changed wallet");
            if(category==0) check(db.queryForObject("SELECT COUNT(*) FROM ims_tporders WHERE order_no=? AND joker_channel IS NULL",Integer.class,order)==1,"失败回调不应补记渠道");
            try(var threads=Executors.newFixedThreadPool(2)){
                var calls=threads.invokeAll(Collections.nCopies(2,(Callable<String>)()->callback(order,""+uid,"2.50",true)));
                for(var result:calls)check(result.get().equals("success"),"signed callback");
            }
            check(db.queryForObject(balance,Integer.class,uid)==before+14,"single credit of purchased quantity");
            if(category==0) {
                String lookup="SELECT joker_channel FROM ims_tporders WHERE order_no=?";
                check("qilin".equals(db.queryForObject(lookup,String.class,order)), "首次入账未补记真实渠道");
                db.update("UPDATE ims_tporders SET joker_channel=NULL WHERE order_no=?",order);
                check(callback(order,""+uid,"2.50",true).equals("success") && "qilin".equals(db.queryForObject(lookup,String.class,order)), "已付款历史单未在可信回调补记渠道");
                check(db.queryForObject(balance,Integer.class,uid)==before+14,"重复回调归属改动钱包");
                db.update("UPDATE ims_tporders SET joker_channel='biqi' WHERE order_no=?",order);
                check(!callback(order,""+uid,"2.50",true).equals("success") && "biqi".equals(db.queryForObject(lookup,String.class,order)), "其他渠道的已付单被覆盖");
                db.update("UPDATE ims_tporders SET joker_channel='qilin' WHERE order_no=?",order);
            }
            var cardLedger=db.queryForList("SELECT c.* FROM ims_tpcard c JOIN ims_tporders o ON o.orderid=c.joker_order_id WHERE o.order_no=?",order);
            if(category==0) {
                check(cardLedger.size()==1 && ((Number)cardLedger.getFirst().get("money")).intValue()==250
                        && ((Number)cardLedger.getFirst().get("surplus")).intValue()==250,"ordinary cards retained by platform");
            } else check(cardLedger.isEmpty(),"gold credited to room card ledger");
            check(call("ops/ledger?kind=payments&key="+uid,null,false).body().contains(order),"finance player lookup");
        }
    }
    record Shopper(int uid, String token) {
        Map<String,Object> form(String name) {
            return Map.of("XYUid",uid,"XYToken",token,"loginName",name,"passWord","fixture-for-agent","phone","13900000000");
        }
    }

    Shopper shopper() throws Exception {
        var credentials=Map.of("username","Pay"+UUID.randomUUID().toString().substring(0,8),
                "password",UUID.randomUUID().toString(),"device",1);
        player("playerUser/username/register",credentials,true,true);
        var login=player("playerUser/username/login",credentials,true,true);
        return new Shopper(login.path("userId").asInt(),login.path("token").asText());
    }

    void agentStatus(Shopper who, boolean registered, boolean eligible) throws Exception {
        var status=player("playerAgentStatus",Map.of("XYUid",who.uid(),"XYToken",who.token()),false,true);
        check(status.path("registered").isBoolean() && status.path("registered").asBoolean()==registered
                && status.path("eligible").isBoolean() && status.path("eligible").asBoolean()==eligible,"agent status "+status);
    }

    HttpResponse<String> order(Shopper buyer,int goods,int count) throws Exception {
        return call("sfPay/rongZhouPayOrder?"+form(Map.of("amount",count,"goodsId",goods,"userId",buyer.uid(),"payType","Z")),null,false);
    }

    void agentPackages() throws Exception {
        var buyer=shopper();
        var guest=shopper();
        var direct=shopper();
        var parent=shopper();
        var grand=shopper();
        db.update("INSERT INTO ims_tpuser(id,userid,parentid) VALUES(?,?,?),(?,?,?),(?,?,1)",
                direct.uid(),direct.uid(),parent.uid(),parent.uid(),parent.uid(),grand.uid(),grand.uid(),grand.uid());
        db.update("UPDATE t_user SET agent_id=? WHERE userid=?",direct.uid(),buyer.uid());
        db.update("INSERT INTO ims_tpcommissions(id,commissions1,commissions2,commissions3) VALUES(0,11,7,3) ON DUPLICATE KEY UPDATE commissions1=11,commissions2=7,commissions3=3");
        String register="playerRegister2Agent", name="agent"+buyer.uid();
        String product="agent-"+UUID.randomUUID();
        db.update("INSERT INTO ims_tpgoods(goodsname,goodsprice,cardnum,goodsstatus,category_type) VALUES(?,3.50,11,1,3)",product);
        int goods=db.queryForObject("SELECT goodsid FROM ims_tpgoods WHERE goodsname=?",Integer.class,product);
        String cards="SELECT card_count FROM t_user WHERE userid=?";
        int before=db.queryForObject(cards,Integer.class,buyer.uid());
        agentStatus(buyer,false,false);
        player(register,buyer.form(name),false,false);
        check(order(buyer,goods,1).statusCode()==403,"closed checkout");
        toggle("recharge",true);
        check(order(buyer,goods,2).statusCode()==400,"multiple qualifications in one order");
        var page=order(buyer,goods,1);
        check(page.statusCode()==200 && page.body().contains("3.50"),"agent checkout");
        String order=db.queryForObject("SELECT order_no FROM ims_tporders WHERE goodsid=?",String.class,goods);
        check(order(buyer,goods,1).statusCode()==200,"second checkout while payment is pending");
        String late=db.queryForObject("SELECT order_no FROM ims_tporders WHERE goodsid=? AND order_no<>?",String.class,goods,order);
        agentStatus(buyer,false,false);
        db.update("UPDATE t_user SET agent_id=1 WHERE userid=?",buyer.uid());
        // 修改商品后，旧单仍按购买时的类别、数量结算。关闭充值后仍接收此前真实付款。
        db.update("UPDATE ims_tpgoods SET category_type='0',cardnum=99 WHERE goodsid=?",goods);
        toggle("recharge",false);
        check(!callback(order,""+buyer.uid(),"3.50",false).equals("success"),"agent signature");
        check(!callback(order,""+buyer.uid(),"3.00",true).equals("success"),"agent amount");
        // 在最后一级累加时制造溢出，前两级分成、房卡及订单付款状态必须共同回滚。
        db.update("UPDATE ims_tpuser SET commission_cardC=? WHERE id=?",Integer.MAX_VALUE,grand.uid());
        check(!callback(order,""+buyer.uid(),"3.50",true).equals("success"),"overflowing agent balance accepted");
        check(db.queryForObject(cards,Integer.class,buyer.uid())==before
                && db.queryForObject("SELECT ordersstatus FROM ims_tporders WHERE order_no=?",Integer.class,order)==0
                && db.queryForObject("SELECT COALESCE(commission_cardA,0) FROM ims_tpuser WHERE id=?",Integer.class,direct.uid())==0
                && db.queryForObject("SELECT COALESCE(commission_cardB,0) FROM ims_tpuser WHERE id=?",Integer.class,parent.uid())==0
                && db.queryForObject("SELECT COUNT(*) FROM ims_tpcard WHERE userid=?",Integer.class,buyer.uid())==0,
                "partial commission settlement escaped rollback");
        db.update("UPDATE ims_tpuser SET commission_cardC=0 WHERE id=?",grand.uid());
        agentStatus(buyer,false,false);
        try(var pool=Executors.newFixedThreadPool(2)){
            var replies=pool.invokeAll(Collections.nCopies(2,(Callable<String>)()->callback(order,""+buyer.uid(),"3.50",true)));
            for(var reply:replies)check(reply.get().equals("success"),"agent callback");
        }
        check(db.queryForObject(cards,Integer.class,buyer.uid())==before+11,"agent package room cards");
        agentStatus(buyer,false,true);
        agentStatus(guest,false,false);
        var unrelated=new HashMap<>(guest.form(name));
        unrelated.put("userId",buyer.uid());
        player(register,unrelated,false,false);
        player(register,guest.form(name),false,false);
        db.update("UPDATE ims_tpgoods SET category_type='3' WHERE goodsid=?",goods);
        toggle("recharge",true);
        check(order(buyer,goods,1).statusCode()==409,"purchased agent checkout");
        toggle("recharge",false);
        try(var pool=Executors.newFixedThreadPool(2)){
            var calls=pool.invokeAll(Collections.nCopies(2,(Callable<JsonNode>)()->player(register,buyer.form(name),false,true)));
            for(var result:calls)result.get();
        }
        agentStatus(buyer,true,false);
        player(register,buyer.form(name+"x"),false,false);
        check(db.queryForObject("SELECT COUNT(*) FROM joker_agent_registration r JOIN ims_tporders o ON o.orderid=r.order_id WHERE r.uid=? AND r.uid=o.player_id AND o.order_no=?",Integer.class,buyer.uid(),order)==1,"agent receipt");
        check(callback(order,""+buyer.uid(),"3.50",true).equals("success")
                && db.queryForObject(cards,Integer.class,buyer.uid())==before+11,"agent replay after enrollment");
        // 第二笔订单早于代理登记创建，付款晚到仍按单发卡；重复通知保持同一笔到账。
        check(callback(late,""+buyer.uid(),"3.50",true).equals("success")
                && callback(late,""+buyer.uid(),"3.50",true).equals("success")
                && db.queryForObject(cards,Integer.class,buyer.uid())==before+22,"late paid second package");
        agentStatus(buyer,true,false);
        check(db.queryForObject("""
                SELECT COUNT(*) FROM ims_tpcard c JOIN ims_tporders o ON o.orderid=c.joker_order_id
                WHERE o.order_no IN (?,?) AND c.userid=? AND c.money=350 AND c.agentid=? AND c.agentincome=38
                  AND c.parentid=? AND c.parentincome=24 AND c.grandparentid=? AND c.grandparentincome=10 AND c.surplus=278
                """, Integer.class,order,late,buyer.uid(),direct.uid(),parent.uid(),grand.uid())==2,"paid agent order commissions");
        check(db.queryForObject("SELECT commission_cardA FROM ims_tpuser WHERE id=?",Integer.class,direct.uid())==76
                && db.queryForObject("SELECT commission_cardB FROM ims_tpuser WHERE id=?",Integer.class,parent.uid())==48
                && db.queryForObject("SELECT commission_cardC FROM ims_tpuser WHERE id=?",Integer.class,grand.uid())==20,"duplicate or missing commission");
        check(db.queryForObject("SELECT COUNT(*) FROM ims_tporders WHERE player_id=? AND good_type=3 AND ordersstatus=1",Integer.class,buyer.uid())==2
                && db.queryForObject("SELECT COUNT(*) FROM joker_agent_registration WHERE uid=?",Integer.class,buyer.uid())==1,"two paid orders, one enrollment");
        toggle("recharge",true);
        check(order(buyer,goods,1).statusCode()==409,"registered agent checkout");
        toggle("recharge",false);

        // 已付旧单没有本次新增的回执，也没有渠道快照；升级后保留资格且不会再次发卡。
        int previous=db.queryForObject(cards,Integer.class,guest.uid());
        db.update("INSERT INTO ims_tporders(player_id,good_type,ordersstatus) VALUES(?,3,1)",guest.uid());
        agentStatus(guest,false,true);
        player(register,guest.form(name),false,false);
        agentStatus(guest,false,true);
        player(register,guest.form("agent"+guest.uid()),false,true);
        check(db.queryForObject(cards,Integer.class,guest.uid())==previous,"historical order re-credited");
        var old=shopper();
        var collision=shopper();
        db.update("INSERT INTO ims_tpuser(id,userid,username,status) VALUES(?,?,?,1)",collision.uid(),old.uid(),"old"+old.uid());
        agentStatus(collision,false,false);
        db.update("INSERT INTO ims_tporders(player_id,good_type,ordersstatus) VALUES(?,3,1)",collision.uid());
        player(register,collision.form("agent"+collision.uid()),false,true);
        agentStatus(collision,true,false);
        check(db.queryForObject("SELECT COUNT(*) FROM ims_tpuser WHERE (id=? AND userid=? AND username=?) OR (id<>? AND userid=? AND username=?)",
                Integer.class,collision.uid(),old.uid(),"old"+old.uid(),collision.uid(),collision.uid(),"agent"+collision.uid())==2,"agent ID collision");
        agentStatus(old,true,false);
        player(register,old.form("old"+old.uid()),false,true);
        check(db.queryForObject("SELECT COUNT(*) FROM joker_agent_registration WHERE uid=?",Integer.class,old.uid())==0,"historic agent overwritten");

        var left=shopper();
        var right=shopper();
        String shared="same"+left.uid();
        db.update("INSERT INTO ims_tporders(player_id,good_type,ordersstatus) VALUES(?,3,1),(?,3,1)",left.uid(),right.uid());
        try(var pool=Executors.newFixedThreadPool(2)){
            var requests=List.<Callable<Boolean>>of(
                    () -> json.readTree(call(register,left.form(shared),false).body()).path("returnCode").asText().equals("0"),
                    () -> json.readTree(call(register,right.form(shared),false).body()).path("returnCode").asText().equals("0"));
            var replies=pool.invokeAll(requests);
            boolean leftSucceeded=replies.getFirst().get();
            check(leftSucceeded!=replies.getLast().get(),"concurrent duplicate agent name");
            agentStatus(leftSucceeded?right:left,false,true);
        }
    }

    public static void main(String[] args)throws Exception{
        try(var ctx=(ServletWebServerApplicationContext)new SpringApplicationBuilder(JokerApiApplication.class,LocalChannels.class)
                .run("--server.port=0","--server.address=127.0.0.1","--weixin.AppId=local-app","--weixin.appsecret="+UUID.randomUUID(),"--sms.APPKEY="+UUID.randomUUID(),"--sms.tpl_id=local-template")){
            var check=new ChannelFlowsCheck(ctx);
            check(check.call("ops/login",Map.of("username","admin","password",System.getenv("JOKER_OPS_ADMIN_PASSWORD")),true).statusCode()==200,"ops login");
            try {check.identities();check.payments();check.agentPackages();}
            finally {check.toggle("wechatLogin",false);check.toggle("recharge",false);}
        }
        System.out.println("Verified phone recovery, WeChat identity, closed-channel settlement and duplicate signed callbacks, room card commission ledger rollback, agent ID collisions and paid registration with local providers.");
    }
}
