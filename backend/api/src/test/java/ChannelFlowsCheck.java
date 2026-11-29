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
        volatile String delivered;
        volatile int sent;
        private final Set<String> used=ConcurrentHashMap.newKeySet();
        TestProvider(ObjectMapper json){super(json);}
        @Override public void sendSms(String phone,String template,String key,String code){delivered=code;sent++;}
        @Override public String openId(String app,String secret,String code){
            return code.startsWith("valid-") && used.add(code) ? openId : null;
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
        check(account.path("userId").equals(player(wx,Map.of("code","valid-second"),true,true).path("userId")),"stable WeChat binding");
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
            check(!callback(order,""+uid,"2.50",false).equals("success"),"invalid signature");
            check(!callback(order,""+uid,"1.00",true).equals("success"),"wrong amount");
            check(db.queryForObject(balance,Integer.class,uid)==before,"invalid callback changed wallet");
            try(var threads=Executors.newFixedThreadPool(2)){
                var calls=threads.invokeAll(Collections.nCopies(2,(Callable<String>)()->callback(order,""+uid,"2.50",true)));
                for(var result:calls)check(result.get().equals("success"),"signed callback");
            }
            check(db.queryForObject(balance,Integer.class,uid)==before+14,"single credit of purchased quantity");
            check(call("ops/ledger?kind=payments&key="+uid,null,false).body().contains(order),"finance player lookup");
        }
    }
    public static void main(String[] args)throws Exception{
        try(var ctx=(ServletWebServerApplicationContext)new SpringApplicationBuilder(JokerApiApplication.class,LocalChannels.class)
                .run("--server.port=0","--server.address=127.0.0.1","--weixin.AppId=local-app","--weixin.appsecret="+UUID.randomUUID(),"--sms.APPKEY="+UUID.randomUUID(),"--sms.tpl_id=local-template")){
            var check=new ChannelFlowsCheck(ctx);
            check(check.call("ops/login",Map.of("username","admin","password",System.getenv("JOKER_OPS_ADMIN_PASSWORD")),true).statusCode()==200,"ops login");
            try {check.identities();check.payments();}
            finally {check.toggle("wechatLogin",false);check.toggle("recharge",false);}
        }
        System.out.println("Verified phone recovery, WeChat identity, closed-channel settlement and duplicate signed callbacks with local providers.");
    }
}
