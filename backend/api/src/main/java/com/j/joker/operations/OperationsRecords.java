package com.j.joker.operations;

import static org.springframework.http.HttpStatus.*;
import com.j.joker.cache.CacheManager;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/ops")
public class OperationsRecords {
    private final OperationsController access;
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    OperationsRecords(OperationsController access, Channels channels, @Qualifier("transactionManager") PlatformTransactionManager manager) {
        this.access = access;
        this.db = channels.db;
        this.tx = new TransactionTemplate(manager);
    }

    record Catalog(String table, String id, List<String> fields) {
        Catalog(String table, String id, String columns) { this(table,id,List.of(columns.split(","))); }
    }
    private static final Map<String,Catalog> CATALOG = Map.of(
        "news",new Catalog("t_announcement","id","name,type,content,start_date,end_date,status"),
        "versions",new Catalog("t_version","id","type,version,change_content,update_url,mani_url,is_manual,status"),
        "products",new Catalog("ims_tpgoods","goodsid","goodsname,cardnum,goodsprice,category_type,goodsstatus,photo"),
        "exchanges",new Catalog("t_goods","goods_id","name,price,category_type,status"),
        "tasks",new Catalog("t_task","id","task_id,parent_id,squence,task_name,task_describe,task_term,gift,status"),
        "pools",new Catalog("joker_award_pool","id","game_id,title,starts_at,ends_at,enabled")
    );

    private Catalog catalog(String kind) {
        Catalog result = CATALOG.get(kind);
        if (result == null) throw new ResponseStatusException(NOT_FOUND);
        return result;
    }

    @GetMapping("/content/{kind}")
    public List<Map<String,Object>> list(HttpServletRequest req,@PathVariable String kind,
                                         @RequestParam(defaultValue="0") long before) {
        access.operator(req);
        Catalog c = catalog(kind);
        String scope = switch(kind) { case "versions" -> "type=2 AND "; case "exchanges" -> "category_type=1 AND "; default -> ""; };
        return db.queryForList("SELECT "+c.id+" AS record_id,"+String.join(",",c.fields)+" FROM "+c.table+
                 " WHERE "+scope+"(?=0 OR "+c.id+"<?) ORDER BY "+c.id+" DESC LIMIT 100",before,before);
    }

    public record Edit(Long id, Map<String,String> values) {}
    private static void require(boolean valid) { if (!valid) throw new ResponseStatusException(BAD_REQUEST,"内容无效"); }
    private static void validate(String kind, Map<String,String> v) {
        try {
            for (var e : v.entrySet()) {
                String key=e.getKey(), value=e.getValue();
                require(value!=null && value.length() <= (key.equals("content")?2000:255));
                switch(key) {
                    case "goodsprice" -> require(value.matches("[0-9]{1,8}(\\.[0-9]{1,2})?") && new BigDecimal(value).signum()>0);
                    case "cardnum","price","game_id","task_id" -> require(Integer.parseInt(value)>0);
                    case "task_term","squence","parent_id" -> require(Integer.parseInt(value)>=0);
                    case "enabled","goodsstatus","is_manual" -> require(Set.of("0","1").contains(value));
                    case "status" -> require(Set.of("0","1","2").contains(value));
                    case "update_url","mani_url","photo" -> require(value.isEmpty() || java.net.URI.create(value).getScheme().equalsIgnoreCase("https"));
                    case "type","title","name","goodsname","task_name","category_type","content" -> require(!value.isBlank());
                    case "version" -> require(value.matches("[0-9]{1,8}(\\.[0-9]{1,8}){0,4}"));
                    default -> { }
                }
            }
            if (kind.equals("versions")) require(v.get("type").equals("2"));
            if (kind.equals("exchanges")) require(v.get("category_type").equals("1"));
            if (kind.equals("news") || kind.equals("pools")) {
                String a=kind.equals("news")?"start_date":"starts_at", b=kind.equals("news")?"end_date":"ends_at";
                require(LocalDateTime.parse(v.get(a).replace(" ","T")).isBefore(LocalDateTime.parse(v.get(b).replace(" ","T"))));
            }
            if (kind.equals("tasks") && Integer.parseInt(v.get("parent_id"))>0) {
                int task=Integer.parseInt(v.get("task_id"));
                if (task==5) require(Integer.parseInt(v.get("gift"))>0);
                if (task==6) {
                    var gift=new com.fasterxml.jackson.databind.ObjectMapper().readTree(v.get("gift"));
                    for (String field : List.of("roomCard","gold")) require(Integer.parseInt(gift.path(field).asText("0"))>=0);
                }
            }
        } catch (Exception e) { throw new ResponseStatusException(BAD_REQUEST,"请核对字段、日期与数值"); }
    }

