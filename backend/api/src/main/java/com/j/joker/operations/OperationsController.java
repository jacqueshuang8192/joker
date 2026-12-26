package com.j.joker.operations;

import com.j.joker.cache.CacheManager;
import com.j.joker.constants.Constants;
import com.j.joker.datasource.FlexStore;
import com.j.joker.service.common.UsernameService;
import com.j.joker.utils.InfServerException;
import com.mybatisflex.core.query.QueryWrapper;
import com.mybatisflex.core.row.Row;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.env.Environment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import redis.clients.jedis.JedisPool;

import static com.j.joker.datasource.FlexStore.field;
import static com.j.joker.datasource.FlexStore.select;
import static org.springframework.http.HttpStatus.*;

/**
 * 运营后台核心入口与玩家账号处置控制器：
 * 负责运营登录鉴权、权限校验、审计日志写入、渠道/微信/客服/分享配置管理，以及玩家检索、封禁、初始化用户名、重置密码/恢复码、解绑微信与强制下线。
 */
@RestController
public class OperationsController {
    /** 活跃房间路由统一编码为 `<level>_<tid>_<activityId>`（三个 32 位正整数）。 */
    private static final Pattern GAME_ROUTE_PATTERN = Pattern.compile("^([1-9]\\d*)_([1-9]\\d*)_([1-9]\\d*)$");
    private static final String COMPARE_AND_HDEL_LUA = """
            if redis.call('HGET', KEYS[1], ARGV[1]) == ARGV[2] then
                return redis.call('HDEL', KEYS[1], ARGV[1])
            end
            return 0
            """;

    private final Channels channels;
    private final WechatConfigStore wechatConfig;
    private final SupportConfigStore supportConfig;
    private final PlayerIdentityStore identities;
    private final UsernameService usernames;
    private final FlexStore db;
    private final Environment env;
    private final TransactionTemplate tx;
    private final TransactionTemplate auditTx;
    private final org.springframework.beans.factory.ObjectProvider<OperatorAccounts> operatorAccounts;
    @Autowired(required = false)
    private JedisPool jedisPool;
    @Autowired(required = false)
    private com.j.joker.mapper.RiskRadarMapper riskRadarMapper;

    public OperationsController(Channels channels, WechatConfigStore wechatConfig,
                                SupportConfigStore supportConfig,
                                PlayerIdentityStore identities, UsernameService usernames,
                                FlexStore db, Environment env,
                                @Qualifier("transactionManager") PlatformTransactionManager manager,
                                org.springframework.beans.factory.ObjectProvider<OperatorAccounts> operatorAccounts) {
        this.channels = channels;
        this.wechatConfig = wechatConfig;
        this.supportConfig = supportConfig;
        this.identities = identities;
        this.usernames = usernames;
        this.db = db;
        this.env = env;
        this.operatorAccounts = operatorAccounts;
        tx = new TransactionTemplate(manager);
        auditTx = new TransactionTemplate(manager);
        auditTx.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        auditTx.setReadOnly(false);
    }

    @ModelAttribute
    void noCache(HttpServletResponse res) { res.setHeader("Cache-Control", "no-store"); }

    // 访问 /ops 无尾斜杠时重定向至相对目录 ops/，确保前端相对路径 fetch("session") 与下载链接解析一致。
    @GetMapping("/ops")
    public org.springframework.http.ResponseEntity<Void> redirectOpsRoot() {
        return org.springframework.http.ResponseEntity.status(FOUND)
                .header("Cache-Control", "no-store")
                .location(java.net.URI.create("ops/"))
                .build();
    }

    // JAR 内资源的构建时间固定。/ops/ 与 /ops/index.html 均动态返回当前入口并强制 no-store，避免浏览器沿用旧版脚本。
    @GetMapping(value={"/ops/", "/ops/index.html"}, produces="text/html;charset=UTF-8")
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
    public record ChangeOwnPassword(String oldPassword, String newPassword) {}
    public record Switch(Boolean enabled) {}
    public record State(Boolean banned, String reason) {}
    public record InitUsername(String username, String password, String reason) {}
    public record ResetCredentials(String password, String reason) {}
    public record ReasonInput(String reason) {}

    private static final Set<String> ROLES = OperatorAccounts.BUILT_INS;
    private static final int MAX_FAILURE_BUCKETS = 4096;
    private static final int MAX_ACCOUNT_FAILURES_PER_MIN = 8;
    private static final int MAX_IP_FAILURES_PER_MIN = 32;
    /** 按「登录账号 + 来源地址」及来源 IP 双维度隔离的失败频控窗口，带节流清理与饱和熔断。 */
    private final Map<String, ArrayDeque<Long>> failures = new ConcurrentHashMap<>();
    private final java.util.concurrent.atomic.AtomicLong lastFailureSweepMs = new java.util.concurrent.atomic.AtomicLong(0L);

