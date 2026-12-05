package com.j.joker.operations;

import com.j.joker.datasource.FlexStore;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.*;
import com.mybatisflex.core.query.QueryWrapper;
import com.mybatisflex.core.query.QueryCondition;
import static com.j.joker.datasource.FlexStore.field;
import static com.j.joker.datasource.FlexStore.select;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

/** 旧后台的跨账号查询在服务端限定岗位、字段和每页数量。账号密钥与支付凭据不会进入结果。 */
@RestController
@RequestMapping("/ops/workbench")
public class WorkbenchReports {
    private final OperationsController auth;
    private final FlexStore db;
    WorkbenchReports(OperationsController auth,FlexStore db) { this.auth=auth; this.db=db; }
    @ModelAttribute void noCache(HttpServletResponse res){ res.setHeader("Cache-Control","no-store"); }

    record Report(String permission,String from,String columns,String keys,String order) {}
    private static final Map<String,Report> REPORTS = Map.ofEntries(
        Map.entry("members",new Report("players","t_user","userid,nick_name,state,agent_id,create_date,last_login","userid:n,agent_id:n,nick_name:s","userid DESC")),
        Map.entry("agents",new Report("agents","ims_tpuser","id,username,userid,parentid,status,cardcount,discount,addtime","id:n,username:s,userid:n,parentid:n","id DESC")),
        Map.entry("applications",new Report("agents","ims_tpuser","id,username,userid,status,parentid,addtime","id:n,userid:n,status:n","id DESC")),
        Map.entry("rebates",new Report("ledger","ims_tpcard","id,userid,money,agentid,agentincome,parentid,parentincome,grandparentid,grandparentincome,surplus,create_time","userid:n,agentid:n,parentid:n,grandparentid:n","id DESC")),
        Map.entry("agentReports",new Report("ledger","ims_tpagentgoldreport","id,agent_id,date,player_count,play_count,order_count,use_money,surplus","agent_id:n","date DESC,id DESC")),
        Map.entry("clubs",new Report("clubs","t_group_player","group_id,group_name,ower_id,show_group_id,create_time","group_id:n,show_group_id:n,ower_id:n,group_name:s","group_id DESC")),
        Map.entry("unions",new Report("clubs","t_group_union","id,union_name,cost_pattern,commission,create_time","id:n,union_name:s","id DESC")),
        Map.entry("clubMembers",new Report("clubs","t_player_group","id,group_id,player_id,up_player_id,player_type,create_time","group_id:n,player_id:n,up_player_id:n","id DESC")),
        Map.entry("promoters",new Report("promotion","t_yaoqing_bangding","id,user_id,promoter_id,promoter_name,date,yaoqing_roomcards","user_id:n,promoter_id:n","id DESC")),
        Map.entry("orders",new Report("orders","ims_tporders","ims_tporders.orderid,ims_tporders.order_no,ims_tporders.player_id,ims_tporders.goodsid,ims_tporders.count,ims_tporders.price,joker_ops_order_edit.display_price,ims_tporders.ordersstatus,joker_ops_order_edit.note,ims_tporders.create_at","ims_tporders.orderid:n,ims_tporders.player_id:n,ims_tporders.order_no:s","ims_tporders.orderid DESC")),
        Map.entry("issued",new Report("issue","joker_ops_card_issue","request_id,uid,agent_id,cards,balance_after,reason,operator_name,created_at","uid:n,agent_id:n,request_id:s","created_at DESC,request_id DESC")),
        Map.entry("complaints",new Report("tickets","ims_tpcomplaint","id,user_id,type,advice,addtime","user_id:n,id:n","id DESC")),
        Map.entry("feedback",new Report("tickets","t_feedback","id,user_id,content,date","user_id:n,id:n","id DESC")),
        Map.entry("publishedArticles",new Report("promotion","joker_ops_article","id,title,updated_at","id:n,title:s","id DESC")),
        Map.entry("articles",new Report("content","joker_ops_article","id,title,content,published,updated_at","id:n,title:s","id DESC")),
        Map.entry("tests",new Report("system","t_test_config","userid,level,isTest,status,create_time","userid:n,level:n","create_time DESC,userid,level")),
        Map.entry("games",new Report("rooms","t_game","game_Id,name,level,type,is_show,status","game_Id:n,level:n,name:s","game_Id DESC"))
    );

    @GetMapping("/reports/{kind}")
    public List<Map<String,Object>> records(HttpServletRequest req,@PathVariable String kind,
            @RequestParam(defaultValue="") String key,@RequestParam(defaultValue="0") int page) {
        var report=REPORTS.get(kind);
        if(report==null) throw new ResponseStatusException(NOT_FOUND);
        auth.permit(req,report.permission());
        if(page<0 || page>100000 || key.length()>100) throw new ResponseStatusException(BAD_REQUEST);
        var query=select(report.from(),report.columns().split(","));
        if(kind.equals("orders")) joinVisibleOrders(query);
        if(kind.equals("applications")) query.and(field("status").eq(0));
        if(kind.equals("issued")) query.and(field("balance_after").isNotNull());
        if(kind.equals("publishedArticles")) query.and(field("published").eq(true));

        String trimmed = key.strip();
        if(!trimmed.isEmpty()) {
            boolean numeric=trimmed.matches("[0-9]{1,18}");
            QueryCondition matches=null;
            for(String search:report.keys().split(",")) {
                String[] parts=search.split(":");
                if(parts[1].equals("n") && !numeric) continue;
                var condition=field(parts[0]).eq(parts[1].equals("n")?Long.valueOf(trimmed):trimmed);
                matches=matches==null?condition:matches.or(condition);
            }
            if(matches==null) return List.of();
            query.and(matches);
        }
        for(String sort:report.order().split(",")) {
            String[] parts=sort.split(" ");
            query.orderBy(field(parts[0]),parts.length==1);
        }
        return db.list(query.limit((long)page*50,51));
    }

    static QueryWrapper joinVisibleOrders(QueryWrapper query) {
        query.leftJoin("joker_ops_order_edit").on(field("joker_ops_order_edit.order_id").eq(field("ims_tporders.orderid")));
        return query.and(field("joker_ops_order_edit.hidden").isNull().or(field("joker_ops_order_edit.hidden").eq(false)));
    }

    @GetMapping("/overview")
    public Map<String,Object> overview(HttpServletRequest req) {
        var identity=auth.session(req); var data=new LinkedHashMap<String,Object>();
        if(identity.permissions().contains("players")) data.put("members",db.count(QueryWrapper.create().from("t_user")));
        if(identity.permissions().contains("tickets")) {
            data.put("cases",db.count(QueryWrapper.create().from("joker_ops_case").where(field("state").eq("open"))));
            data.put("unreadChats",db.count(QueryWrapper.create().from("joker_support_session")
                    .where(field("status").eq("open")).and(field("unread_for_staff").gt(0))));
        }
        if(identity.permissions().contains("orders")) data.put("orders",db.count(joinVisibleOrders(QueryWrapper.create().from("ims_tporders")).and(field("ordersstatus").eq(0))));
        if(identity.permissions().contains("clubs")) data.put("clubs",db.count(QueryWrapper.create().from("t_group_player")));
        return data;
    }
}