    @PostMapping(value="/content/{kind}",headers="X-Joker-Ops=1",consumes="application/json")
    public void save(HttpServletRequest req,@PathVariable String kind,@RequestBody Edit edit) {
        String who=access.operator(req);
        Catalog c=catalog(kind);
        var v=edit.values();
        require(v!=null && v.keySet().equals(Set.copyOf(c.fields)));
        validate(kind,v);
        Set<String> invalidate=new HashSet<>();
        tx.executeWithoutResult(s -> {
            List<Object> args=new ArrayList<>(c.fields.stream().map(v::get).toList());
            if (edit.id()==null) {
                db.update("INSERT INTO "+c.table+"("+String.join(",",c.fields)+") VALUES("+String.join(",",Collections.nCopies(args.size(),"?"))+")",args.toArray());
            } else {
                var prev=db.queryForList("SELECT "+String.join(",",c.fields)+" FROM "+c.table+" WHERE "+c.id+"=? FOR UPDATE",edit.id());
                if (prev.isEmpty()) throw new ResponseStatusException(NOT_FOUND);
                if(kind.equals("versions")) require("2".equals(String.valueOf(prev.getFirst().get("type"))));
                if(kind.equals("exchanges")) require("1".equals(String.valueOf(prev.getFirst().get("category_type"))));
                if(kind.equals("news")) invalidate.add("ANNOUNCEMENT_"+prev.getFirst().get("type"));
                if(kind.equals("products")) invalidate.add("ITEM_GOODS"+prev.getFirst().get("category_type"));
                args.add(edit.id());
                db.update("UPDATE "+c.table+" SET "+String.join("=?,",c.fields)+"=? WHERE "+c.id+"=?",args.toArray());
            }
            access.audit(who,edit.id()==null?"新增内容":"编辑内容",kind,Objects.toString(edit.id(),"新增")+" "+v.getOrDefault("name",v.getOrDefault("title","")));
        });
        switch(kind) {
            case "versions" -> invalidate.add("GAME_HALL_VERSION");
            case "news" -> invalidate.add("ANNOUNCEMENT_"+v.get("type"));
            case "products" -> invalidate.addAll(List.of("ITEM_GOODS"+v.get("category_type"),"ITEM_GOODSnull","ITEM_GOODS"));
            case "tasks" -> invalidate.add("TASK");
            default -> { }
        }
        if (!invalidate.isEmpty()) {
            var cache=CacheManager.getCache();
            try { invalidate.forEach(cache::del); } finally { CacheManager.releaseCache(cache); }
        }
    }

    public record Ticket(Long uid, Long room, String category, String description) {}
    public record Resolution(String resolution) {}
    @PostMapping(value="/cases",headers="X-Joker-Ops=1",consumes="application/json")
    public void open(HttpServletRequest req,@RequestBody Ticket ticket) {
        String who=access.operator(req,"support");
        require(ticket.uid()!=null && ticket.uid()>0 && ticket.category()!=null && Set.of("账号申诉","结算争议","充值问题").contains(ticket.category()));
        require(ticket.description()!=null && !ticket.description().isBlank() && ticket.description().length()<=500);
        tx.executeWithoutResult(s -> {
            db.update("INSERT INTO joker_ops_case(uid,room_code,category,description,opened_by) VALUES(?,?,?,?,?)",ticket.uid(),ticket.room(),ticket.category(),ticket.description(),who);
            access.audit(who,"登记工单",ticket.uid().toString(),ticket.category());
        });
    }
    @GetMapping("/cases")
    public List<Map<String,Object>> cases(HttpServletRequest req,@RequestParam(defaultValue="open") String state) {
        access.operator(req,"support");
        require(Set.of("open","resolved").contains(state));
        return db.queryForList("SELECT * FROM joker_ops_case WHERE state=? ORDER BY id DESC LIMIT 100",state);
    }
    @PostMapping(value="/cases/{id}/resolve",headers="X-Joker-Ops=1",consumes="application/json")
    public void resolve(HttpServletRequest req,@PathVariable long id,@RequestBody Resolution value) {
        String who=access.operator(req,"support");
        require(value.resolution()!=null && !value.resolution().isBlank() && value.resolution().length()<=500);
        tx.executeWithoutResult(s -> {
            if(db.update("UPDATE joker_ops_case SET state='resolved',resolved_at=NOW(),resolved_by=?,resolution=? WHERE id=? AND state='open'",who,value.resolution(),id)!=1)
                throw new ResponseStatusException(CONFLICT,"工单已处理或不存在");
            access.audit(who,"处理工单",String.valueOf(id),value.resolution());
        });
    }
}
