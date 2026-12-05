package com.j.joker.operations;

import com.j.joker.datasource.FlexStore;
import com.j.joker.service.common.UsernameService;
import com.j.joker.utils.InfServerException;

import static org.springframework.http.HttpStatus.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.env.Environment;
import org.springframework.core.io.ClassPathResource;
import com.mybatisflex.core.query.QueryWrapper;
import com.mybatisflex.core.row.Row;
import static com.j.joker.datasource.FlexStore.field;
import static com.j.joker.datasource.FlexStore.select;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import com.j.joker.cache.CacheManager;

/**
 * 运营后台核心入口与配置控制器：
 * 负责运营登录鉴权、权限校验、审计日志写入、渠道/微信/客服/分享配置管理及玩家基础封禁操作。
 */
@RestController
public class OperationsController {
    private final Channels channels;
    private final WechatConfigStore wechatConfig;
    private final SupportConfigStore supportConfig;
    private final PlayerIdentityStore identities;
    private final UsernameService usernames;
    private final FlexStore db;
    private final Environment env;
    private final TransactionTemplate tx;

    public OperationsController(Channels channels, WechatConfigStore wechatConfig,
                                SupportConfigStore supportConfig,
                                PlayerIdentityStore identities, UsernameService usernames,
                                FlexStore db, Environment env,
                                @Qualifier("transactionManager") PlatformTransactionManager manager) {
        this.channels = channels;
        this.wechatConfig = wechatConfig;
        this.supportConfig = supportConfig;
        this.identities = identities;
        this.usernames = usernames;
        this.db = db;
        this.env = env;
        tx = new TransactionTemplate(manager);
    }

    @ModelAttribute
    void noCache(HttpServletResponse res) { res.setHeader("Cache-Control", "no-store"); }

    // JAR 内资源的构建时间固定。每次返回当前入口，避免浏览器根据旧时间沿用上版脚本。
    @GetMapping(value="/ops/index.html", produces="text/html;charset=UTF-8")
    public byte[] entryPage() throws IOException {
        return new ClassPathResource("static/ops/index.html").getContentAsByteArray();
    }

    /** 公开接口：返回大厅功能渠道开关状态。 */
    @GetMapping("/public/channels")
    public Map<String,Object> channels() { return channels.publicStatus(); }

    /** 公开接口：返回客户端可见的客服中心配置（总开关、服务时间、欢迎语与常见问答）。 */
    @GetMapping("/public/support-config")
    public Map<String, Object> publicSupportConfig() {
        return supportConfig.publicView();
    }

    /** 运营端读取在线客服完整配置（需 settings 权限）。 */
    @GetMapping("/ops/support-config")
    public Map<String, Object> readSupportConfig(HttpServletRequest req) {
        permit(req, "settings");
        return supportConfig.adminView();
    }

    /** 运营端保存在线客服与工单配置，并在同一事务内记录审计日志。 */
    @PostMapping(value = "/ops/support-config", consumes = "application/json", headers = "X-Joker-Ops=1")
    public Map<String, Object> updateSupportConfig(HttpServletRequest req, @RequestBody SupportConfigStore.UpdateRequest input) {
        String who = permit(req, "settings");
        tx.executeWithoutResult(status -> {
            var saved = supportConfig.save(input);
            String detail = "总开关=" + (saved.enabled() ? "开启" : "关闭")
                    + "，在线客服=" + (saved.onlineChatEnabled() ? "开启" : "关闭")
                    + "，工单=" + (saved.ticketEnabled() ? "开启" : "关闭");
            audit(who, "客服配置", "support", detail);
        });
        return supportConfig.adminView();
    }

    @GetMapping("/ops/wechat-config")
    public Map<String, Object> readWechatConfig(HttpServletRequest req) {
        permit(req, "settings");
        return wechatConfig.adminView();
    }

    @PostMapping(value = "/ops/wechat-config", consumes = "application/json", headers = "X-Joker-Ops=1")
    public Map<String, Object> updateWechatConfig(HttpServletRequest req, @RequestBody WechatConfigStore.UpdateRequest input) {
        String who = permit(req, "settings");
        tx.executeWithoutResult(status -> {
            var saved = wechatConfig.save(input);
            String detail = "模式=" + saved.mode()
                    + "，官方=" + (saved.officialReady() ? "已配置" : "未配置")
                    + "，第三方=" + (saved.relayReady() ? "已配置(" + saved.relayScope() + ")" : "未配置");
            audit(who, "微信登录配置", "wechatLogin", detail);
        });
        return wechatConfig.adminView();
    }

    public record ShareContent(String title, String description, String url) {}
    private static final String SHARE_TABLE = "joker_hall_share";

