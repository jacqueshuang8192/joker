import com.j.joker.game.niuniu.util.Json;
import java.net.*;
import java.net.http.*;
import java.util.*;

public class OperationsCheck {
    private static HttpClient client() {
        return HttpClient.newBuilder().cookieHandler(new CookieManager(null,CookiePolicy.ACCEPT_ALL)).build();
    }
    private static String call(HttpClient client, String path, Object body, int status) throws Exception {
        var req=HttpRequest.newBuilder(URI.create("http://127.0.0.1:8080/hbiInterface/"+path));
        if(body!=null)req.header("X-Joker-Ops","1").header("Content-Type","application/json")
                .POST(HttpRequest.BodyPublishers.ofString(Json.write(body)));
        var result=client.send(req.build(),HttpResponse.BodyHandlers.ofString());
        if(result.statusCode()!=status)throw new AssertionError(path+" HTTP "+result.statusCode()+" expected "+status);
        return result.body();
    }
    private static HttpClient login(String role) throws Exception {
        var c=client();
        String result=call(c,"ops/login",Map.of("username",role,"password",System.getenv("JOKER_OPS_"+role.toUpperCase(Locale.ROOT)+"_PASSWORD")),200);
        if(!role.equals(Json.parseObject(result).get("role")))throw new AssertionError("role");
        return c;
    }
    private static void flags(HttpClient c,boolean wx,boolean recharge)throws Exception{
        if(!Json.parseObject(call(c,"public/channels",null,200)).equals(Map.of("wechatLogin",wx,"recharge",recharge)))throw new AssertionError("channel independence");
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
