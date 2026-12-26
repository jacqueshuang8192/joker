package com.j.joker.operations;

import com.j.joker.datasource.FlexStore;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.security.*;
import java.util.*;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import org.springframework.dao.DataIntegrityViolationException;
import com.mybatisflex.core.query.QueryWrapper;
import com.mybatisflex.core.row.Row;
import static com.j.joker.datasource.FlexStore.field;
import static com.j.joker.datasource.FlexStore.select;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/ops/access")
public class OperatorAccounts {
    static final Set<String> MODULES = Set.of("players","rooms","tickets","ledger","agents","clubs","promotion","orders","orderWrite","financeWrite","fulfill","issue","issueReview","content","settings","audit","access","system");
    static final Set<String> BUILT_INS = Set.of("admin","support","finance");
    static String newOperatorKey() {
        return UUID.randomUUID().toString().replace("-", "");
    }
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int MAX_PASSWORD_FAILS = 5;
    private static final long PASSWORD_FAIL_WINDOW_MS = 10 * 60 * 1000L;
    private final java.util.concurrent.ConcurrentHashMap<Long, ArrayDeque<Long>> passwordChangeFails = new java.util.concurrent.ConcurrentHashMap<>();
    private final FlexStore db;
    private final OperationsController access;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private OpsGovernanceService governance;
    OperatorAccounts(FlexStore db, OperationsController access) { this.db=db; this.access=access; }
    @ModelAttribute void noCache(HttpServletResponse res) { res.setHeader("Cache-Control", "no-store"); }

    /** 校验运营密码合法性：长度 12 至 128 位，禁止全空白字符串或控制字符。 */
    static boolean isValidPassword(String password) {
        return password != null
                && password.length() >= 12
                && password.length() <= 128
                && !password.isBlank()
                && password.chars().noneMatch(Character::isISOControl);
    }