    @GetMapping("/public/hall-share")
    public ShareContent hallShare() {
        var row = db.one(select(SHARE_TABLE, "title", "description", "url").where(field("id").eq(1)));
        return new ShareContent(row.getString("title"), row.getString("description"), row.getString("url"));
    }

    @PostMapping(value="/ops/hall-share", consumes="application/json", headers="X-Joker-Ops=1")
    public void updateHallShare(HttpServletRequest req, @RequestBody ShareContent input) {
        String who = permit(req, "settings");
        String title = shareText(input.title(), 64);
        String description = shareText(input.description(), 256);
        String url = shareText(input.url(), 1024);
        try {
            var uri = java.net.URI.create(url);
            if (!"https".equals(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null)
                throw new IllegalArgumentException();
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(BAD_REQUEST, "请输入有效的 HTTPS 分享链接");
        }
        tx.executeWithoutResult(status -> {
            db.update(SHARE_TABLE, Row.of("title", title).set("description", description).set("url", url), field("id").eq(1));
            audit(who, "修改大厅分享", "大厅", title);
        });
    }

    private static String shareText(String raw, int limit) {
        String value = raw == null ? "" : raw.strip();
        if (value.isBlank() || value.length() > limit || value.chars().anyMatch(c -> Character.isISOControl(c) && c != '\n'))
            throw new ResponseStatusException(BAD_REQUEST, "请检查分享内容及长度");
        return value;
    }

    public record Login(String username, String password) {}
    public record Switch(Boolean enabled) {}
    public record State(Boolean banned, String reason) {}
    public record InitUsername(String username, String password, String reason) {}
    private static final Set<String> ROLES = OperatorAccounts.BUILT_INS;
    private final Map<String,ArrayDeque<Long>> failures = new HashMap<>();

    @Transactional
    @PostMapping(value="/ops/login", consumes="application/json", headers="X-Joker-Ops=1")
    public synchronized Identity login(@RequestBody Login input, HttpServletRequest request) {
        String name = input.username();
        if (name == null || !name.matches("[a-z][a-z0-9_]{2,39}")) throw new ResponseStatusException(UNAUTHORIZED);
        var accounts = ROLES.contains(name) ? List.<Map<String,Object>>of() : db.list(
                select("joker_ops_account","id","password_hash","revision","operator_key").where(field("login").eq(name)).and(field("enabled").eq(true)).forUpdate());
        if (!ROLES.contains(name) && accounts.isEmpty()) throw new ResponseStatusException(UNAUTHORIZED);
        var attempts = failures.computeIfAbsent(name, unused -> new ArrayDeque<>());
        long now = System.currentTimeMillis();
        while (!attempts.isEmpty() && attempts.getFirst() < now - 60000) attempts.removeFirst();
        if (attempts.size() >= 8) throw new ResponseStatusException(TOO_MANY_REQUESTS);
        var expected = env.getProperty("JOKER_OPS_"+name.toUpperCase(Locale.ROOT)+"_PASSWORD","");
        boolean valid = ROLES.contains(name)
                ? expected.length()>=12 && input.password()!=null && MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),input.password().getBytes(StandardCharsets.UTF_8))
                : OperatorAccounts.matches(input.password(),String.valueOf(accounts.getFirst().get("password_hash")));
        if (!valid) {
            attempts.add(now);
            throw new ResponseStatusException(UNAUTHORIZED);
        }
        failures.remove(name);
        var old = request.getSession(false);
        if (old!=null) old.invalidate();
        audit(name,"登录","后台","");
        var session=request.getSession();
        session.setMaxInactiveInterval(1800);
        session.setAttribute("joker.operator",name);
        if(!accounts.isEmpty()){
            var account = accounts.getFirst();
            String key = (String) account.get("operator_key");
            // 回退期间旧后台新建的账号缺少身份键。在已锁住并核验密码的原账号上仅分配一次。
            if (key == null) {
                key = OperatorAccounts.newOperatorKey();
                db.update("joker_ops_account",Row.of("operator_key",key),field("id").eq(account.get("id")));
            }
            session.setAttribute("joker.operatorId",account.get("id"));
            session.setAttribute("joker.revision",account.get("revision"));
            session.setAttribute("joker.operatorKey",key);
        }
        return identity(request);
    }

    record Identity(String role, String username, String title, Set<String> permissions, String operatorKey) {}
    private Identity identity(HttpServletRequest req) {
        HttpSession session=req.getSession(false);
        String name=session==null ? null : (String)session.getAttribute("joker.operator");
        if(name==null) throw new ResponseStatusException(UNAUTHORIZED);
        if(ROLES.contains(name)) return switch(name) {
            case "admin" -> new Identity(name,name,"管理员",OperatorAccounts.MODULES,"builtin:" + name);
            case "support" -> new Identity(name,name,"客服",Set.of("players","rooms","tickets","clubs","promotion"),"builtin:" + name);
            default -> new Identity(name,name,"财务",Set.of("ledger","orders","financeWrite"),"builtin:" + name);
        };
        if (!(session.getAttribute("joker.operatorKey") instanceof String key)) throw new ResponseStatusException(UNAUTHORIZED);
        var query=select("joker_ops_account","joker_ops_role.title","joker_ops_role.permissions")
                .innerJoin("joker_ops_role").on(field("joker_ops_role.id").eq(field("joker_ops_account.role_id")))
                .where(field("joker_ops_account.id").eq(session.getAttribute("joker.operatorId")))
                .and(field("operator_key").eq(key))
                .and(field("login").eq(name)).and(field("revision").eq(session.getAttribute("joker.revision")))
                .and(field("enabled").eq(true));
        var accounts=db.list(query);
        if(accounts.isEmpty()) throw new ResponseStatusException(UNAUTHORIZED);
        var account=accounts.getFirst();
        var granted=Arrays.stream(account.get("permissions").toString().split(","))
                .filter(s -> !s.isBlank()).collect(java.util.stream.Collectors.toUnmodifiableSet());
        return new Identity("custom",name,(String)account.get("title"),granted,
                "ops:" + key);
    }

    String permit(HttpServletRequest req,String module) {
        var user=identity(req);
        if(!user.permissions().contains(module)) throw new ResponseStatusException(FORBIDDEN);
        return user.username();
    }

    @PostMapping(value="/ops/logout",headers="X-Joker-Ops=1")
    public void logout(HttpServletRequest req) {
        var session=req.getSession(false);
        if (session!=null) session.invalidate();
    }

    @GetMapping("/ops/session")
    public Identity session(HttpServletRequest req) { return identity(req); }

    void audit(String who,String action,String subject,String detail) {
        db.insert("joker_ops_audit",Row.of("operator_name",who).set("action",action).set("subject",subject).set("detail",detail));
    }

    @PostMapping(value="/ops/channels/{name}",consumes="application/json",headers="X-Joker-Ops=1")
    public Map<String,Boolean> change(HttpServletRequest req,@PathVariable String name,@RequestBody Switch value) {
        String who=permit(req,"settings");
        if (!Set.of("wechatLogin","recharge").contains(name) || value.enabled()==null) throw new ResponseStatusException(BAD_REQUEST);
        tx.executeWithoutResult(s -> {
            if(db.list(select("joker_channel","enabled").where(field("name").eq(name)).forUpdate()).isEmpty())
                throw new ResponseStatusException(NOT_FOUND);
            db.update("joker_channel",Row.of("enabled",value.enabled()),field("name").eq(name));
            audit(who,"渠道设置",name,value.enabled()?"开启":"关闭");
        });
        return channels.current();
    }

    @GetMapping("/ops/players")
    public List<Map<String,Object>> players(HttpServletRequest req,@RequestParam String key) {
        permit(req,"players");
        if (key.isBlank() || key.length()>64) throw new ResponseStatusException(BAD_REQUEST);
        var matches=field("t_username_credential.username").eq(key).or(field("t_user.account").eq(key));
        if(key.matches("[0-9]{1,18}")) matches=matches.or(field("t_user.userid").eq(Long.parseLong(key)));
        var rows = db.list(select("t_user","t_user.userid","nick_name","state","last_login","t_user.wechat","t_username_credential.username")
                .leftJoin("t_username_credential").on(field("t_username_credential.user_id").eq(field("t_user.userid")))
                .where(matches).orderBy(field("t_user.userid").asc()).limit(50));
        // 批量查微信绑定表，避免逐行 N+1 查询
        List<Long> uids = new ArrayList<>(rows.size());
        for (var row : rows) {
            if (row.get("userid") instanceof Number n) uids.add(n.longValue());
        }
        Set<Long> boundUids = new HashSet<>();
        if (!uids.isEmpty()) {
            for (var bindRow : db.rows(select("joker_wechat_account", "uid").where(field("uid").in(uids)))) {
                Long bUid = bindRow.getLong("uid");
                if (bUid != null) boundUids.add(bUid);
            }
        }
        for (var row : rows) {
            Object rawUid = row.get("userid");
            Object legacyWechat = row.remove("wechat");
            boolean bound = (rawUid instanceof Number n && boundUids.contains(n.longValue()))
                    || (legacyWechat instanceof String s && !s.isBlank());
            row.put("wechat_bound", bound ? "已绑定" : "未绑定");
        }
        return rows;
    }

    @PostMapping(value = "/ops/players/{uid}/init-username", headers = "X-Joker-Ops=1", consumes = "application/json")
    public Map<String, Object> initPlayerUsername(HttpServletRequest req, @PathVariable long uid, @RequestBody InitUsername input) {
        String who = permit(req, "settings");
        String reason = input == null || input.reason() == null ? "" : input.reason().trim();
        if (reason.isBlank() || reason.length() > 200) {
            throw new ResponseStatusException(BAD_REQUEST, "请填写操作原因");
        }
        try {
            var created = tx.execute(s -> {
                var result = usernames.setupForExistingPlayer(uid, input.username(), input.password(), true);
                audit(who, "初始化用户名", String.valueOf(uid), result.username() + " · " + reason);
                return result;
            });
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("uid", uid);
            out.put("username", created.username());
            if (created.initialPassword() != null) out.put("initialPassword", created.initialPassword());
            out.put("recoveryCode", created.recoveryCode());
            return out;
        } catch (InfServerException ex) {
            throw new ResponseStatusException(BAD_REQUEST, ex.getErrorMsg());
        }
    }

    @PostMapping(value="/ops/players/{uid}/state",headers="X-Joker-Ops=1",consumes="application/json")
    public void state(HttpServletRequest req,@PathVariable long uid,@RequestBody State input) {
        String who=permit(req,"settings");
        if (input.banned()==null || input.reason()==null || input.reason().isBlank() || input.reason().length()>200) throw new ResponseStatusException(BAD_REQUEST);
        tx.executeWithoutResult(s -> {
            if (db.list(select("t_user","userid").where(field("userid").eq(uid)).forUpdate()).isEmpty()) throw new ResponseStatusException(NOT_FOUND);
            db.update("t_user",Row.of("state",input.banned()?"0":"1"),field("userid").eq(uid));
            if (input.banned()) {
                var cache=CacheManager.getCache();
                try { cache.del("TOKEN_"+uid); } finally { CacheManager.releaseCache(cache); }
            }
            audit(who,input.banned()?"封禁":"解封",String.valueOf(uid),input.reason());
        });
    }

    @GetMapping("/ops/ledger")
    public List<Map<String,Object>> ledger(HttpServletRequest req,@RequestParam String kind,@RequestParam String key) {
        permit(req,"ledger");
        String trimmed = key.strip();
        if (trimmed.isEmpty() || trimmed.length()>100) throw new ResponseStatusException(BAD_REQUEST);
        Long id=trimmed.matches("[1-9][0-9]{0,17}") ? Long.parseLong(trimmed) : null;
        if (id == null && Set.of("gifts","club").contains(kind)) return List.of();
        var query=switch(kind) {
            case "payments" -> {
                var cond = field("order_no").eq(trimmed);
                if (id != null) cond = cond.or(field("player_id").eq(id));
                yield select("ims_tporders","order_no","player_id","price","ordersstatus","create_at")
                        .where(cond).orderBy(field("orderid").desc());
            }
            case "chips" -> {
                var cond = field("request_id").eq(trimmed);
                if (id != null) cond = cond.or(field("uid").eq(id));
                yield select("joker_chip_purchase","request_id","uid","wanted","accepted","money_after","chips_after")
                        .where(cond).orderBy(field("activity").desc());
            }
            case "roomOwnerRebates" -> {
                var cond = field("request_id").eq(trimmed);
                if (id != null) cond = cond.or(field("rebate_owner").eq(id)).or(field("uid").eq(id));
                yield select("joker_chip_purchase","request_id","uid","rebate_activity","rebate_owner","fee_gold","rebate_rate","rebate_gold","rebate_time")
                        .where(field("accepted").eq(1)).and(field("rebate_gold").gt(0))
                        .and(cond)
                        .orderBy(field("rebate_time").desc(),field("uid").asc(),field("request_id").asc());
            }
            case "gifts" -> select("t_gift_room_card","id","user_id","to_user_id","type","roomcard_num","remark","create_time")
                    .where(field("user_id").eq(id).or(field("to_user_id").eq(id))).orderBy(field("id").desc());
            case "redemptions" -> {
                var cond = field("exchange_code").eq(trimmed);
                if (id != null) cond = cond.or(field("user_id").eq(id));
                yield select("t_exchange_history","id","user_id","goods_id","goods_name","exchange_code","status","fulfilled_by","time","fulfilled_at")
                        .where(cond).orderBy(field("id").desc());
            }
            case "club" -> select("joker_douniu_club_bill","activity_id","round_index","club_id","fee_total","created_at")
                    .where(field("activity_id").eq(id).or(field("club_id").eq(id))).orderBy(field("created_at").desc());
            default -> throw new ResponseStatusException(BAD_REQUEST);
        };
        return db.list(query.limit(100));
    }

    @GetMapping("/ops/audit")
    public List<Map<String,Object>> audit(HttpServletRequest req) {
        permit(req,"audit");
        return db.list(select("joker_ops_audit","operator_name","action","subject","detail","created_at").orderBy(field("id").desc()).limit(100));
    }
}