    static String throttleKey(String name, HttpServletRequest request) {
        String ip = request == null || request.getRemoteAddr() == null ? "unknown" : request.getRemoteAddr();
        return name + "@" + ip;
    }

    static String ipThrottleKey(HttpServletRequest request) {
        String ip = request == null || request.getRemoteAddr() == null ? "unknown" : request.getRemoteAddr();
        return "ip@" + ip;
    }

    private void sweepFailuresIfDue(long now) {
        if (failures.size() <= 2048) return;
        long prev = lastFailureSweepMs.get();
        if (now - prev < 10_000L || !lastFailureSweepMs.compareAndSet(prev, now)) return;
        long cutoff = now - 60_000L;
        failures.entrySet().removeIf(entry -> {
            ArrayDeque<Long> q = entry.getValue();
            synchronized (q) {
                while (!q.isEmpty() && q.getFirst() < cutoff) q.removeFirst();
                return q.isEmpty();
            }
        });
    }

    private void checkBucketLimit(String bucket, int limit, long now) {
        ArrayDeque<Long> attempts = failures.get(bucket);
        if (attempts == null) {
            if (failures.size() >= MAX_FAILURE_BUCKETS) throw new ResponseStatusException(TOO_MANY_REQUESTS);
            return;
        }
        synchronized (attempts) {
            while (!attempts.isEmpty() && attempts.getFirst() < now - 60_000L) attempts.removeFirst();
            if (attempts.size() >= limit) throw new ResponseStatusException(TOO_MANY_REQUESTS);
        }
    }

    private void checkLoginWindow(String bucket, String ipBucket, long now) {
        sweepFailuresIfDue(now);
        checkBucketLimit(ipBucket, MAX_IP_FAILURES_PER_MIN, now);
        checkBucketLimit(bucket, MAX_ACCOUNT_FAILURES_PER_MIN, now);
    }

    private void recordLoginFailure(String bucket, String ipBucket, long now) {
        for (String key : List.of(ipBucket, bucket)) {
            if (!failures.containsKey(key) && failures.size() >= MAX_FAILURE_BUCKETS) continue;
            ArrayDeque<Long> attempts = failures.computeIfAbsent(key, unused -> new ArrayDeque<>());
            synchronized (attempts) {
                attempts.addLast(now);
            }
        }
    }

