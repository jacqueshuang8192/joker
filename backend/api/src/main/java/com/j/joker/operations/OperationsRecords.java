package com.j.joker.operations;

import com.fasterxml.jackson.databind.JsonNode;
import com.j.joker.cache.CacheManager;
import com.j.joker.datasource.FlexStore;
import com.j.joker.mapper.PublicationMapper;
import com.j.joker.service.player.RegistrationAssets;
import com.mybatisflex.core.query.QueryWrapper;
import com.mybatisflex.core.row.Row;
import com.mybatisflex.core.row.RowKey;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.net.URI;
import java.time.LocalDateTime;
import java.util.*;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import static com.j.joker.datasource.FlexStore.field;
import static com.j.joker.datasource.FlexStore.select;
import static org.springframework.http.HttpStatus.*;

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
                                         @RequestParam(defaultValue="all") String phase,
                                         @RequestParam(defaultValue="") String key,
                                         @RequestParam(defaultValue="all") String status,
                                         @RequestParam(defaultValue="all") String category) {
        if (kind.equals("exchanges")) {
            var permissions = access.session(req).permissions();
            if (!permissions.contains("content") && !permissions.contains("fulfill"))
                throw new ResponseStatusException(FORBIDDEN);
        } else {
            access.permit(req,"content");
        }
        String trimmedKey = key == null ? "" : key.strip();
        String trimmedStatus = status == null || status.isBlank() ? "all" : status.strip();
        String trimmedCategory = category == null || category.isBlank() ? "all" : category.strip();
        require(before >= 0 && trimmedKey.length() <= 64 && trimmedStatus.length() <= 16 && trimmedCategory.length() <= 32);
        if (kind.equals("news")) {
            require(Set.of("all","draft","upcoming","live","ended","invalid").contains(phase));
            String escaped = trimmedKey.isEmpty() ? "" : SupportText.escapeLike(trimmedKey);
            String catFilter = "all".equals(trimmedCategory) ? "" : trimmedCategory;
            return publications.announcements(before, phase, new Date(), escaped, catFilter);
        }
        Catalog c = catalog(kind);
        var columns=new ArrayList<com.mybatisflex.core.query.QueryColumn>();
        columns.add(field(c.id).as("record_id"));
        c.fields.forEach(name->columns.add(field(name)));
        var query=QueryWrapper.create().select(columns).from(c.table).orderBy(field(c.id).desc()).limit(101);
        if(kind.equals("versions")) query.and(field("type").eq(2));
        if(kind.equals("exchanges")) query.and(field("category_type").eq(1));
        if(before!=0) query.and(field(c.id).lt(before));
        if (!"all".equals(trimmedStatus)) {
            switch (kind) {
                case "articles" -> {
                    require(Set.of("0", "1").contains(trimmedStatus));
                    query.and(field("published").eq("1".equals(trimmedStatus)));
                }
                case "products" -> {
                    require(Set.of("0", "1").contains(trimmedStatus));
                    query.and(field("goodsstatus").eq(trimmedStatus));
                }
                case "exchanges", "tasks" -> {
                    require(Set.of("0", "1").contains(trimmedStatus));
                    query.and(field("status").eq(trimmedStatus));
                }
                case "versions" -> {
                    require(Set.of("0", "1", "2").contains(trimmedStatus));
                    query.and(field("status").eq(trimmedStatus));
                }
                case "pools" -> {
                    require(Set.of("0", "1").contains(trimmedStatus));
                    query.and(field("enabled").eq("1".equals(trimmedStatus)));
                }
                default -> { }
            }
        }
        if (!"all".equals(trimmedCategory)) {
            switch (kind) {
                case "products" -> {
                    require(Set.of("0", "1", "3").contains(trimmedCategory));
                    query.and(field("category_type").eq(trimmedCategory));
                }
                case "pools" -> {
                    require(trimmedCategory.matches("[1-9][0-9]{0,9}"));
                    query.and(field("game_id").eq(Integer.parseInt(trimmedCategory)));
                }
                default -> { }
            }
        }
        if (!trimmedKey.isEmpty()) {
            String escaped = SupportText.escapeLike(trimmedKey);
            Long numericId = trimmedKey.matches("[1-9][0-9]{0,17}") ? Long.parseLong(trimmedKey) : null;
            var match = switch (kind) {
                case "articles" -> field("title").like(escaped).or(field("content").like(escaped));
                case "versions" -> field("version").like(escaped).or(field("change_content").like(escaped));
                case "products" -> field("goodsname").like(escaped);
                case "exchanges" -> field("name").like(escaped).or(field("remark").like(escaped));
                case "tasks" -> field("task_name").like(escaped).or(field("task_describe").like(escaped));
                case "pools" -> field("title").like(escaped);
                default -> field(c.id).eq(numericId != null ? numericId : -1L);
            };
            if (numericId != null) {
                match = match.or(field(c.id).eq(numericId));
                if ("pools".equals(kind)) match = match.or(field("game_id").eq(numericId));
            }
            query.and(match);
        }
        return db.list(query);
    }

    public record Edit(Long id, Map<String,String> values) {}
    private static void require(boolean valid) { if (!valid) throw new ResponseStatusException(BAD_REQUEST,"内容无效"); }

    private static boolean isValidHttpsUrl(String value) {
        try {
            URI uri = URI.create(value);
            return uri.getScheme() != null
                    && uri.getScheme().equalsIgnoreCase("https")
                    && uri.getHost() != null
                    && uri.getUserInfo() == null;
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    private static boolean isValidRelativeAssetPath(String value) {
        return value.startsWith("/") && !value.startsWith("//") && !value.contains("..")
                && value.chars().noneMatch(Character::isISOControl);
    }

    private static List<String> productCacheKeys(Object categoryType) {
        String cat = Objects.toString(categoryType, "null");
        return List.of(
                "ITEM_GOODS" + cat, "ITEM_GOODSnull", "ITEM_GOODS",
                "ITEM_GOODSIMS_" + cat + "_1", "ITEM_GOODSIMS_" + cat + "_null",
                "ITEM_GOODSIMS_ALL_1", "ITEM_GOODSIMS_ALL_null");
    }

    private static final List<String> EXCHANGE_CACHE_KEYS = List.of(
            "ITEM_GOODS1", "ITEM_GOODS999", "ITEM_GOODS",
            "ITEM_GOODSMALL_1", "ITEM_GOODSMALL_999", "ITEM_GOODSMALL_ALL");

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
                    case "update_url","mani_url" -> require(value.isEmpty() || isValidHttpsUrl(value));
                    case "photo" -> require(value.isEmpty() || isValidHttpsUrl(value) || isValidRelativeAssetPath(value));
                    case "type","title","name","goodsname","task_name","category_type","content" -> require(!value.isBlank());
                    case "version" -> require(value.matches("[0-9]{1,8}(\\.[0-9]{1,8}){0,4}"));
                    default -> { }
                }
            }
            if (kind.equals("articles")) require(v.get("title").length() <= 160);
            if (kind.equals("versions")) require(v.get("type").equals("2"));
            if (kind.equals("products")) require(Set.of("0", "1", "3").contains(v.get("category_type")));
            if (kind.equals("exchanges")) require(v.get("category_type").equals("1") && Set.of("0", "1").contains(v.get("status")));
            if (kind.equals("tasks")) require(Set.of("0", "1").contains(v.get("status")));
            if (kind.equals("news") || kind.equals("pools")) {
                String a=kind.equals("news")?"start_date":"starts_at", b=kind.equals("news")?"end_date":"ends_at";
                require(LocalDateTime.parse(v.get(a).replace(" ","T")).isBefore(LocalDateTime.parse(v.get(b).replace(" ","T"))));
            }
            if (kind.equals("tasks") && Integer.parseInt(v.get("parent_id"))>0) {
                int task=Integer.parseInt(v.get("task_id"));
                if (task==5) require(Integer.parseInt(v.get("gift"))>0);
                if (task==6) {
                    var gift=new com.fasterxml.jackson.databind.ObjectMapper().readTree(v.get("gift"));
                    int rc = Integer.parseInt(gift.path("roomCard").asText("0"));
                    int gd = Integer.parseInt(gift.path("gold").asText("0"));
                    require(rc >= 0 && gd >= 0 && (rc > 0 || gd > 0));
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
            c.fields.forEach(name -> {
                String val = v.get(name);
                if (Set.of("start_date", "end_date", "starts_at", "ends_at").contains(name)) {
                    record.set(name, LocalDateTime.parse(val.replace(" ", "T")));
                } else {
                    record.set(name, val);
                }
            });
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
                if(kind.equals("products")) invalidate.addAll(productCacheKeys(prev.getFirst().get("category_type")));
                db.update(c.table,record,field(c.id).eq(edit.id()));
            }
            access.audit(who,edit.id()==null?"新增内容":"编辑内容",kind,Objects.toString(edit.id(),"新增")+" "+v.getOrDefault("name",v.getOrDefault("title","")));
        });
        switch(kind) {
            case "versions" -> invalidate.add("GAME_HALL_VERSION");
            case "news" -> invalidate.add("ANNOUNCEMENT_"+v.get("type"));
            case "products" -> invalidate.addAll(productCacheKeys(v.get("category_type")));
            case "exchanges" -> invalidate.addAll(EXCHANGE_CACHE_KEYS);
            case "tasks" -> invalidate.add("TASK");
            default -> { }
        }
        if (!invalidate.isEmpty()) {
            var cache=CacheManager.getCache();
            try { invalidate.forEach(cache::del); } finally { CacheManager.releaseCache(cache); }
        }
    }

    public record DeleteContent(long id) {}
    public record ToggleContent(long id, String value) {}

    /** 快速上下架/启停内容记录：仅更新状态位并失效对应缓存，避免历史记录中其他旧字段不合法阻塞紧急下架。 */
    @PostMapping(value = "/content/{kind}/toggle", headers = "X-Joker-Ops=1", consumes = "application/json")
    public void toggleContent(HttpServletRequest req, @PathVariable String kind, @RequestBody ToggleContent input) {
        String who = access.permit(req, "content");
        Catalog c = catalog(kind);
        require(input != null && input.id() > 0 && input.value() != null);
        String next = input.value().strip();
        String statusCol = switch (kind) {
            case "articles" -> { require(Set.of("0", "1").contains(next)); yield "published"; }
            case "products" -> { require(Set.of("0", "1").contains(next)); yield "goodsstatus"; }
            case "pools" -> { require(Set.of("0", "1").contains(next)); yield "enabled"; }
            case "exchanges", "tasks" -> { require(Set.of("0", "1").contains(next)); yield "status"; }
            case "news", "versions" -> { require(Set.of("0", "1", "2").contains(next)); yield "status"; }
            default -> throw new ResponseStatusException(BAD_REQUEST);
        };
        Set<String> invalidate = new HashSet<>();
        tx.executeWithoutResult(s -> {
            var prev = db.list(select(c.table, c.fields.toArray(String[]::new)).where(field(c.id).eq(input.id())).forUpdate());
            if (prev.isEmpty()) throw new ResponseStatusException(NOT_FOUND);
            var row = prev.getFirst();
            if ("versions".equals(kind)) require("2".equals(String.valueOf(row.get("type"))));
            if ("exchanges".equals(kind)) require("1".equals(String.valueOf(row.get("category_type"))));
            Object dbVal = Set.of("published", "enabled").contains(statusCol) ? "1".equals(next) : next;
            db.update(c.table, Row.of(statusCol, dbVal), field(c.id).eq(input.id()));
            switch (kind) {
                case "versions" -> invalidate.add("GAME_HALL_VERSION");
                case "news" -> invalidate.add("ANNOUNCEMENT_" + row.get("type"));
                case "products" -> invalidate.addAll(productCacheKeys(row.get("category_type")));
                case "exchanges" -> invalidate.addAll(EXCHANGE_CACHE_KEYS);
                case "tasks" -> invalidate.add("TASK");
                default -> { }
            }
            String title = Objects.toString(row.getOrDefault("name", row.getOrDefault("title",
                    row.getOrDefault("goodsname", row.getOrDefault("task_name", row.getOrDefault("version", ""))))), "");
            access.audit(who, "上下架内容", kind, input.id() + " " + statusCol + "=" + next + (title.isBlank() ? "" : (" " + title)));
        });
        if (!invalidate.isEmpty()) {
            var cache = CacheManager.getCache();
            try { invalidate.forEach(cache::del); } finally { CacheManager.releaseCache(cache); }
        }
    }

    @Transactional
    @PostMapping(value="/content/{kind}/delete",headers="X-Joker-Ops=1",consumes="application/json")
    public void deleteContent(HttpServletRequest req,@PathVariable String kind,@RequestBody DeleteContent input){
        String who=access.permit(req,"content");
        if(!Set.of("articles","news","products","exchanges","pools").contains(kind) || input == null || input.id() <= 0)
            throw new ResponseStatusException(BAD_REQUEST);
        var c=catalog(kind);
        var previous=db.list(select(c.table,c.fields.toArray(String[]::new)).where(field(c.id).eq(input.id)).forUpdate());
        if(previous.isEmpty())throw new ResponseStatusException(NOT_FOUND);
        if(kind.equals("exchanges") && !"1".equals(String.valueOf(previous.getFirst().get("category_type"))))
            throw new ResponseStatusException(NOT_FOUND);
        if(kind.equals("products") && !db.list(select("ims_tporders","orderid").where(field("goodsid").eq(input.id)).limit(1)).isEmpty())
            throw new ResponseStatusException(CONFLICT,"已有订单引用此商品，请编辑为下架以保留订单关联");
        if(kind.equals("exchanges") && !db.list(select("t_exchange_history","id").where(field("goods_id").eq(input.id)).limit(1)).isEmpty())
            throw new ResponseStatusException(CONFLICT,"已有玩家兑换此商品，请编辑为下架以保留兑换记录");
        if(kind.equals("pools") && !db.list(select("joker_award_pool_entry","uid").where(field("pool_id").eq(input.id)).limit(1)).isEmpty())
            throw new ResponseStatusException(CONFLICT,"已有玩家报名此奖池活动，请编辑为关闭以保留报名名单");
        db.delete(c.table,field(c.id).eq(input.id));
        access.audit(who,"删除内容",kind,String.valueOf(input.id));
        if(!kind.equals("articles") && !kind.equals("pools")) {
            var keys=switch(kind) {
                case "news" -> List.of("ANNOUNCEMENT_"+previous.getFirst().get("type"));
                case "exchanges" -> EXCHANGE_CACHE_KEYS;
                default -> productCacheKeys(previous.getFirst().get("category_type"));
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
    public record DeleteChannel(String token) {}

    @Transactional
    @PostMapping(value="/promotion/articles/{id}/channels/delete",headers="X-Joker-Ops=1",consumes="application/json")
    public void deleteChannel(HttpServletRequest req, @PathVariable long id, @RequestBody DeleteChannel input) {
        String who = access.permit(req, "promotion");
        String token = input == null ? "" : Objects.toString(input.token(), "").strip();
        require(token.matches("[0-9a-f]{32}"));
        var visible = select("joker_ops_article", "id").where(field("id").eq(id));
        if (!access.session(req).permissions().contains("content")) visible.and(field("published").eq(true));
        if (db.rows(visible.forUpdate()).isEmpty()) throw new ResponseStatusException(NOT_FOUND, "文章尚未发布或不存在");
        var existing = db.rows(select("joker_ops_article_channel", "channel")
                .where(field("article_id").eq(id)).and(field("token").eq(token)).forUpdate());
        if (existing.isEmpty()) throw new ResponseStatusException(NOT_FOUND, "未找到该分享渠道");
        String channelName = Objects.toString(existing.getFirst().getString("channel"), "");
        db.delete("joker_ops_article_channel", field("article_id").eq(id).and(field("token").eq(token)));
        access.audit(who, "删除分享渠道", String.valueOf(id), channelName);
    }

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
        int rate = rows.isEmpty() || rows.getFirst().get("rate_percent") == null
                ? 0 : ((Number) rows.getFirst().get("rate_percent")).intValue();
        return Map.of("ratePercent", rate);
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

    /** 客服快捷回复模板读写接口：支持在线客服接待台与工单处理台共享或按场景（chat/case/both）管理常用话术。 */
    public record QuickReplyInput(Long id, String scope, String category, String title, String content, Integer sortOrder) {}

    @GetMapping("/support-quick-replies")
    public List<Map<String, Object>> quickReplies(
            HttpServletRequest req,
            @RequestParam(defaultValue = "all") String scope) {
        access.permitAny(req, "tickets", "settings");
        require(Set.of("all", "chat", "case").contains(scope));
        var q = select("joker_support_quick_reply",
                "id", "scope", "category", "title", "content", "sort_order", "updated_by", "updated_at");
        if ("chat".equals(scope)) q.where(field("scope").in("chat", "both"));
        else if ("case".equals(scope)) q.where(field("scope").in("case", "both"));
        return db.list(q.orderBy(field("sort_order").asc(), field("id").asc()).limit(200));
    }

    @PostMapping(value = "/support-quick-replies", headers = "X-Joker-Ops=1", consumes = "application/json")
    public Map<String, Object> saveQuickReply(HttpServletRequest req, @RequestBody QuickReplyInput input) {
        String who = access.permitAny(req, "settings", "tickets");
        require(input != null);
        String scope = input.scope() == null ? "both" : input.scope().strip();
        require(Set.of("chat", "case", "both").contains(scope));
        String category = SupportText.cleanMessage(input.category() == null ? "通用" : input.category(), 1, 32);
        String title = SupportText.cleanMessage(input.title(), 1, 64);
        int maxContentLen = maxQuickReplyLength(scope);
        String content = SupportText.cleanMessage(input.content(), 1, maxContentLen);
        if (content == null && input.content() != null && input.content().strip().length() > maxContentLen) {
            throw new ResponseStatusException(BAD_REQUEST, "适用工单的快捷话术正文不能超过 500 字（仅在线客服专属话术上限 1000 字）");
        }
        int sortOrder = input.sortOrder() == null ? 0 : input.sortOrder();
        require(category != null && title != null && content != null && sortOrder >= -9999 && sortOrder <= 99999);
        return tx.execute(s -> {
            if (input.id() == null) {
                if (db.count(select("joker_support_quick_reply", "id")) >= 200) {
                    throw new ResponseStatusException(CONFLICT, "快捷回复最多保存 200 条");
                }
                Row row = Row.ofKey(RowKey.AUTO)
                        .set("scope", scope)
                        .set("category", category)
                        .set("title", title)
                        .set("content", content)
                        .set("sort_order", sortOrder)
                        .set("updated_by", who);
                db.insert("joker_support_quick_reply", row);
                long id = row.getLong("id");
                access.audit(who, "新增客服快捷回复", String.valueOf(id), title);
                return Map.of("id", id);
            }
            if (db.rows(select("joker_support_quick_reply", "id").where(field("id").eq(input.id())).forUpdate()).isEmpty()) {
                throw new ResponseStatusException(NOT_FOUND, "未找到该快捷回复");
            }
            db.update("joker_support_quick_reply",
                    Row.of("scope", scope)
                            .set("category", category)
                            .set("title", title)
                            .set("content", content)
                            .set("sort_order", sortOrder)
                            .set("updated_by", who),
                    field("id").eq(input.id()));
            access.audit(who, "编辑客服快捷回复", String.valueOf(input.id()), title);
            return Map.of("id", input.id());
        });
    }

    static int maxQuickReplyLength(String scope) {
        return "chat".equals(scope) ? 1000 : 500;
    }

    @PostMapping(value = "/support-quick-replies/{id}/delete", headers = "X-Joker-Ops=1", consumes = "application/json")
    public void deleteQuickReply(HttpServletRequest req, @PathVariable long id) {
        String who = access.permitAny(req, "settings", "tickets");
        require(id > 0);
        tx.executeWithoutResult(s -> {
            var rows = db.rows(select("joker_support_quick_reply", "title").where(field("id").eq(id)).forUpdate());
            if (rows.isEmpty()) throw new ResponseStatusException(NOT_FOUND, "未找到该快捷回复");
            String title = Objects.toString(rows.getFirst().getString("title"), "");
            db.delete("joker_support_quick_reply", field("id").eq(id));
            access.audit(who, "删除客服快捷回复", String.valueOf(id), title);
        });
    }

    static final Set<String> CASE_CATEGORIES = Set.of(
            "账号申诉","结算争议","充值问题","兑换核销","玩法建议","其他问题","充值核查","玩家投诉","玩家反馈","VIP回访");
    public record Ticket(Long uid, String room, String roomKind, String category, String title, String contact, String description) {}
    public record Resolution(String resolution) {}
    @PostMapping(value="/cases",headers="X-Joker-Ops=1",consumes="application/json")
    public void open(HttpServletRequest req,@RequestBody Ticket ticket) {
        String who=access.permit(req,"tickets");
        require(ticket != null && ticket.uid()!=null && ticket.uid()>0 && ticket.category()!=null && CASE_CATEGORIES.contains(ticket.category()));
        String description = SupportText.cleanMessage(ticket.description(), 1, 1000);
        require(description != null);
        String rawTitle = SupportText.normalizeOptional(ticket.title());
        String title = rawTitle == null ? "" : SupportText.cleanMessage(rawTitle, 1, 100);
        String rawContact = SupportText.normalizeOptional(ticket.contact());
        String contact = rawContact == null ? "" : SupportText.cleanMessage(rawContact, 1, 64);
        require(title != null && contact != null);
        String kind = ticket.roomKind() == null ? "friend" : ticket.roomKind();
        require(ticket.room() == null || OperationsRooms.validReference(kind, ticket.room()));
        LocalDateTime now = LocalDateTime.now(AgentDailyReports.BUSINESS_ZONE);
        tx.executeWithoutResult(s -> {
            var row = Row.ofKey(RowKey.AUTO).set("uid",ticket.uid()).set("room_code",ticket.room())
                    .set("room_kind",ticket.room()==null?"friend":kind).set("category",ticket.category())
                    .set("title",title).set("contact",contact)
                    .set("description",description).set("opened_by",who)
                    .set("staff_unread", 0).set("last_activity_at", now);
            db.insert("joker_ops_case",row);
            SupportCases.event(db,row.getLong("id"),"登记",who,ticket.category());
            access.audit(who,"登记工单",ticket.uid().toString(),ticket.category());
        });
    }
    static final Set<String> CASE_SOURCES = Set.of(
            "player", "chat_msg", "player_all", "complaints", "feedback", "game_message", "order", "manual", "has_room");

    @GetMapping("/cases")
    public List<Map<String,Object>> cases(HttpServletRequest req,@RequestParam(defaultValue="open") String state,
                                          @RequestParam(required=false) Long id, @RequestParam(required=false) Long uid,
                                          @RequestParam(defaultValue="all") String scope,
                                          @RequestParam(defaultValue="") String assignee,
                                          @RequestParam(defaultValue="") String category,
                                          @RequestParam(defaultValue="") String source,
                                          @RequestParam(defaultValue="") String key,
                                          @RequestParam(defaultValue="id") String sort,
                                          @RequestParam(defaultValue="0") long before,
                                          @RequestParam(defaultValue="0") int page,
                                          @RequestParam(required=false) Integer offset,
                                          @RequestParam(defaultValue="100") int limit) {
        String who=access.permit(req,"tickets");
        require(Set.of("open","resolved","all").contains(state)
                && Set.of("all","mine","unclaimed","unread").contains(scope)
                && Set.of("id","activity").contains(sort)
                && (id==null || id>0) && (uid==null || uid>0)
                && assignee.length()<=64 && key.length()<=100
                && before>=0 && page>=0 && page<=10000
                && (offset == null || (offset >= 0 && offset <= 500_000))
                && limit>0 && limit<=100);
        if (!category.isBlank()) require(CASE_CATEGORIES.contains(category.strip()));
        if (!source.isBlank()) require(CASE_SOURCES.contains(source.strip()));
        var q=select("joker_ops_case","id","uid","room_code","room_kind","category","title","contact","description","state","opened_by",
                "assignee","source_kind","source_id","player_unread","staff_unread","created_at","last_activity_at","resolved_at","resolved_by","resolution");
        if (!state.equals("all")) q.and(field("state").eq(state));
        if (scope.equals("mine")) q.and(field("assignee").eq(who));
        else if (scope.equals("unclaimed")) q.and(field("assignee").isNull());
        else if (scope.equals("unread")) q.and(field("staff_unread").gt(0));
        if (!assignee.isBlank()) q.and(field("assignee").eq(assignee.strip()));
        if (!category.isBlank()) q.and(field("category").eq(category.strip()));
        if (!source.isBlank()) {
            String src = source.strip();
            if ("manual".equals(src)) q.and(field("source_kind").isNull());
            else if ("player_all".equals(src)) q.and(field("source_kind").in("player", "chat_msg"));
            else if ("has_room".equals(src)) q.and(field("room_code").isNotNull().and(field("room_code").ne("")));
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
        if ("activity".equals(sort) && before == 0) {
            q.orderBy(field("staff_unread").desc(), field("last_activity_at").desc(), field("id").desc());
            long actualOffset = offset != null ? offset.longValue() : (long) page * limit;
            return db.list(q.limit(actualOffset, limit));
        }
        q.orderBy(field("id").desc());
        return db.list(q.limit(limit));
    }
    @PostMapping(value="/cases/{id}/resolve",headers="X-Joker-Ops=1",consumes="application/json")
    public void resolve(HttpServletRequest req,@PathVariable long id,@RequestBody Resolution value) {
        String who=access.permit(req,"tickets");
        String cleanedResolution = value == null ? null : SupportText.cleanMessage(value.resolution(), 1, 500);
        require(cleanedResolution != null);
        LocalDateTime now = LocalDateTime.now(AgentDailyReports.BUSINESS_ZONE);
        tx.executeWithoutResult(s -> {
            if(db.update("joker_ops_case",Row.of("state","resolved").set("resolved_at",now).set("resolved_by",who)
                    .set("resolution",cleanedResolution).set("staff_unread", 0).set("last_activity_at", now)
                    .setRaw("player_unread",field("player_unread").add(1)),
                    field("id").eq(id).and(field("state").eq("open")))!=1)
                throw new ResponseStatusException(CONFLICT,"工单已处理或不存在");
            SupportCases.event(db,id,"结单",who,cleanedResolution,true);
            access.audit(who,"处理工单",String.valueOf(id),cleanedResolution);
        });
    }

    /** 导出当前筛选条件下的客服工单台账 CSV（单次最多导出最近 5000 条记录）。 */
    @GetMapping("/cases.csv")
    @Transactional(readOnly = true)
    public void exportCases(HttpServletRequest req, jakarta.servlet.http.HttpServletResponse res,
                            @RequestParam(defaultValue = "all") String state,
                            @RequestParam(required = false) Long uid,
                            @RequestParam(defaultValue = "all") String scope,
                            @RequestParam(defaultValue = "") String assignee,
                            @RequestParam(defaultValue = "") String category,
                            @RequestParam(defaultValue = "") String source,
                            @RequestParam(defaultValue = "") String key) throws java.io.IOException {
        String who = access.permit(req, "tickets");
        require(Set.of("open", "resolved", "all").contains(state)
                && Set.of("all", "mine", "unclaimed", "unread").contains(scope)
                && assignee.length() <= 64
                && (uid == null || uid > 0) && key.length() <= 100);
        if (!category.isBlank()) require(CASE_CATEGORIES.contains(category.strip()));
        if (!source.isBlank()) require(CASE_SOURCES.contains(source.strip()));
        var out = CsvExport.begin(res, "cases-" + state + "-" + scope + ".csv");
        CsvExport.writeRow(out, "工单号", "玩家UID", "类别", "标题", "状态", "负责人", "来源", "关联牌桌", "联系方式", "问题描述", "结单结论", "创建时间", "最后活跃时间", "结单时间");
        Long beforeId = null;
        int exported = 0;
        String trimmed = key.strip();
        while (exported < 5_000) {
            var q = select("joker_ops_case", "id", "uid", "room_code", "room_kind", "category", "title", "contact",
                    "description", "state", "assignee", "source_kind", "created_at", "last_activity_at", "resolved_at", "resolution");
            if (!"all".equals(state)) q.and(field("state").eq(state));
            if ("mine".equals(scope)) q.and(field("assignee").eq(who));
            else if ("unclaimed".equals(scope)) q.and(field("assignee").isNull());
            else if ("unread".equals(scope)) q.and(field("staff_unread").gt(0));
            if (!assignee.isBlank()) q.and(field("assignee").eq(assignee.strip()));
            if (!category.isBlank()) q.and(field("category").eq(category.strip()));
            if (!source.isBlank()) {
                String src = source.strip();
                if ("manual".equals(src)) q.and(field("source_kind").isNull());
                else if ("player_all".equals(src)) q.and(field("source_kind").in("player", "chat_msg"));
                else if ("has_room".equals(src)) q.and(field("room_code").isNotNull().and(field("room_code").ne("")));
                else q.and(field("source_kind").eq(src));
            }
            if (uid != null) q.and(field("uid").eq(uid));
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
            if (beforeId != null) q.and(field("id").lt(beforeId));
            var rows = db.rows(q.orderBy(field("id").desc()).limit(500));
            if (rows.isEmpty()) break;
            for (var r : rows) {
                beforeId = r.getLong("id");
                String st = "resolved".equals(r.getString("state")) ? "已结单" : "待处理";
                CsvExport.writeRow(out,
                        beforeId,
                        r.get("uid"),
                        r.getString("category"),
                        r.getString("title"),
                        st,
                        Objects.toString(r.getString("assignee"), "待认领"),
                        Objects.toString(r.getString("source_kind"), "manual"),
                        Objects.toString(r.getString("room_code"), ""),
                        Objects.toString(r.getString("contact"), ""),
                        Objects.toString(r.getString("description"), ""),
                        Objects.toString(r.getString("resolution"), ""),
                        r.get("created_at"),
                        r.get("last_activity_at"),
                        r.get("resolved_at"));
                exported++;
                if (exported >= 5_000) break;
            }
            if (rows.size() < 500) break;
        }
        access.auditNewTx(who, "导出客服工单", state + "/" + scope,
                "uid=" + (uid == null ? "全部" : uid) + " · 条数=" + exported);
    }
}
