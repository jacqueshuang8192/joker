import com.j.joker.game.niuniu.util.Json;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 用超过旧页面上限的记录验证营业日边界、精确经办人、分页游标及派发原单权限。 */
public class AuditHistoryCheck {
    static Map<String,Object> history(HttpClient who, String filters) throws Exception {
        return Json.parseObject(OperationsCheck.call(who, "ops/audit/search?" + filters, null, 200));
    }
    static List<?> rows(Map<String,Object> page) { return (List<?>)page.get("rows"); }
    public static void main(String[] args) throws Exception {
        var entry = OperationsCheck.client().send(java.net.http.HttpRequest.newBuilder(
                java.net.URI.create("http://127.0.0.1:8080/hbiInterface/ops/index.html"))
                .header("If-Modified-Since","Fri, 01 Feb 1980 00:00:00 GMT").build(),
                java.net.http.HttpResponse.BodyHandlers.ofString());
        if (entry.statusCode()!=200 || !entry.headers().firstValue("Cache-Control").orElse("").contains("no-store")
                || !entry.body().contains("./main-")) throw new AssertionError("后台入口未刷新至当前构建");
        var admin = OperationsCheck.login("admin");
        var support = OperationsCheck.login("support");
        var guest = OperationsCheck.client();
        OperationsCheck.call(guest, "ops/audit/search", null, 401);
        OperationsCheck.call(support, "ops/audit/search", null, 403);
        OperationsCheck.call(admin, "ops/audit/search?start=2002-01-15&end=2002-01-14", null, 400);
        OperationsCheck.call(admin, "ops/audit/search?before=-1", null, 400);
        String actor = "audit_"+UUID.randomUUID().toString().substring(0,8);
        String request = UUID.randomUUID().toString();
        String day = "2002-01-14";
        long midnight = LocalDate.parse(day).atStartOfDay(ZoneId.of("Asia/Shanghai")).toEpochSecond();
        try (var db=VariantsWireCheck.db()) {
            try (var insert = db.prepareStatement("INSERT INTO joker_ops_audit(operator_name,action,subject,detail,created_at) VALUES(?,?,?,?,FROM_UNIXTIME(?))")) {
                for (int i=-1;i<=105;i++) {
                    insert.setString(1,actor);
                    insert.setString(2, i==0 ? "房卡direct" : "编辑记录");
                    insert.setString(3,String.valueOf(70000+i));
                    insert.setString(4,i==0 ? "5 张 · 回访_% · "+request : "例行核对");
                    insert.setLong(5,i==105 ? midnight+86400 : midnight+i);
                    insert.addBatch();
                }
                insert.executeBatch();
            }
            HallOperationsCheck.sql(db, "INSERT INTO joker_ops_card_issue(request_id,operator_name,kind,uid,agent_id,cards,reason,balance_after) VALUES(?,?,'direct',70000,0,5,'回访',11)", request,actor);
        }
        String filters = "operator="+actor+"&start="+day+"&end="+day;
        if (rows(history(admin, "operator="+actor+"&start=1960-01-01&end=2100-01-01")).size()!=50)
            throw new AssertionError("审计时间范围跨越数据库时间戳边界");
        var first=history(admin,filters);
        var second=history(admin,filters+"&before="+first.get("nextBefore"));
        var third=history(admin,filters+"&before="+second.get("nextBefore"));
        if (rows(first).size()!=50 || rows(second).size()!=50 || rows(third).size()!=5 || third.get("nextBefore")!=null)
            throw new AssertionError("营业日或分页数量不符");
        var seen=new java.util.HashSet<>();
        for(var page:List.of(first,second,third)) for(Object row:rows(page)) if(!seen.add(((Map<?,?>)row).get("id"))) throw new AssertionError("审计重复");
        var match=history(admin,filters+"&action="+URLEncoder.encode("派发",StandardCharsets.UTF_8)+"&reference=%5F%25");
        if(rows(match).size()!=1 || !request.equals(((Map<?,?>)rows(match).getFirst()).get("card_request_id")))
            throw new AssertionError("历史派发关联或字面量查询错误");
        var receipt=Json.parseObject(OperationsCheck.call(admin,"ops/audit/card-receipt?requestId="+request,null,200));
        if(!"5".equals(receipt.get("cards").toString()) || !"回访".equals(receipt.get("reason"))) throw new AssertionError("房卡原单不符");
        OperationsCheck.call(support,"ops/audit/card-receipt?requestId="+request,null,403);
        String login = "reader_" + actor;
        String password = UUID.randomUUID().toString();
        OperationsCheck.call(admin,"ops/access/roles",Map.of("title",login,"permissions",List.of("audit")),200);
        try (var db=VariantsWireCheck.db(); var lookup=db.prepareStatement("SELECT id FROM joker_ops_role WHERE title=?")) {
            lookup.setString(1,login);
            try (var result=lookup.executeQuery()) {
                if (!result.next()) throw new AssertionError("未找到审计岗位");
                OperationsCheck.call(admin,"ops/access/accounts",Map.of("login",login,"roleId",result.getLong(1),"password",password,"enabled",true),200);
            }
        }
        var reader = OperationsCheck.client();
        OperationsCheck.call(reader,"ops/login",Map.of("username",login,"password",password),200);
        if(rows(history(reader,filters)).isEmpty()) throw new AssertionError("审计岗应可查看历史");
        OperationsCheck.call(reader,"ops/audit/card-receipt?requestId="+request,null,403);
        System.out.println("AuditHistoryCheck passed");
    }
}