    @Transactional
    @PostMapping(value="/ops/login", consumes="application/json", headers="X-Joker-Ops=1")
    public Identity login(@RequestBody Login input, HttpServletRequest request) {
        String name = input == null ? null : input.username();
        if (name == null || !name.matches("[a-z][a-z0-9_]{2,39}")) throw new ResponseStatusException(UNAUTHORIZED);
        long now = System.currentTimeMillis();
        String bucket = throttleKey(name, request);
        String ipBucket = ipThrottleKey(request);
        checkLoginWindow(bucket, ipBucket, now);
        var accounts = ROLES.contains(name) ? List.<Map<String,Object>>of() : db.list(
                select("joker_ops_account","id","password_hash","revision","operator_key")
                        .where(field("login").eq(name)).and(field("enabled").eq(true)));
        var expected = env.getProperty("JOKER_OPS_"+name.toUpperCase(Locale.ROOT)+"_PASSWORD","");
        boolean valid;
        if (ROLES.contains(name)) {
            valid = expected.length()>=12 && input.password()!=null
                    && MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), input.password().getBytes(StandardCharsets.UTF_8));
            if (!valid) {
                // 内置账号失败时执行等开销伪校验，拉平响应时延防止账号类型探测
                OperatorAccounts.matches(input.password() == null ? "" : input.password(), OperatorAccounts.DUMMY_HASH);
            }
        } else {
            String encodedHash = accounts.isEmpty()
                    ? OperatorAccounts.DUMMY_HASH
                    : String.valueOf(accounts.getFirst().get("password_hash"));
            valid = OperatorAccounts.matches(input.password(), encodedHash) && !accounts.isEmpty();
        }
        if (!valid) {
            recordLoginFailure(bucket, ipBucket, now);
            throw new ResponseStatusException(UNAUTHORIZED);
        }
        failures.remove(bucket);
        var old = request.getSession(false);
        Object preservedAgencyId = old == null ? null : old.getAttribute("joker.agencyId");
        Object preservedAgencyTag = old == null ? null : old.getAttribute("joker.agencyTag");
        if (old!=null) old.invalidate();
        audit(name,"登录","后台","");
        var session=request.getSession();
        session.setMaxInactiveInterval(1800);
        if (preservedAgencyId != null && preservedAgencyTag != null) {
            session.setAttribute("joker.agencyId", preservedAgencyId);
            session.setAttribute("joker.agencyTag", preservedAgencyTag);
        }
        session.setAttribute("joker.operator",name);
        if(!accounts.isEmpty()){
            var account = accounts.getFirst();
            String key = (String) account.get("operator_key");
            // 回退期间旧后台新建的账号缺少身份键。核验密码通过后再按需锁定并补齐一次。
            if (key == null) {
                var locked = db.rows(select("joker_ops_account", "id", "operator_key")
                        .where(field("id").eq(account.get("id"))).forUpdate());
                if (locked.isEmpty()) throw new ResponseStatusException(UNAUTHORIZED);
                key = locked.getFirst().getString("operator_key");
                if (key == null) {
                    key = OperatorAccounts.newOperatorKey();
                    db.update("joker_ops_account",Row.of("operator_key",key),field("id").eq(account.get("id")));
                }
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

    boolean hasPermission(HttpServletRequest req, String module) {
        return identity(req).permissions().contains(module);
    }

    String permit(HttpServletRequest req,String module) {
        var user=identity(req);
        if(!user.permissions().contains(module)) throw new ResponseStatusException(FORBIDDEN);
        return user.username();
    }

    String permitAny(HttpServletRequest req, String... modules) {
        var user = identity(req);
        for (String module : modules) {
            if (user.permissions().contains(module)) return user.username();
        }
        throw new ResponseStatusException(FORBIDDEN);
    }

    @PostMapping(value="/ops/logout",headers="X-Joker-Ops=1")
    public void logout(HttpServletRequest req) {
        var session=req.getSession(false);
        if (session == null) return;
        if (session.getAttribute("joker.agencyId") != null) {
            session.removeAttribute("joker.operator");
            session.removeAttribute("joker.operatorId");
            session.removeAttribute("joker.revision");
            session.removeAttribute("joker.operatorKey");
        } else {
            session.invalidate();
        }
    }

    /** 运营人员自助修改登录密码（仅适用于数据库自建运营账号）。 */
    @PostMapping(value = "/ops/password", headers = "X-Joker-Ops=1", consumes = "application/json")
    public void changeOwnPassword(HttpServletRequest req, @RequestBody ChangeOwnPassword input) {
        if (input == null) throw new ResponseStatusException(BAD_REQUEST, "请填写原密码与新密码");
        OperatorAccounts svc = operatorAccounts.getIfAvailable();
        if (svc == null) throw new ResponseStatusException(SERVICE_UNAVAILABLE);
        svc.changeOwnPassword(req, input.oldPassword(), input.newPassword());
    }

    @GetMapping("/ops/session")
    public Identity session(HttpServletRequest req) { return identity(req); }

    void audit(String who,String action,String subject,String detail) {
        db.insert("joker_ops_audit",Row.of("operator_name",who).set("action",action).set("subject",subject).set("detail",detail));
    }

    /** 独立读写事务记录审计日志，适用于导出等非读写事务端点，避免在只读事务中触发 MySQL 1792 错误。 */
    void auditNewTx(String who, String action, String subject, String detail) {
        auditTx.executeWithoutResult(status -> audit(who, action, subject, detail));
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
    public List<Map<String,Object>> players(HttpServletRequest req,
                                            @RequestParam(defaultValue="") String key,
                                            @RequestParam(defaultValue="") String ip,
                                            @RequestParam(defaultValue="all") String status) {
        permit(req,"players");
        String trimmed = key == null ? "" : key.strip();
        String trimmedIp = ip == null ? "" : ip.strip();
        if (trimmed.length() > 64 || !Set.of("all", "normal", "banned", "agent").contains(status)) {
            throw new ResponseStatusException(BAD_REQUEST);
        }
        if (trimmed.isEmpty() && trimmedIp.isEmpty() && "all".equals(status)) {
            throw new ResponseStatusException(BAD_REQUEST);
        }
        List<Map<String, Object>> rows;
        if (!trimmedIp.isEmpty()) {
            if (!RiskRadarController.isValidIpFilter(trimmedIp) || riskRadarMapper == null) {
                throw new ResponseStatusException(BAD_REQUEST, "客户端 IP 格式无效");
            }
            Long numericKey = trimmed.matches("[0-9]{1,18}") ? Long.valueOf(trimmed) : null;
            String likeKey = trimmed.isEmpty() ? "" : SupportText.escapeLike(trimmed);
            rows = riskRadarMapper.findMembersByIp(trimmedIp, status, null, trimmed, likeKey, numericKey, 0, 50);
        } else {
            var q = select("t_user","t_user.userid","nick_name","state","t_user.agent_id","t_user.create_date","last_login","t_user.phone","t_user.wechat","t_username_credential.username")
                    .leftJoin("t_username_credential").on(field("t_username_credential.user_id").eq(field("t_user.userid")));
            if (!trimmed.isEmpty()) {
                String escaped = SupportText.escapeLike(trimmed);
                var matches=field("t_username_credential.username").eq(trimmed)
                        .or(field("t_user.account").eq(trimmed))
                        .or(field("t_user.phone").eq(trimmed))
                        .or(field("t_user.nick_name").like(escaped));
                if(trimmed.matches("[0-9]{1,18}")) matches=matches.or(field("t_user.userid").eq(Long.parseLong(trimmed)));
                q.where(matches);
            }
            if ("banned".equals(status)) q.and(field("t_user.state").eq("0"));
            else if ("normal".equals(status)) q.and(field("t_user.state").eq("1"));
            else if ("agent".equals(status)) {
                Set<Long> agentUids = new LinkedHashSet<>();
                for (var r : db.rows(select("ims_tpuser", "userid")
                        .where(field("typeid").eq(0)).and(field("id").gt(1)).and(field("userid").gt(0)))) {
                    Long uid = r.getLong("userid");
                    if (uid != null && uid > 0) agentUids.add(uid);
                }
                if (agentUids.isEmpty()) return List.of();
                q.and(field("t_user.userid").in(agentUids));
            }
            rows = db.list(q.orderBy(field("t_user.userid").asc()).limit(50));
        }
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
            Object rawPhone = row.remove("phone");
            boolean bound = (rawUid instanceof Number n && boundUids.contains(n.longValue()))
                    || (legacyWechat instanceof String s && !s.isBlank());
            row.put("phone_bound", PlayerServiceProfile.maskPhone(rawPhone == null ? null : rawPhone.toString()));
            row.put("wechat_bound", bound ? "已绑定" : "未绑定");
        }
        return rows;
    }

    private static String requireReason(String rawReason) {
        String reason = rawReason == null ? "" : rawReason.trim();
        if (reason.isBlank() || reason.length() > 200) {
            throw new ResponseStatusException(BAD_REQUEST, "请填写 1 至 200 字的操作原因");
        }
        return reason;
    }

    /**
     * 判定玩家 USER_GAME_STATUS 房间路由是否为应当清理的僵死残留路由：
     * - 非 `<正整数>_<正整数>_<正整数>`（或超出 32 位正整数）的脏值一律视为残留；
     * - 若关联了 t_activity 记录：仅当 status == "2"（已结束）时视为残留，status 为 0（候局）或 1（牌局进行中）均保留；
     * - 若 t_activity 无对应记录：仅牛牛（level=302，强制要求活动表存在）视为残留，其他原生场次保留以防误删金币场实时路由。
     */
    public static boolean isStaleGameRoute(String rawRoute, String activityStatusOrNull) {
        int[] parsed = parseGameRoute(rawRoute);
        if (parsed == null) return true;
        int level = parsed[0];
        if (activityStatusOrNull != null) {
            return "2".equals(activityStatusOrNull.strip());
        }
        return level == 302;
    }

    static int[] parseGameRoute(String rawRoute) {
        if (rawRoute == null) return null;
        String trimmed = rawRoute.strip();
        Matcher m = GAME_ROUTE_PATTERN.matcher(trimmed);
        if (!m.matches()) return null;
        try {
            int level = Integer.parseInt(m.group(1));
            int tid = Integer.parseInt(m.group(2));
            int activityId = Integer.parseInt(m.group(3));
            return (level > 0 && tid > 0 && activityId > 0) ? new int[]{level, tid, activityId} : null;
        } catch (NumberFormatException overflow) {
            return null;
        }
    }

    private boolean compareAndClearGameRoute(com.j.joker.cache.ICache cache, String uidKey, String expectedRoute) {
        if (jedisPool != null) {
            try (var jedis = jedisPool.getResource()) {
                Object res = jedis.eval(COMPARE_AND_HDEL_LUA,
                        List.of(Constants.USER_GAME_STATUS),
                        List.of(uidKey, expectedRoute));
                return res instanceof Number n && n.longValue() > 0;
            }
        }
        if (expectedRoute.equals(cache.hget(Constants.USER_GAME_STATUS, uidKey))) {
            return cache.hdel(Constants.USER_GAME_STATUS, uidKey);
        }
        return false;
    }

    /** 清理玩家大厅登录令牌，并在其房间路由指向已结束/不存在的残留活动时原子比对并清理僵死路由。 */
    private Map<String, Object> revokeSessionAndStaleRoute(long uid) {
        boolean tokenRemoved = false;
        boolean staleRouteCleared = false;
        String activeRoute = null;
        String uidKey = Long.toString(uid);
        var cache = CacheManager.getCache();
        try {
            Long deleted = cache.del("TOKEN_" + uid);
            tokenRemoved = deleted != null && deleted > 0;
            String route = cache.hget(Constants.USER_GAME_STATUS, uidKey);
            if (route != null && !route.isBlank()) {
                int[] parsed = parseGameRoute(route);
                String activityStatus = null;
                if (parsed != null) {
                    var acts = db.rows(select("t_activity", "status").where(field("activity_id").eq(parsed[2])));
                    if (!acts.isEmpty()) {
                        Object st = acts.getFirst().get("status");
                        activityStatus = st == null ? "" : String.valueOf(st);
                    }
                }
                if (isStaleGameRoute(route, activityStatus)) {
                    staleRouteCleared = compareAndClearGameRoute(cache, uidKey, route);
                } else {
                    activeRoute = route.strip();
                }
            }
        } finally {
            CacheManager.releaseCache(cache);
        }
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("uid", uid);
        info.put("tokenRevoked", tokenRemoved);
        info.put("staleRouteCleared", staleRouteCleared);
        if (activeRoute != null) info.put("activeRoomRoute", activeRoute);
        return info;
    }

    @PostMapping(value = "/ops/players/{uid}/init-username", headers = "X-Joker-Ops=1", consumes = "application/json")
    public Map<String, Object> initPlayerUsername(HttpServletRequest req, @PathVariable long uid, @RequestBody InitUsername input) {
        String who = permitAny(req, "players", "settings");
        if (input == null) throw new ResponseStatusException(BAD_REQUEST, "请求体不能为空");
        String reason = requireReason(input.reason());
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

    /** 客服账号申诉：为玩家重置登录密码并签发新的一次性恢复码（若尚无用户名则自动初始化）。 */
    @PostMapping(value = "/ops/players/{uid}/reset-credentials", headers = "X-Joker-Ops=1", consumes = "application/json")
    public Map<String, Object> resetPlayerCredentials(HttpServletRequest req, @PathVariable long uid, @RequestBody ResetCredentials input) {
        String who = permitAny(req, "players", "settings");
        if (input == null) throw new ResponseStatusException(BAD_REQUEST, "请求体不能为空");
        String reason = requireReason(input.reason());
        try {
            var reset = tx.execute(s -> {
                var result = usernames.resetByOperator(uid, input == null ? null : input.password());
                audit(who, "重置密码与恢复码", String.valueOf(uid), result.username() + " · " + reason);
                return result;
            });
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("uid", uid);
            out.put("username", reset.username());
            if (reset.initialPassword() != null) out.put("initialPassword", reset.initialPassword());
            out.put("recoveryCode", reset.recoveryCode());
            return out;
        } catch (InfServerException ex) {
            throw new ResponseStatusException(BAD_REQUEST, ex.getErrorMsg());
        }
    }

    /** 客服账号申诉：解除玩家微信绑定并撤销旧登录态，支持换绑新微信。 */
    @PostMapping(value = "/ops/players/{uid}/unbind-wechat", headers = "X-Joker-Ops=1", consumes = "application/json")
    public Map<String, Object> unbindPlayerWechat(HttpServletRequest req, @PathVariable long uid, @RequestBody ReasonInput input) {
        String who = permitAny(req, "players", "settings");
        if (input == null) throw new ResponseStatusException(BAD_REQUEST, "请求体不能为空");
        String reason = requireReason(input.reason());
        return tx.execute(s -> {
            var userRows = db.rows(select("t_user", "userid", "phone").where(field("userid").eq(uid)).forUpdate());
            if (userRows.isEmpty()) throw new ResponseStatusException(NOT_FOUND, "玩家不存在");
            boolean unbound = identities.unbindWechat(uid);
            if (!unbound) {
                throw new ResponseStatusException(CONFLICT, "该玩家当前未绑定微信");
            }
            com.j.joker.utils.TxSync.afterCommit(() -> revokeSessionAndStaleRoute(uid));
            audit(who, "解绑玩家微信", String.valueOf(uid), reason);
            String username = usernames.findUsernameByUserId(uid);
            String phone = userRows.getFirst().getString("phone");
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("uid", uid);
            out.put("unbound", true);
            if ((username == null || username.isBlank()) && (phone == null || phone.isBlank())) {
                out.put("warning", "该玩家尚未设置用户名或绑定手机号，建议同时为其初始化用户名以便登录大厅。");
            }
            return out;
        });
    }

    /** 客服处置：强制踢玩家下线并清理残留僵死房间路由（不影响进行中的活跃牌局重连路由）。 */
    @PostMapping(value = "/ops/players/{uid}/kick", headers = "X-Joker-Ops=1", consumes = "application/json")
    public Map<String, Object> kickPlayer(HttpServletRequest req, @PathVariable long uid, @RequestBody ReasonInput input) {
        String who = permitAny(req, "players", "settings");
        if (input == null) throw new ResponseStatusException(BAD_REQUEST, "请求体不能为空");
        String reason = requireReason(input.reason());
        return tx.execute(s -> {
            if (db.rows(select("t_user", "userid").where(field("userid").eq(uid))).isEmpty()) {
                throw new ResponseStatusException(NOT_FOUND, "玩家不存在");
            }
            Map<String, Object> info = revokeSessionAndStaleRoute(uid);
            audit(who, "强制玩家下线", String.valueOf(uid), reason);
            return info;
        });
    }

    @PostMapping(value="/ops/players/{uid}/state",headers="X-Joker-Ops=1",consumes="application/json")
    public void state(HttpServletRequest req,@PathVariable long uid,@RequestBody State input) {
        String who = permitAny(req, "players", "settings");
        if (input == null || input.banned() == null) throw new ResponseStatusException(BAD_REQUEST);
        String reason = requireReason(input.reason());
        tx.executeWithoutResult(s -> {
            if (db.list(select("t_user","userid").where(field("userid").eq(uid)).forUpdate()).isEmpty()) throw new ResponseStatusException(NOT_FOUND);
            db.update("t_user",Row.of("state",input.banned()?"0":"1"),field("userid").eq(uid));
            com.j.joker.utils.TxSync.afterCommit(() -> {
                if (input.banned()) {
                    revokeSessionAndStaleRoute(uid);
                }
                com.j.joker.cache.ICache postCache = null;
                try {
                    postCache = com.j.joker.cache.CacheManager.getCache();
                    postCache.hdel("PLAYER_" + uid, "status");
                } catch (Exception ignored) {
                } finally {
                    if (postCache != null) com.j.joker.cache.CacheManager.releaseCache(postCache);
                }
            });
            audit(who,input.banned()?"封禁":"解封",String.valueOf(uid),reason);
        });
    }

    @GetMapping("/ops/ledger")
    public List<Map<String,Object>> ledger(HttpServletRequest req,@RequestParam String kind,@RequestParam String key) {
        permit(req,"ledger");
        return queryLedgerRows(kind, key, 100);
    }

    /** 财务台账按单查询结果导出 CSV（最多 2000 条）。 */
    @GetMapping("/ops/ledger.csv")
    public void exportLedgerCsv(HttpServletRequest req, jakarta.servlet.http.HttpServletResponse res,
                                @RequestParam String kind, @RequestParam String key) throws java.io.IOException {
        String who = permit(req, "ledger");
        List<Map<String, Object>> rows = queryLedgerRows(kind, key, 2000);
        audit(who, "导出账务流水查询", kind, "检索词：" + key.strip() + "，共 " + rows.size() + " 条");
        var out = CsvExport.begin(res, "ledger-" + kind + ".csv");
        if (rows.isEmpty()) {
            CsvExport.writeRow(out, "账务类型", "检索关键字", "结果说明");
            CsvExport.writeRow(out, kind, key.strip(), "无匹配记录");
            return;
        }
        List<String> cols = new ArrayList<>(rows.getFirst().keySet());
        CsvExport.writeRow(out, cols.toArray());
        for (var row : rows) {
            Object[] cells = new Object[cols.size()];
            for (int i = 0; i < cols.size(); i++) {
                cells[i] = row.get(cols.get(i));
            }
            CsvExport.writeRow(out, cells);
        }
    }

    private List<Map<String,Object>> queryLedgerRows(String kind, String key, int maxLimit) {
        String trimmed = key.strip();
        if (trimmed.isEmpty() || trimmed.length()>100) throw new ResponseStatusException(BAD_REQUEST);
        Long id=trimmed.matches("[1-9][0-9]{0,17}") ? Long.parseLong(trimmed) : null;
        if (id == null && Set.of("gifts","club","vault").contains(kind)) return List.of();
        if ("chipRedemptions".equals(kind)) {
            if (id != null) {
                var byUid = db.list(select("joker_chip_redemption","request_id","uid","wanted","redeemed_chips","gold_credited","accepted","chips_after","money_after","created_at")
                        .where(field("uid").eq(id)).orderBy(field("created_at").desc()).limit(maxLimit));
                if (!byUid.isEmpty()) return byUid;
            }
            return db.list(select("joker_chip_redemption","request_id","uid","wanted","redeemed_chips","gold_credited","accepted","chips_after","money_after","created_at")
                    .where(field("request_id").eq(trimmed)).orderBy(field("created_at").desc()).limit(maxLimit));
        }
        if ("douniuSettlements".equals(kind)) {
            return queryDouniuSettlements(trimmed, id, maxLimit);
        }
        var query=switch(kind) {
            case "payments" -> {
                var cond = field("order_no").eq(trimmed);
                if (id != null) cond = cond.or(field("player_id").eq(id)).or(field("orderid").eq(id));
                yield select("ims_tporders","orderid","order_no","player_id","price","ordersstatus","joker_channel","create_at","callback_time")
                        .where(cond).orderBy(field("orderid").desc());
            }
            case "chips" -> {
                var cond = field("request_id").eq(trimmed);
                if (id != null) cond = cond.or(field("uid").eq(id));
                yield select("joker_chip_purchase","request_id","uid","wanted","accepted","money_after","chips_after")
                        .where(cond).orderBy(field("activity").desc());
            }
            case "vault" -> select("repository_access_record","id","player_id","type","gold_count","create_time")
                    .where(field("player_id").eq(id)).orderBy(field("id").desc());
            case "hundredOrders" -> {
                var cond = field("joker_hundred_order.request_id").eq(trimmed)
                        .or(field("joker_hundred_order.round_id").eq(trimmed));
                if (id != null && id <= Integer.MAX_VALUE) {
                    cond = cond.or(field("joker_hundred_order.uid").eq(id.intValue()))
                            .or(field("joker_hundred_round.tid").eq(id.intValue()));
                }
                yield QueryWrapper.create()
                        .select(
                                field("joker_hundred_order.round_id").as("round_id"),
                                field("joker_hundred_order.uid").as("uid"),
                                field("joker_hundred_order.request_id").as("request_id"),
                                field("joker_hundred_order.area").as("area"),
                                field("joker_hundred_order.chips").as("chips"),
                                field("joker_hundred_round.tid").as("tid"),
                                field("joker_hundred_round.closed_at").as("closed_at"))
                        .from("joker_hundred_order")
                        .leftJoin("joker_hundred_round").on(field("joker_hundred_round.id").eq(field("joker_hundred_order.round_id")))
                        .where(cond)
                        .orderBy(field("joker_hundred_order.round_id").desc(), field("joker_hundred_order.request_id").desc());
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
        var rows = db.list(query.limit(maxLimit));
        if ("vault".equals(kind)) {
            for (var r : rows) r.put("type_label", PlayerServiceProfile.vaultTypeLabel(r.get("type")));
        } else if ("hundredOrders".equals(kind)) {
            for (var r : rows) {
                if (r.get("tid") instanceof Number n && n.intValue() > 0) {
                    r.put("level", n.intValue() >>> 16);
                }
            }
        }
        return rows;
    }

    /**
     * 牛牛结算回执查询：优先走主键 round_id / activity_id / 分片战绩表索引路径，避免对 TEXT 列全表 LIKE 扫表；
     * 仅在索引路径无命中时，才对近 90 天结算回执执行有界 LIKE 兜底检索。
     */
    private List<Map<String, Object>> queryDouniuSettlements(String trimmed, Long id, int maxLimit) {
        List<Map<String, Object>> rows;
        if (id == null) {
            rows = db.list(select("joker_douniu_settlement", "round_id", "game_id", "balances", "created_at")
                    .where(field("round_id").eq(trimmed)).limit(maxLimit));
        } else {
            LinkedHashSet<Long> actIds = new LinkedHashSet<>();
            actIds.add(id);
            if (id > 0 && id <= Integer.MAX_VALUE) {
                String shard = "player_result_activityid" + Math.floorMod(id, 10);
                for (var pr : db.rows(select(shard, "activity_id")
                        .where(field("player_id").eq(id))
                        .orderBy(field("id").desc()).limit(100))) {
                    Long aid = pr.getLong("activity_id");
                    if (aid != null && aid > 0L) actIds.add(aid);
                }
            }
            LinkedHashSet<String> candidateRounds = new LinkedHashSet<>();
            candidateRounds.add(trimmed);
            for (var rr : db.rows(select("t_free_game_round", "douniu_round_id")
                    .where(field("activity_id").in(actIds)).and(field("douniu_round_id").isNotNull())
                    .orderBy(field("id").desc()).limit(Math.min(maxLimit, 200)))) {
                String rid = rr.getString("douniu_round_id");
                if (rid != null && !rid.isBlank()) candidateRounds.add(rid);
            }
            rows = db.list(select("joker_douniu_settlement", "round_id", "game_id", "balances", "created_at")
                    .where(field("round_id").in(candidateRounds))
                    .orderBy(field("created_at").desc()).limit(maxLimit));
            if (rows.isEmpty()) {
                java.sql.Timestamp cutoff = java.sql.Timestamp.from(java.time.Instant.now().minus(java.time.Duration.ofDays(90)));
                rows = db.list(select("joker_douniu_settlement", "round_id", "game_id", "balances", "created_at")
                        .where(field("created_at").ge(cutoff))
                        .and(field("balances").likeLeft(id + ":").or(field("balances").like("," + id + ":")))
                        .orderBy(field("created_at").desc()).limit(maxLimit));
            }
        }
        List<String> roundIds = new ArrayList<>(rows.size());
        for (var r : rows) {
            if (r.get("round_id") instanceof String rid && !rid.isBlank()) roundIds.add(rid);
        }
        Map<String, Row> metaByRound = new HashMap<>();
        if (!roundIds.isEmpty()) {
            for (var mr : db.rows(select("t_free_game_round", "douniu_round_id", "activity_id", "round_index")
                    .where(field("douniu_round_id").in(roundIds)))) {
                String rid = mr.getString("douniu_round_id");
                if (rid != null) metaByRound.put(rid, mr);
            }
        }
        if (id != null) {
            String uidPrefix = id + ":";
            String uidMid = "," + id + ":";
            rows.removeIf(r -> {
                Object rid = r.get("round_id");
                if (trimmed.equals(rid)) return false;
                Row meta = rid instanceof String s ? metaByRound.get(s) : null;
                if (meta != null && id.equals(meta.getLong("activity_id"))) return false;
                String bal = Objects.toString(r.get("balances"), "");
                return !(bal.startsWith(uidPrefix) || bal.contains(uidMid));
            });
        }
        for (var r : rows) {
            Row meta = r.get("round_id") instanceof String s ? metaByRound.get(s) : null;
            if (meta != null) {
                r.put("activity_id", meta.get("activity_id"));
                r.put("round_index", meta.get("round_index"));
            }
            r.put("balances_summary", formatSettlementBalances(r.get("balances")));
        }
        return rows;
    }

    static String formatSettlementBalances(Object raw) {
        if (!(raw instanceof String s) || s.isBlank()) return "";
        List<String> parts = new ArrayList<>();
        for (String item : s.split(",")) {
            String[] f = item.split(":");
            if (f.length == 3) {
                try {
                    long before = Long.parseLong(f[1]);
                    long after = Long.parseLong(f[2]);
                    long delta = after - before;
                    parts.add("UID " + f[0] + " (" + before + "→" + after + ", " + (delta >= 0 ? "+" : "") + delta + ")");
                    continue;
                } catch (NumberFormatException ignored) {
                }
            }
            parts.add(item);
        }
        return String.join("；", parts);
    }

    @GetMapping("/ops/audit")
    public List<Map<String,Object>> audit(HttpServletRequest req, @RequestParam(defaultValue = "100") int limit) {
        permit(req,"audit");
        if (limit < 1 || limit > 200) throw new ResponseStatusException(BAD_REQUEST);
        var rows = db.list(select("joker_ops_audit","id","operator_name","action","subject","detail")
                .select(com.mybatisflex.core.query.QueryMethods.unixTimestamp(field("created_at")).as("created_at"))
                .orderBy(field("id").desc()).limit(limit));
        for (var row : rows) {
            if (row.get("id") != null) row.put("id", row.get("id").toString());
            Object act = row.get("action");
            if (act instanceof String a && AuditHistory.ISSUES.containsKey(a)) {
                row.put("action", AuditHistory.ISSUES.get(a));
            }
        }
        return rows;
    }
}
