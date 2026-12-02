import com.j.joker.game.niuniu.util.Json;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** 在一次性纯 Java 栈用真实会话和数据库验证门槛、双人复核及资金幂等。 */
public class CardReviewCheck {
    static final String POLICY = "workbench/card-policy";
    static final String QUEUE = "workbench/card-reviews";
    static final String CARDS = "workbench/cards";
    static final int PLAYER = 7335081, AGENT = 7335082;

    static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
    static String id() { return UUID.randomUUID().toString(); }
    static Map<String,Object> issue(String kind, int cards) {
        return Map.of("requestId",id(), "kind",kind,"uid",kind.equals("stock") ? AGENT : PLAYER,
                "agentId",kind.equals("agent") ? AGENT : 0, "cards",cards,"reason","复核测试");
    }
    static Map<String,Object> send(HttpClient c, String path, Object body, String state) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:8080/hbiInterface/ops/" + path))
                .header("X-Joker-Ops","1").header("Content-Type","application/json")
                .header("X-Joker-Card-Receipt","review-v1")
                .POST(HttpRequest.BodyPublishers.ofString(Json.write(body))).build();
        var response = c.send(request,HttpResponse.BodyHandlers.ofString());
        check(response.statusCode()==200,path+" HTTP "+response.statusCode());
        var receipt = Json.parseObject(response.body());
        check(state.equals(receipt.get("status")),"回执状态 " + state);
        check((state.equals("pending") || state.equals("rejected")) == (receipt.get("balance") == null),"回执应明确区分是否到账");
        return receipt;
    }
    static int legacyBalance(HttpClient client, String path, Map<?,?> input) throws Exception {
        var response = Json.parseObject(WorkbenchCheck.post(client,path,input,200));
        check(response.get("balance") instanceof Number, "旧页面收到成功时必须有实际余额");
        return ((Number)response.get("balance")).intValue();
    }
    static void rejectLegacy(HttpClient client, String path, Map<?,?> input) throws Exception {
        var error = Json.parseObject(WorkbenchCheck.post(client,path,input,409));
        String detail = (String) error.get("detail");
        check(detail != null && detail.contains("刷新") && detail.contains(input.get("requestId").toString()), "旧页面应提示刷新和原请求号");
    }
    static String decision(Object requestId) { return QUEUE + "/" + requestId + "/decision"; }
    static final Map<String,String> APPROVE = Map.of("decision","approve","reason","核对通过");
    static final Map<String,String> REJECT = Map.of("decision","reject","reason","对象有误");
    static CompletableFuture<Integer> decideAsync(HttpClient c, Object requestId, Map<String,String> choice) {
        var req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:8080/hbiInterface/ops/" + decision(requestId)))
                .header("X-Joker-Ops","1").header("Content-Type","application/json")
                .POST(HttpRequest.BodyPublishers.ofString(Json.write(choice))).build();
        return c.sendAsync(req,HttpResponse.BodyHandlers.discarding()).thenApply(HttpResponse::statusCode);
    }
    static long count(Connection db, String query) throws Exception { return HallOperationsCheck.value(db,query); }
    static int stock(Connection db) throws Exception { return (int)count(db,"SELECT cardcount FROM ims_tpuser WHERE id=" + AGENT); }
    static int balance(Connection db) throws Exception { return (int)count(db,"SELECT card_count FROM t_user WHERE userid=" + PLAYER); }
    static void policy(HttpClient admin, int value) throws Exception { WorkbenchCheck.post(admin,POLICY,Map.of("threshold",value),200); }

    public static void main(String[] args) throws Exception {
        var admin = OperationsCheck.login("admin");
        var finance = OperationsCheck.login("finance");
        var guest = OperationsCheck.client();
        WorkbenchCheck.get(guest,QUEUE,401);
        WorkbenchCheck.get(finance,QUEUE,403);
        WorkbenchCheck.post(finance,POLICY,Map.of("threshold",10),403);
        WorkbenchCheck.post(admin,POLICY,Map.of("threshold",1.2),400);
        WorkbenchCheck.post(admin,POLICY,Map.of("threshold",-1),400);
        var initial = Json.parseObject(WorkbenchCheck.get(admin,POLICY,200));
        check(((Number)initial.get("threshold")).intValue() == 0,"新库默认关闭双人复核");
        String secret = id(), agencySecret = id();
        try (var db = VariantsWireCheck.db()) {
            HallOperationsCheck.sql(db,"INSERT INTO t_user(userid,nick_name,card_count,joker_card_sql,agent_id) VALUES (?,'复核会员',100,1,?),(?,'复核代理',0,1,0)",PLAYER,AGENT,AGENT);
            HallOperationsCheck.sql(db,"INSERT INTO ims_tpuser(id,userid,username,password,status,typeid,cardcount) VALUES (?,?,'review_agency',MD5(?),1,0,40)",AGENT,AGENT,agencySecret);
            WorkbenchCheck.post(admin,"access/roles", Map.of("title","大额复核专岗","permissions",List.of("issueReview")),200);
            long role = count(db,"SELECT id FROM joker_ops_role WHERE title='大额复核专岗'");
            WorkbenchCheck.post(admin,"access/accounts",Map.of("login","card_reviewer","roleId",role,"password",secret,"enabled",true),200);
            long reviewerId = count(db,"SELECT id FROM joker_ops_account WHERE login='card_reviewer'");
            var reviewer = OperationsCheck.client();
            var firstIdentity = Json.parseObject(WorkbenchCheck.post(reviewer,"login",Map.of("username","card_reviewer","password",secret),200));
            String originalKey = (String)firstIdentity.get("operatorKey");
            check(originalKey.matches("ops:[0-9a-f]{32}"), "自建账号具有独立身份键");
            WorkbenchCheck.post(reviewer,CARDS,issue("direct",2),403);
            WorkbenchCheck.get(reviewer,QUEUE+"?mine=true",403);
            WorkbenchCheck.get(reviewer,POLICY,403);
            try {
                check(legacyBalance(admin,CARDS,issue("direct",11))==111,"默认关闭时兼容旧派发");
                policy(admin,10);
                check(legacyBalance(admin,CARDS,issue("direct",10))==121,"等于门槛时兼容旧派发");
                var over = issue("direct",11);
                Object key = over.get("requestId");
                rejectLegacy(admin,CARDS,over);
                check(count(db,"SELECT COUNT(*) FROM joker_ops_card_issue WHERE request_id='"+key+"'")==0 &&
                        count(db,"SELECT COUNT(*) FROM joker_ops_audit WHERE subject='"+key+"'")==0 && balance(db)==121,
                        "旧页面第一次超门槛不应建单、记审计或到账");
                send(admin,CARDS,over,"pending");
                rejectLegacy(admin,CARDS,over);
                check(balance(db)==121,"等于门槛直接到账，待审不改余额");
                check(WorkbenchCheck.get(reviewer,QUEUE+"?key="+key,200).contains(key.toString()),"专岗可查待办");
                check(!WorkbenchCheck.get(admin,"workbench/reports/issued?key="+key,200).contains(key.toString()),"待审不可算作派发记录");
                WorkbenchCheck.post(admin,decision(key),APPROVE,403);
                policy(admin,100);
                send(admin,CARDS,over,"pending");
                policy(admin,0);
                rejectLegacy(admin,CARDS,over);
                send(admin,CARDS,over,"pending");
                // V26 已到账记录没有申请账号主键，上线后按旧经办人匹配并返回原历史余额。
                var old = issue("direct",7);
                HallOperationsCheck.sql(db,"INSERT INTO joker_ops_card_issue(request_id,operator_name,kind,uid,agent_id,cards,reason,balance_after) VALUES (?,'admin','direct',?,0,7,'复核测试',83)",old.get("requestId"),PLAYER);
                check(legacyBalance(admin,CARDS,old)==83 && balance(db)==121,"旧流水回放不得重新派发");
                var left = decideAsync(reviewer,key,APPROVE);
                var right = decideAsync(reviewer,key,APPROVE);
                check(left.join()==200 && right.join()==200,"重复审批应返回同一回执");
                send(admin,CARDS,over,"approved");
                check(legacyBalance(admin,CARDS,over)==132,"已批准请求须兼容旧回执");
                WorkbenchCheck.post(reviewer,decision(key),REJECT,409);
                check(balance(db)==132,"两次并发批准只到账一次");
                check(count(db,"SELECT COUNT(*) FROM joker_ops_audit WHERE action='房卡direct' AND detail LIKE '% · "+key+"'")==1,"原派卡流水唯一");
                check(count(db,"SELECT COUNT(*) FROM joker_ops_audit WHERE action='批准大额派卡' AND subject='"+key+"'")==1,"复核流水唯一");
                policy(admin,10);
                var rejected = issue("stock",15);
                send(admin,CARDS,rejected,"pending");
                send(reviewer,decision(rejected.get("requestId")),REJECT,"rejected");
                send(admin,CARDS,rejected,"rejected");
                rejectLegacy(admin,CARDS,rejected);
                check(stock(db)==40,"退回不增加库存");
                var debit = issue("agent",45);
                send(admin,CARDS,debit,"pending");
                WorkbenchCheck.post(reviewer,decision(debit.get("requestId")),APPROVE,409);
                send(admin,CARDS,debit,"pending");
                check(balance(db)==132 && stock(db)==40,"库存不足审批失败可重试");
                var topup = issue("stock",15);
                send(admin,CARDS,topup,"pending");
                send(reviewer,decision(topup.get("requestId")),APPROVE,"approved");
                send(reviewer,decision(debit.get("requestId")),APPROVE,"approved");
                check(stock(db)==10 && balance(db)==177,"代理充值和库存派给玩家均实际入账");
                var race = issue("direct",15);
                send(admin,CARDS,race,"pending");
                var yes = decideAsync(reviewer,race.get("requestId"),APPROVE);
                var no = decideAsync(reviewer,race.get("requestId"),REJECT);
                check(List.of(yes.join(),no.join()).stream().sorted().toList().equals(List.of(200,409)),"互斥决定只生效一次");
                check(balance(db)==177 + (yes.join()==200 ? 15 : 0),"并发决定与余额一致");

                var agency = OperationsCheck.client();
                WorkbenchCheck.post(agency,"agency/login",Map.of("username","review_agency","password",agencySecret),200);
                var agencyIssue = Map.of("uid",PLAYER,"cards",11,"requestId",id(),"reason","直属会员补给");
                rejectLegacy(agency,"agency/cards",agencyIssue);
                check(count(db,"SELECT COUNT(*) FROM joker_ops_card_issue WHERE request_id='"+agencyIssue.get("requestId")+"'")==0 &&
                        stock(db)==10,"旧代理页面不建待审单也不扣库存");
                send(agency,"agency/cards",agencyIssue,"pending");
                rejectLegacy(agency,"agency/cards",agencyIssue);
                check(!WorkbenchCheck.get(admin,QUEUE+"?mine=true&state=all&key="+agencyIssue.get("requestId"),200).contains("直属会员补给"),"本人查询不展示其他经办人");
                check(WorkbenchCheck.get(agency,"agency/lists/issued",200).contains(agencyIssue.get("requestId").toString()),"代理可找回待审请求号");
                HallOperationsCheck.sql(db,"UPDATE t_user SET agent_id=0 WHERE userid=?",PLAYER);
                WorkbenchCheck.post(reviewer,decision(agencyIssue.get("requestId")),APPROVE,403);
                send(reviewer,decision(agencyIssue.get("requestId")),REJECT,"rejected");
                rejectLegacy(agency,"agency/cards",agencyIssue);
                check(stock(db)==10,"会员改绑后不可扣减代理库存");

                WorkbenchCheck.post(admin,"access/roles",Map.of("id",role,"title","大额复核专岗","permissions",List.of("issue","issueReview")),200);
                var self = issue("direct",12);
                send(reviewer,CARDS,self,"pending");
                WorkbenchCheck.post(admin,"access/accounts",Map.of("id",reviewerId,"login","renamed_card_reviewer","roleId",role,"enabled",true),200);
                WorkbenchCheck.post(reviewer,"login",Map.of("username","renamed_card_reviewer","password",secret),200);
                var identity = Json.parseObject(WorkbenchCheck.get(reviewer,"session",200));
                check(originalKey.equals(identity.get("operatorKey")),"浏览器使用稳定账号键恢复同一派发请求");
                WorkbenchCheck.post(reviewer,decision(self.get("requestId")),APPROVE,403);
                send(reviewer,CARDS,self,"pending");
                check(WorkbenchCheck.get(reviewer,QUEUE+"?mine=true&key="+self.get("requestId"),200).contains(self.get("requestId").toString()),"改名后仍可查找本人申请");
                WorkbenchCheck.post(admin,"access/roles",Map.of("id",role,"title","大额复核专岗","permissions",List.of("issueReview")),200);
                WorkbenchCheck.post(admin,decision(self.get("requestId")),APPROVE,409);
                send(admin,decision(self.get("requestId")),REJECT,"rejected");

                WorkbenchCheck.post(admin,"access/roles",Map.of("id",role,"title","大额复核专岗","permissions",List.of("issue","issueReview")),200);
                var orphan = issue("direct",13);
                send(reviewer,CARDS,orphan,"pending");
                long revision = count(db,"SELECT revision FROM joker_ops_account WHERE id="+reviewerId);
                WorkbenchCheck.post(admin,"access/accounts/delete",Map.of("id",reviewerId),200);
                String replacementPassword = id();
                WorkbenchCheck.post(admin,"access/accounts",Map.of("login","renamed_card_reviewer","roleId",role,"enabled",true,"password",replacementPassword),200);
                // 强制复现旧 MySQL 自增主键复用；额外模拟旧版回退建号，以覆盖首次登录补齐身份键。
                HallOperationsCheck.sql(db,"UPDATE joker_ops_account SET id=?,revision=?,operator_key=NULL WHERE login='renamed_card_reviewer'",reviewerId,revision);
                WorkbenchCheck.get(reviewer,"session",401);
                var replacement = OperationsCheck.client();
                var replacementIdentity = Json.parseObject(WorkbenchCheck.post(replacement,"login",
                        Map.of("username","renamed_card_reviewer","password",replacementPassword),200));
                check(!originalKey.equals(replacementIdentity.get("operatorKey")), "相同编号、登录名和版本的新账号必须使用新身份");
                WorkbenchCheck.get(reviewer,"session",401);
                WorkbenchCheck.post(replacement,CARDS,orphan,409);
                check("[]".equals(WorkbenchCheck.get(replacement,QUEUE+"?mine=true&key="+orphan.get("requestId"),200)),"新账号不能继承原账号的复核申请");
                WorkbenchCheck.post(replacement,decision(key),APPROVE,409);
                WorkbenchCheck.post(admin,decision(orphan.get("requestId")),APPROVE,409);
                send(admin,decision(orphan.get("requestId")),REJECT,"rejected");
            } finally {
                policy(admin,0);
                WorkbenchCheck.post(admin,"access/accounts/delete",Map.of("id",reviewerId),200);
                WorkbenchCheck.post(admin,"access/roles/delete",Map.of("id",role),200);
            }
        }
        System.out.println("Verified manual card approval, separate permissions, agent scope, concurrent decisions, retries and accounting.");
    }
}