    // 每个密码使用独立随机盐。会话只保存账号和版本，改密、停用或删除会使旧会话失效。
    static String hash(char[] password, byte[] salt) {
        var key = new PBEKeySpec(password,salt,210_000,256);
        try {
            return Base64.getEncoder().encodeToString(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(key).getEncoded());
        } catch (GeneralSecurityException e) { throw new IllegalStateException(e); }
        finally { key.clearPassword(); Arrays.fill(password,'\0'); }
    }
    static boolean matches(String password, String encoded) {
        if (password == null || password.length() > 256 || encoded == null || encoded.isBlank()) return false;
        String[] parts = encoded.split(":", 2);
        if (parts.length != 2 || parts[0].isEmpty() || parts[1].isEmpty()) return false;
        try {
            byte[] salt = Base64.getDecoder().decode(parts[0]);
            byte[] expected = Base64.getDecoder().decode(parts[1]);
            byte[] actual = Base64.getDecoder().decode(hash(password.toCharArray(), salt));
            return MessageDigest.isEqual(expected, actual);
        } catch (IllegalArgumentException malformed) {
            return false;
        }
    }
    public static String encode(String password) {
        byte[] salt=new byte[24]; RANDOM.nextBytes(salt);
        return Base64.getEncoder().encodeToString(salt)+":"+hash(password.toCharArray(),salt);
    }
    static final String DUMMY_HASH = encode("dummy-timing-guard-placeholder");
    record Role(Long id,String title,List<String> permissions) {}
    record Account(Long id,String login,String password,Long roleId,Boolean enabled) {}
    record Id(long id) {}
    @GetMapping
    public Map<String,?> list(HttpServletRequest req) {
        access.permit(req,"access");
        var accounts = select("joker_ops_account","joker_ops_account.id","login","role_id","joker_ops_role.title","enabled")
                .innerJoin("joker_ops_role").on(field("joker_ops_role.id").eq(field("role_id")))
                .orderBy(field("joker_ops_account.id").asc());
        return Map.of("roles",db.list(select("joker_ops_role","id","title","permissions").orderBy(field("id").asc())),
                "accounts",db.list(accounts));
    }
    @Transactional(isolation=Isolation.READ_COMMITTED)
    @PostMapping(value="/roles",headers="X-Joker-Ops=1",consumes="application/json")
    public void role(HttpServletRequest req,@RequestBody Role change) {
        String who=access.permit(req,"access");
        if(change.title()==null||change.title().isBlank()||change.title().length()>64||change.permissions()==null||change.permissions().isEmpty()||!MODULES.containsAll(change.permissions()))
            throw new ResponseStatusException(BAD_REQUEST);
        var granted=new TreeSet<>(change.permissions());
        if(granted.contains("orderWrite")) granted.add("orders");
        if(granted.contains("financeWrite")) granted.add("ledger");
        Set<String> scope=access.session(req).permissions();
        checkGrant(scope,granted);
        String permissions=String.join(",",granted);
        try {
            var values=Row.of("title",change.title().trim()).set("permissions",permissions);
            if(change.id()==null) db.insert("joker_ops_role",values);
            else {
                var previous=checkRole(scope,change.id());
                var session = req.getSession(false);
                if (!granted.contains("access") && session != null && session.getAttribute("joker.operatorId") instanceof Number selfId) {
                    var selfRows = db.rows(select("joker_ops_account", "role_id").where(field("id").eq(selfId.longValue())));
                    if (!selfRows.isEmpty() && Objects.equals(selfRows.getFirst().getLong("role_id"), change.id())) {
                        throw new ResponseStatusException(CONFLICT, "不能移除当前登录账号所属岗位的权限管理权限");
                    }
                }
                db.update("joker_ops_role",values,field("id").eq(change.id()));
                if ((previous.contains("financeWrite") && !granted.contains("financeWrite"))
                        || (previous.contains("fulfill") && !granted.contains("fulfill"))) {
                    var affected=db.rows(select("joker_ops_account","id").where(field("role_id").eq(change.id())).orderBy(field("id").asc()));
                    for (var account:affected) DutyWorkbench.releaseLostAccess(db,account.getLong("id"),granted);
                }
                if(previous.contains("tickets") && !granted.contains("tickets")) {
                    var accounts=db.rows(select("joker_ops_account","login").where(field("role_id").eq(change.id())).orderBy(field("id").asc()));
                    for (var account:accounts) {
                        SupportCases.handoff(db,account.getString("login"),null,who,"岗位已撤销客服权限");
                        SupportChatOpsController.handoff(db,account.getString("login"),null);
                    }
                }
            }
        } catch(DataIntegrityViolationException e){throw new ResponseStatusException(CONFLICT,"岗位名称已存在");}
        access.audit(who,"保存岗位",change.title(),permissions);
    }
    // 账号管理员只能分配自己已有的权限，也不能重置权限高于自己的同事的密码。
    private static void checkGrant(Set<String> scope,Collection<String> grants) {
        if(!scope.containsAll(grants)) throw new ResponseStatusException(FORBIDDEN,"账号无权管理此岗位的权限范围");
    }
    private Set<String> checkRole(Set<String> scope,long id) {
        var roles=db.rows(select("joker_ops_role","permissions").where(field("id").eq(id)).forUpdate());
        if(roles.isEmpty()) throw new ResponseStatusException(NOT_FOUND);
        var permissions=Set.copyOf(Arrays.asList(roles.getFirst().getString("permissions").split(",")));
        checkGrant(scope,permissions);
        return permissions;
    }

