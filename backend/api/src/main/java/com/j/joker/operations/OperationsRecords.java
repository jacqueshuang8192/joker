package com.j.joker.operations;

import com.j.joker.datasource.FlexStore;
import com.j.joker.mapper.PublicationMapper;

import static org.springframework.http.HttpStatus.*;
import com.j.joker.cache.CacheManager;
import jakarta.servlet.http.HttpServletRequest;
import com.fasterxml.jackson.databind.JsonNode;
import com.j.joker.service.player.RegistrationAssets;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;
import org.springframework.beans.factory.annotation.Qualifier;
import com.mybatisflex.core.query.QueryWrapper;
import com.mybatisflex.core.row.Row;
import static com.j.joker.datasource.FlexStore.field;
import static com.j.joker.datasource.FlexStore.select;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/ops")
public class OperationsRecords {
    private final OperationsController access;
    private final FlexStore db;
    private final TransactionTemplate tx;
    private final RegistrationAssets assets;
    private final PublicationMapper publications;

    OperationsRecords(OperationsController access, FlexStore db, RegistrationAssets assets, PublicationMapper publications, @Qualifier("transactionManager") PlatformTransactionManager manager) {
        this.assets = assets;
        this.publications = publications;
        this.access = access;
        this.db = db;
        this.tx = new TransactionTemplate(manager);
    }

    @ModelAttribute
    void noCache(jakarta.servlet.http.HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
    }

    record Catalog(String table, String id, List<String> fields) {
        Catalog(String table, String id, String columns) { this(table,id,List.of(columns.split(","))); }
    }
    private static final Map<String,Catalog> CATALOG = Map.of(
        "articles",new Catalog("joker_ops_article","id","title,content,published"),
        "news",new Catalog("t_announcement","id","name,type,content,start_date,end_date,status"),
        "versions",new Catalog("t_version","id","type,version,change_content,update_url,mani_url,is_manual,status"),
        "products",new Catalog("ims_tpgoods","goodsid","goodsname,cardnum,goodsprice,category_type,goodsstatus,photo"),
        "exchanges",new Catalog("t_goods","goods_id","name,price,photo,remark,category_type,status"),
        "tasks",new Catalog("t_task","id","task_id,parent_id,squence,task_name,task_describe,task_term,gift,status"),
        "pools",new Catalog("joker_award_pool","id","game_id,title,starts_at,ends_at,enabled")
    );

    private Catalog catalog(String kind) {
        Catalog result = CATALOG.get(kind);
        if (result == null) throw new ResponseStatusException(NOT_FOUND);
        return result;
    }