    private record AccountChange(String login,Set<String> newPermissions) {}
    private AccountChange lockAccountChange(Set<String> scope,long id,Long targetRole) {
        var found=db.rows(select("joker_ops_account","role_id").where(field("id").eq(id)));
        if(found.isEmpty()) throw new ResponseStatusException(NOT_FOUND);
        long prior=found.getFirst().getLong("role_id");
        // 同时换岗时先按编号锁住两个岗位，避免双向调岗锁序相反。
        var roles=new TreeSet<Long>();
        roles.add(prior);
        if(targetRole!=null) roles.add(targetRole);
        Set<String> newPermissions=Set.of();
        for (Long role:roles) {
            var permissions=checkRole(scope,role);
            if(role.equals(targetRole)) newPermissions=permissions;
        }
        var accounts=db.rows(select("joker_ops_account","role_id","login").where(field("id").eq(id)).forUpdate());
        if(accounts.isEmpty()) throw new ResponseStatusException(NOT_FOUND);
        var account=accounts.getFirst();
        if(account.getLong("role_id")!=prior) throw new ResponseStatusException(CONFLICT,"账号岗位已修改，请刷新后重试");
        return new AccountChange(account.getString("login"),newPermissions);
    }
    @Transactional(isolation=Isolation.READ_COMMITTED)
    @PostMapping(value="/accounts",headers="X-Joker-Ops=1",consumes="application/json")
    public void account(HttpServletRequest req,@RequestBody Account a) {
        String who=access.permit(req,"access");
        if(a.login()==null||!a.login().matches("[a-z][a-z0-9_]{2,31}")||BUILT_INS.contains(a.login())||a.roleId()==null||a.enabled()==null) throw new ResponseStatusException(BAD_REQUEST);
        boolean reset=a.password()!=null&&!a.password().isEmpty();
        if((a.id()==null&&!reset)||(reset&&!isValidPassword(a.password()))) throw new ResponseStatusException(BAD_REQUEST,"密码须为 12 至 128 位非空白可见字符");
        Set<String> scope=access.session(req).permissions();
        try {
            var values=Row.of("login",a.login()).set("role_id",a.roleId()).set("enabled",a.enabled());
            if(reset) values.set("password_hash",encode(a.password()));
            if(a.id()==null) {
                checkRole(scope,a.roleId());
                db.insert("joker_ops_account",values.set("operator_key",newOperatorKey()));
            } else {
                var old=lockAccountChange(scope,a.id(),a.roleId());
                if (who.equals(old.login()) && (!a.enabled() || !old.newPermissions().contains("access"))) {
                    throw new ResponseStatusException(CONFLICT, "不能停用当前登录账号或移除自身权限管理权限");
                }
                values.setRaw("revision",field("revision").add(1));
                db.update("joker_ops_account",values,field("id").eq(a.id()));
                if (who.equals(old.login())) {
                    var session = req.getSession(false);
                    var latest = db.rows(select("joker_ops_account", "login", "revision").where(field("id").eq(a.id())));
                    if (session != null && !latest.isEmpty()) {
                        session.setAttribute("joker.operator", latest.getFirst().getString("login"));
                        session.setAttribute("joker.revision", latest.getFirst().get("revision"));
                        who = latest.getFirst().getString("login");
                    }
                }
                DutyWorkbench.releaseLostAccess(db,a.id(),a.enabled()?old.newPermissions():Set.of());
                boolean receivesCases=old.newPermissions().contains("tickets");
                String next=a.enabled() && receivesCases ? a.login() : null;
                String reason=!a.enabled()?"账号已停用":receivesCases?"运营账号改名":"账号已转至无客服权限的岗位";
                SupportCases.handoff(db,old.login(),next,who,reason);
                SupportChatOpsController.handoff(db,old.login(),next);
            }
        } catch(DataIntegrityViolationException e){throw new ResponseStatusException(CONFLICT,"账号已被使用");}
        access.audit(who,"保存运营账号",a.login(),String.valueOf(a.roleId()));
    }
    @Transactional(isolation=Isolation.READ_COMMITTED)
    @PostMapping(value="/{kind}/delete",headers="X-Joker-Ops=1",consumes="application/json")
    public void remove(HttpServletRequest req,@PathVariable String kind,@RequestBody Id input) {
        String who=access.permit(req,"access");
        String table=switch(kind){case "roles" -> "joker_ops_role"; case "accounts" -> "joker_ops_account"; default -> throw new ResponseStatusException(NOT_FOUND);};
        Set<String> scope=access.session(req).permissions();
        if(kind.equals("roles")) checkRole(scope,input.id());
        else {
            var old=lockAccountChange(scope,input.id(),null);
            if (who.equals(old.login())) {
                throw new ResponseStatusException(CONFLICT, "不能删除当前登录账号");
            }
            DutyWorkbench.releaseLostAccess(db,input.id(),Set.of());
            SupportCases.handoff(db,old.login(),null,who,"运营账号已删除");
            SupportChatOpsController.handoff(db,old.login(),null);
        }
        try { db.delete(table,field("id").eq(input.id())); }
        catch(DataIntegrityViolationException e){throw new ResponseStatusException(CONFLICT,"请先给该岗位的账号分配其他岗位");}
        access.audit(who,"删除"+(kind.equals("roles")?"岗位":"账号"),Long.toString(input.id()),"");
    }