    @GetMapping("/content/{kind}")
    public List<?> list(HttpServletRequest req,@PathVariable String kind,
                                         @RequestParam(defaultValue="0") long before,
                                         @RequestParam(defaultValue="all") String phase) {
        if (kind.equals("exchanges")) {
            var permissions = access.session(req).permissions();
            if (!permissions.contains("content") && !permissions.contains("fulfill"))
                throw new ResponseStatusException(FORBIDDEN);
        } else {
            access.permit(req,"content");
        }
        if (kind.equals("news")) {
            require(before >= 0 && Set.of("all","draft","upcoming","live","ended","invalid").contains(phase));
            return publications.announcements(before, phase, new Date());
        }
        Catalog c = catalog(kind);
        require(before >= 0);
        var columns=new ArrayList<com.mybatisflex.core.query.QueryColumn>();
        columns.add(field(c.id).as("record_id"));
        c.fields.forEach(name->columns.add(field(name)));
        var query=QueryWrapper.create().select(columns).from(c.table).orderBy(field(c.id).desc()).limit(100);
        if(kind.equals("versions")) query.and(field("type").eq(2));
        if(kind.equals("exchanges")) query.and(field("category_type").eq(1));
        if(before!=0) query.and(field(c.id).lt(before));
        return db.list(query);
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
                    case "published","enabled","goodsstatus","is_manual" -> require(Set.of("0","1").contains(value));
                    case "status" -> require(Set.of("0","1","2").contains(value));
                    case "update_url","mani_url","photo" -> require(value.isEmpty() || java.net.URI.create(value).getScheme().equalsIgnoreCase("https"));
                    case "type","title","name","goodsname","task_name","category_type","content" -> require(!value.isBlank());
                    case "version" -> require(value.matches("[0-9]{1,8}(\\.[0-9]{1,8}){0,4}"));
                    default -> { }
                }
            }
            if (kind.equals("articles")) require(v.get("title").length() <= 160);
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
        String who=access.permit(req,"content");
        Catalog c=catalog(kind);
        require(edit.values()!=null);
        var v=new HashMap<>(edit.values());
        AnnouncementText announcement = kind.equals("news") && v.containsKey("rich_content")
                ? AnnouncementText.parse(v.remove("rich_content")) : null;
        if (announcement != null) v.put("content", announcement.plain());
        require(v.keySet().equals(Set.copyOf(c.fields)));
        validate(kind,v);
        Set<String> invalidate=new HashSet<>();
        tx.executeWithoutResult(s -> {
            Row record=new Row();
            c.fields.forEach(name -> record.set(name,v.get(name)));
            if (announcement != null) record.set("rich_content", announcement.rich());
            if (edit.id()==null) {
                if (kind.equals("exchanges")) record.set("create_date", new Date());
                db.insert(c.table,record);
            } else {
                var prev=db.list(select(c.table,c.fields.toArray(String[]::new)).where(field(c.id).eq(edit.id())).forUpdate());
                if (prev.isEmpty()) throw new ResponseStatusException(NOT_FOUND);
                if(kind.equals("versions")) require("2".equals(String.valueOf(prev.getFirst().get("type"))));
                if(kind.equals("exchanges")) require("1".equals(String.valueOf(prev.getFirst().get("category_type"))));
                if(kind.equals("news")) {
                    invalidate.add("ANNOUNCEMENT_"+prev.getFirst().get("type"));
                    // 旧后台单改标题时保留格式；替换正文时清除已经失效的格式。
                    if (announcement == null && !Objects.equals(prev.getFirst().get("content"),v.get("content")))
                        record.set("rich_content", null);
                }
                if(kind.equals("products")) invalidate.add("ITEM_GOODS"+prev.getFirst().get("category_type"));
                db.update(c.table,record,field(c.id).eq(edit.id()));
            }
            access.audit(who,edit.id()==null?"新增内容":"编辑内容",kind,Objects.toString(edit.id(),"新增")+" "+v.getOrDefault("name",v.getOrDefault("title","")));
        });
        switch(kind) {
            case "versions" -> invalidate.add("GAME_HALL_VERSION");
            case "news" -> invalidate.add("ANNOUNCEMENT_"+v.get("type"));
            case "products" -> invalidate.addAll(List.of("ITEM_GOODS"+v.get("category_type"),"ITEM_GOODSnull","ITEM_GOODS"));
            case "exchanges" -> invalidate.addAll(List.of("ITEM_GOODS1","ITEM_GOODS999","ITEM_GOODS"));
            case "tasks" -> invalidate.add("TASK");
            default -> { }
        }
        if (!invalidate.isEmpty()) {
            var cache=CacheManager.getCache();
            try { invalidate.forEach(cache::del); } finally { CacheManager.releaseCache(cache); }
        }
    }

    public record DeleteContent(long id) {}

    @Transactional
    @PostMapping(value="/content/{kind}/delete",headers="X-Joker-Ops=1",consumes="application/json")
    public void deleteContent(HttpServletRequest req,@PathVariable String kind,@RequestBody DeleteContent input){
        String who=access.permit(req,"content");
        if(!Set.of("articles","news","products","exchanges").contains(kind)) throw new ResponseStatusException(BAD_REQUEST);
        var c=catalog(kind);
        var previous=db.list(select(c.table,c.fields.toArray(String[]::new)).where(field(c.id).eq(input.id)).forUpdate());
        if(previous.isEmpty())throw new ResponseStatusException(NOT_FOUND);
        if(kind.equals("products") && !db.list(select("ims_tporders","orderid").where(field("goodsid").eq(input.id)).limit(1)).isEmpty())
            throw new ResponseStatusException(CONFLICT,"已有订单引用此商品，请编辑为下架以保留订单关联");
        if(kind.equals("exchanges") && !db.list(select("t_exchange_history","id").where(field("goods_id").eq(input.id)).limit(1)).isEmpty())
            throw new ResponseStatusException(CONFLICT,"已有玩家兑换此商品，请编辑为下架以保留兑换记录");
        db.delete(c.table,field(c.id).eq(input.id));
        access.audit(who,"删除内容",kind,String.valueOf(input.id));
        if(!kind.equals("articles")) {
            var keys=switch(kind) {
                case "news" -> List.of("ANNOUNCEMENT_"+previous.getFirst().get("type"));
                case "exchanges" -> List.of("ITEM_GOODS1","ITEM_GOODS999","ITEM_GOODS");
                default -> List.of("ITEM_GOODS"+previous.getFirst().get("category_type"),"ITEM_GOODSnull","ITEM_GOODS");
            };
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(new org.springframework.transaction.support.TransactionSynchronization(){
                @Override public void afterCommit(){var cache=CacheManager.getCache();try{keys.forEach(cache::del);}finally{CacheManager.releaseCache(cache);}}
            });
        }
    }

    @GetMapping("/article/{id}")
    @Transactional
    public Map<String,Object> published(@PathVariable long id, @RequestParam(required=false) String channel) {
        var rows=db.list(select("joker_ops_article","title","content","updated_at").where(field("id").eq(id)).and(field("published").eq(true)));
        if(rows.isEmpty())throw new ResponseStatusException(NOT_FOUND);
        if (channel != null && channel.matches("[0-9a-f]{32}")) publications.visit(id,channel);
        return rows.getFirst();
    }

    @GetMapping("/promotion/articles/{id}/channels")
    public List<Map<String,Object>> channels(HttpServletRequest req, @PathVariable long id) {
        access.permit(req,"promotion");
        var visible=select("joker_ops_article","id").where(field("id").eq(id));
        if (!access.session(req).permissions().contains("content")) visible.and(field("published").eq(true));
        if (db.rows(visible).isEmpty())
            throw new ResponseStatusException(NOT_FOUND);
        return db.list(select("joker_ops_article_channel","channel","token","visits","last_visited_at","created_at")
                .where(field("article_id").eq(id)).orderBy(field("visits").desc(),field("channel").asc()));
    }

    public record Channel(String name) {}

    @Transactional
    @PostMapping(value="/promotion/articles/{id}/channels",headers="X-Joker-Ops=1",consumes="application/json")
    public Map<String,String> share(HttpServletRequest req, @PathVariable long id, @RequestBody Channel input) {
        String who=access.permit(req,"promotion");
        String name=Objects.toString(input.name(),"").strip();
        require(!name.isEmpty() && name.length()<=64 && name.chars().noneMatch(Character::isISOControl));
        // 锁住文章，使重复点击、并发创建及撤回按同一顺序提交。
        var article=db.rows(select("joker_ops_article","id").where(field("id").eq(id)).and(field("published").eq(true)).forUpdate());
        if(article.isEmpty())throw new ResponseStatusException(NOT_FOUND,"文章尚未发布或已删除");
        var existing=db.rows(select("joker_ops_article_channel","token").where(field("article_id").eq(id)).and(field("channel").eq(name)));
        if(!existing.isEmpty())return Map.of("token",existing.getFirst().getString("token"));
        if(db.count(select("joker_ops_article_channel","token").where(field("article_id").eq(id)))>=200)
            throw new ResponseStatusException(CONFLICT,"每篇文章最多建立 200 个渠道");
        String token=UUID.randomUUID().toString().replace("-","");
        db.insert("joker_ops_article_channel",Row.of("article_id",id).set("token",token).set("channel",name));
        access.audit(who,"创建分享渠道",String.valueOf(id),name);
        return Map.of("token",token);
    }

    @GetMapping("/registration-assets")
    public RegistrationAssets.Values registrationAssets(HttpServletRequest req) {
        access.permit(req,"settings");
        return assets.current();
    }

    private static int initialValue(JsonNode values, String field) {
        JsonNode entry = values.path(field);
        require(entry.isIntegralNumber() && entry.canConvertToInt() && entry.intValue() >= 0);
        return entry.intValue();
    }

    @PostMapping(value="/registration-assets", headers="X-Joker-Ops=1", consumes="application/json")
    public RegistrationAssets.Values changeAssets(HttpServletRequest req, @RequestBody JsonNode input) {
        // 只有管理员能调整新账号初值，写配置和审计共用事务，已有玩家的资产不会被更新。
        String who = access.permit(req,"settings");
        require(input.isObject() && input.size() == 6);
        var values = new RegistrationAssets.Values(initialValue(input,"roomCards"), initialValue(input,"coins"),
                initialValue(input,"accountPoints"), initialValue(input,"claimableIncome"),
                initialValue(input,"totalIncome"), initialValue(input,"referralCards"));
        tx.executeWithoutResult(status -> {
            assets.save(values);
            access.audit(who, "注册初始资产", "新账号", values.toString());
        });
        return values;
    }

    @GetMapping("/room-owner-rebate")
    public Map<String,Integer> ownerRebate(HttpServletRequest request) {
        access.permit(request,"settings");
        var rows=db.list(select("joker_room_owner_rebate_policy","rate_percent").where(field("id").eq(1)));
        return Map.of("ratePercent",((Number)rows.getFirst().get("rate_percent")).intValue());
    }

    @PostMapping(value="/room-owner-rebate",headers="X-Joker-Ops=1",consumes="application/json")
    public void setOwnerRebate(HttpServletRequest request,@RequestBody JsonNode body) {
        String who=access.permit(request,"settings");
        var rate=body.path("ratePercent");
        require(rate.isIntegralNumber() && rate.canConvertToInt() && rate.intValue()>=0 && rate.intValue()<=100);
        tx.executeWithoutResult(s -> {
            db.update("joker_room_owner_rebate_policy",Row.of("rate_percent",rate.intValue()),field("id").eq(1));
            access.audit(who,"设置房主返利","筹码兑换手续费",rate.intValue()+"%");
        });
    }

    static final Set<String> CASE_CATEGORIES = Set.of(
            "账号申诉","结算争议","充值问题","兑换核销","玩法建议","其他问题","充值核查","玩家投诉","玩家反馈");
    public record Ticket(Long uid, String room, String roomKind, String category, String title, String contact, String description) {}
    public record Resolution(String resolution) {}
    @PostMapping(value="/cases",headers="X-Joker-Ops=1",consumes="application/json")
    public void open(HttpServletRequest req,@RequestBody Ticket ticket) {
        String who=access.permit(req,"tickets");
        require(ticket.uid()!=null && ticket.uid()>0 && ticket.category()!=null && CASE_CATEGORIES.contains(ticket.category()));
        require(ticket.description()!=null && !ticket.description().isBlank() && ticket.description().length()<=1000);
        String title = ticket.title() == null ? "" : ticket.title().strip();
        String contact = ticket.contact() == null ? "" : ticket.contact().strip();
        require(title.length() <= 100 && contact.length() <= 64);
        String kind = ticket.roomKind() == null ? "friend" : ticket.roomKind();
        require(ticket.room() == null || OperationsRooms.validReference(kind, ticket.room()));
        tx.executeWithoutResult(s -> {
            var row = Row.ofKey(com.mybatisflex.core.row.RowKey.AUTO).set("uid",ticket.uid()).set("room_code",ticket.room())
                    .set("room_kind",ticket.room()==null?"friend":kind).set("category",ticket.category())
                    .set("title",title).set("contact",contact)
                    .set("description",ticket.description()).set("opened_by",who);
            db.insert("joker_ops_case",row);
            SupportCases.event(db,row.getLong("id"),"登记",who,ticket.category());
            access.audit(who,"登记工单",ticket.uid().toString(),ticket.category());
        });
    }
    @GetMapping("/cases")
    public List<Map<String,Object>> cases(HttpServletRequest req,@RequestParam(defaultValue="open") String state,
                                          @RequestParam(required=false) Long id, @RequestParam(required=false) Long uid,
                                          @RequestParam(defaultValue="all") String scope,
                                          @RequestParam(defaultValue="") String category,
                                          @RequestParam(defaultValue="") String source,
                                          @RequestParam(defaultValue="") String key,
                                          @RequestParam(defaultValue="0") long before, @RequestParam(defaultValue="100") int limit) {
        String who=access.permit(req,"tickets");
        require(Set.of("open","resolved","all").contains(state)
                && Set.of("all","mine","unclaimed").contains(scope)
                && (id==null || id>0) && (uid==null || uid>0)
                && key.length()<=100 && before>=0 && limit>0 && limit<=100);
        if (!category.isBlank()) require(CASE_CATEGORIES.contains(category.strip()));
        if (!source.isBlank()) require(Set.of("player","chat_msg","complaints","feedback","order","manual").contains(source.strip()));
        var q=select("joker_ops_case","id","uid","room_code","room_kind","category","title","contact","description","state","opened_by",
                "assignee","source_kind","source_id","player_unread","created_at","resolved_at","resolved_by","resolution");
        if (!state.equals("all")) q.and(field("state").eq(state));
        if (scope.equals("mine")) q.and(field("assignee").eq(who));
        else if (scope.equals("unclaimed")) q.and(field("assignee").isNull());
        if (!category.isBlank()) q.and(field("category").eq(category.strip()));
        if (!source.isBlank()) {
            String src = source.strip();
            if ("manual".equals(src)) q.and(field("source_kind").isNull());
            else q.and(field("source_kind").eq(src));
        }
        if (id!=null) q.and(field("id").eq(id));
        if (uid!=null) q.and(field("uid").eq(uid));
        String trimmed = key.strip();
        if (!trimmed.isEmpty()) {
            String escaped = SupportText.escapeLike(trimmed);
            var match = field("title").like(escaped)
                    .or(field("description").like(escaped))
                    .or(field("contact").like(escaped))
                    .or(field("room_code").eq(trimmed));
            if (trimmed.matches("[1-9][0-9]{0,17}")) {
                long num = Long.parseLong(trimmed);
                match = match.or(field("id").eq(num)).or(field("uid").eq(num));
            }
            q.and(match);
        }
        if (before!=0) q.and(field("id").lt(before));
        return db.list(q.orderBy(field("id").desc()).limit(limit));
    }
    @PostMapping(value="/cases/{id}/resolve",headers="X-Joker-Ops=1",consumes="application/json")
    public void resolve(HttpServletRequest req,@PathVariable long id,@RequestBody Resolution value) {
        String who=access.permit(req,"tickets");
        require(value.resolution()!=null && !value.resolution().isBlank() && value.resolution().length()<=500);
        tx.executeWithoutResult(s -> {
            if(db.update("joker_ops_case",Row.of("state","resolved").set("resolved_at",LocalDateTime.now()).set("resolved_by",who)
                    .set("resolution",value.resolution()).setRaw("player_unread",field("player_unread").add(1)),
                    field("id").eq(id).and(field("state").eq("open")))!=1)
                throw new ResponseStatusException(CONFLICT,"工单已处理或不存在");
            SupportCases.event(db,id,"结单",who,value.resolution(),true);
            access.audit(who,"处理工单",String.valueOf(id),value.resolution());
        });
    }
}