    /** 立即递增指定运营账号的 revision，强制其所有已登录终端会话失效。 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    @PostMapping(value = "/accounts/{id}/revoke-sessions", headers = "X-Joker-Ops=1")
    public void revokeSessions(HttpServletRequest req, @PathVariable long id) {
        String who = access.permit(req, "access");
        Set<String> scope = access.session(req).permissions();
        var target = lockAccountChange(scope, id, null);
        db.update("joker_ops_account", new Row().setRaw("revision", field("revision").add(1)), field("id").eq(id));
        if (who.equals(target.login())) {
            var session = req.getSession(false);
            var latest = db.rows(select("joker_ops_account", "revision").where(field("id").eq(id)));
            if (session != null && !latest.isEmpty()) {
                session.setAttribute("joker.revision", latest.getFirst().get("revision"));
            }
        }
        access.audit(who, "撤销运营会话", target.login(), "账号#" + id);
    }

    /** 自建运营账号自助修改登录密码（保持当前会话有效并驱逐其他终端旧会话）。 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    void changeOwnPassword(HttpServletRequest req, String oldPassword, String newPassword) {
        var current = access.session(req);
        if (BUILT_INS.contains(current.username())) {
            throw new ResponseStatusException(BAD_REQUEST, "内置环境变量岗位请通过部署环境变量修改密码");
        }
        if (oldPassword == null || !isValidPassword(newPassword)) {
            throw new ResponseStatusException(BAD_REQUEST, "新密码须为 12 至 128 位非空白可见字符");
        }
        if (oldPassword.equals(newPassword)) {
            throw new ResponseStatusException(BAD_REQUEST, "新密码不能与原密码相同");
        }
        var session = req.getSession(false);
        Object rawId = session == null ? null : session.getAttribute("joker.operatorId");
        if (!(rawId instanceof Number numId)) throw new ResponseStatusException(UNAUTHORIZED);
        long id = numId.longValue();
        long nowMs = System.currentTimeMillis();
        long cutoff = nowMs - PASSWORD_FAIL_WINDOW_MS;
        ArrayDeque<Long> fails = passwordChangeFails.computeIfAbsent(id, k -> new ArrayDeque<>());
        synchronized (fails) {
            while (!fails.isEmpty() && fails.peekFirst() < cutoff) fails.pollFirst();
            if (fails.size() >= MAX_PASSWORD_FAILS) {
                throw new ResponseStatusException(TOO_MANY_REQUESTS, "原密码连续验证失败次数过多，请 10 分钟后再试");
            }
        }
        var rows = db.rows(select("joker_ops_account", "id", "login", "password_hash", "revision")
                .where(field("id").eq(id)).and(field("enabled").eq(true)).forUpdate());
        if (rows.isEmpty()) throw new ResponseStatusException(UNAUTHORIZED);
        var account = rows.getFirst();
        if (!matches(oldPassword, Objects.toString(account.getString("password_hash"), ""))) {
            synchronized (fails) {
                while (!fails.isEmpty() && fails.peekFirst() < cutoff) fails.pollFirst();
                fails.addLast(nowMs);
            }
            throw new ResponseStatusException(BAD_REQUEST, "原密码不正确");
        }
        passwordChangeFails.remove(id);
        db.update("joker_ops_account",
                Row.of("password_hash", encode(newPassword)).setRaw("revision", field("revision").add(1)),
                field("id").eq(id));
        var updated = db.rows(select("joker_ops_account", "revision").where(field("id").eq(id)));
        if (!updated.isEmpty()) {
            session.setAttribute("joker.revision", updated.getFirst().get("revision"));
        }
        access.audit(current.username(), "修改本人密码", current.username(), "");
    }

    /** 运营安全治理、权限矩阵 SoD 冲突检测、账号卫生与派卡复核 SLA 态势（严格仅限 access 或 audit 权限，support/finance 403）。 */
    @GetMapping("/governance")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String, Object> governance(HttpServletRequest req,
                                          @RequestParam(defaultValue = "30") int days) {
        access.permitAny(req, "access", "audit");
        if (governance == null) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "安全治理态势服务未就绪");
        return governance.posture(days, access.session(req).permissions());
    }

    /** 导出安全治理与权限态势 CSV（严格仅限 access 或 audit 权限）。 */
    @GetMapping("/governance.csv")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public void exportGovernance(HttpServletRequest req, HttpServletResponse res,
                                 @RequestParam(defaultValue = "30") int days,
                                 @RequestParam(defaultValue = "matrix") String section) throws java.io.IOException {
        String who = access.permitAny(req, "access", "audit");
        if (governance == null) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "安全治理态势服务未就绪");
        OpsGovernanceService.validateCsvSection(section);
        Map<String, Object> data = governance.posture(days, access.session(req).permissions());
        var out = CsvExport.begin(res, "ops-governance-" + section.strip() + "-" + days + "d.csv");
        governance.writeCsv(out, section, data);
        access.auditNewTx(who, "导出安全治理与权限态势", section.strip() + "/" + days + "d", "");
    }
}
