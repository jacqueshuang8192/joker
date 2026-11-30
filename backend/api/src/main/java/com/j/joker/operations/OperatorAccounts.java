package com.j.joker.operations;

import com.j.joker.datasource.FlexStore;

import jakarta.servlet.http.HttpServletRequest;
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
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/ops/access")
public class OperatorAccounts {
    static final Set<String> MODULES = Set.of("players","rooms","tickets","ledger","agents","clubs","promotion","orders","orderWrite","issue","content","settings","audit","access","system");
    static final Set<String> BUILT_INS = Set.of("admin","support","finance");
    private static final SecureRandom RANDOM = new SecureRandom();
    private final FlexStore db;
    private final OperationsController access;
    OperatorAccounts(FlexStore db, OperationsController access) { this.db=db; this.access=access; }

    // 每个密码使用独立随机盐。会话只保存账号和版本，改密、停用或删除会使旧会话失效。
    static String hash(char[] password, byte[] salt) {
        var key = new PBEKeySpec(password,salt,210_000,256);
        try {
            return Base64.getEncoder().encodeToString(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(key).getEncoded());
        } catch (GeneralSecurityException e) { throw new IllegalStateException(e); }
        finally { key.clearPassword(); Arrays.fill(password,'\0'); }
    }
    static boolean matches(String password, String encoded) {
        if(password==null || password.length()>256) return false;
        String[] parts=encoded.split(":",2);
        return parts.length==2 && MessageDigest.isEqual(Base64.getDecoder().decode(parts[1]),
                Base64.getDecoder().decode(hash(password.toCharArray(),Base64.getDecoder().decode(parts[0]))));
    }
    private static String encode(String password) {
        byte[] salt=new byte[24]; RANDOM.nextBytes(salt);
        return Base64.getEncoder().encodeToString(salt)+":"+hash(password.toCharArray(),salt);
    }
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
    @Transactional
    @PostMapping(value="/roles",headers="X-Joker-Ops=1",consumes="application/json")
    public void role(HttpServletRequest req,@RequestBody Role change) {
        String who=access.permit(req,"access");
        if(change.title()==null||change.title().isBlank()||change.title().length()>64||change.permissions()==null||change.permissions().isEmpty()||!MODULES.containsAll(change.permissions()))
            throw new ResponseStatusException(BAD_REQUEST);
        var granted=new TreeSet<>(change.permissions());
        if(granted.contains("orderWrite")) granted.add("orders");
        Set<String> scope=access.session(req).permissions();
        checkGrant(scope,granted);
        String permissions=String.join(",",granted);
        try {
            var values=Row.of("title",change.title().trim()).set("permissions",permissions);
            if(change.id()==null) db.insert("joker_ops_role",values);
            else {
                checkRole(scope,change.id());
                db.update("joker_ops_role",values,field("id").eq(change.id()));
            }
        } catch(DataIntegrityViolationException e){throw new ResponseStatusException(CONFLICT,"岗位名称已存在");}
        access.audit(who,"保存岗位",change.title(),permissions);
    }
    // 账号管理员只能分配自己已有的权限，也不能重置权限高于自己的同事的密码。
    private static void checkGrant(Set<String> scope,Collection<String> grants) {
        if(!scope.containsAll(grants)) throw new ResponseStatusException(FORBIDDEN,"账号无权管理此岗位的权限范围");
    }
    private void checkRole(Set<String> scope,long id) {
        var roles=db.list(select("joker_ops_role","permissions").where(field("id").eq(id)).forUpdate());
        if(roles.isEmpty()) throw new ResponseStatusException(NOT_FOUND);
        checkGrant(scope,List.of(roles.getFirst().get("permissions").toString().split(",")));
    }
    private void checkAccount(Set<String> scope,long id) {
        var accounts=db.list(select("joker_ops_account","role_id").where(field("id").eq(id)).forUpdate());
        if(accounts.isEmpty()) throw new ResponseStatusException(NOT_FOUND);
        checkRole(scope,((Number)accounts.getFirst().get("role_id")).longValue());
    }
    @Transactional
    @PostMapping(value="/accounts",headers="X-Joker-Ops=1",consumes="application/json")
    public void account(HttpServletRequest req,@RequestBody Account a) {
        String who=access.permit(req,"access");
        if(a.login()==null||!a.login().matches("[a-z][a-z0-9_]{2,31}")||BUILT_INS.contains(a.login())||a.roleId()==null||a.enabled()==null) throw new ResponseStatusException(BAD_REQUEST);
        boolean reset=a.password()!=null&&!a.password().isEmpty();
        if((a.id()==null&&!reset)||(reset&&(a.password().length()<12||a.password().length()>128))) throw new ResponseStatusException(BAD_REQUEST,"密码须为 12 至 128 位");
        Set<String> scope=access.session(req).permissions();
        checkRole(scope,a.roleId());
        try {
            var values=Row.of("login",a.login()).set("role_id",a.roleId()).set("enabled",a.enabled());
            if(reset) values.set("password_hash",encode(a.password()));
            if(a.id()==null) db.insert("joker_ops_account",values);
            else {
                checkAccount(scope,a.id());
                values.setRaw("revision",field("revision").add(1));
                db.update("joker_ops_account",values,field("id").eq(a.id()));
            }
        } catch(DataIntegrityViolationException e){throw new ResponseStatusException(CONFLICT,"账号已被使用");}
        access.audit(who,"保存运营账号",a.login(),String.valueOf(a.roleId()));
    }
    @Transactional
    @PostMapping(value="/{kind}/delete",headers="X-Joker-Ops=1",consumes="application/json")
    public void remove(HttpServletRequest req,@PathVariable String kind,@RequestBody Id input) {
        String who=access.permit(req,"access");
        String table=switch(kind){case "roles" -> "joker_ops_role"; case "accounts" -> "joker_ops_account"; default -> throw new ResponseStatusException(NOT_FOUND);};
        Set<String> scope=access.session(req).permissions();
        if(kind.equals("roles")) checkRole(scope,input.id());
        else checkAccount(scope,input.id());
        try { db.delete(table,field("id").eq(input.id())); }
        catch(DataIntegrityViolationException e){throw new ResponseStatusException(CONFLICT,"请先给该岗位的账号分配其他岗位");}
        access.audit(who,"删除"+(kind.equals("roles")?"岗位":"账号"),Long.toString(input.id()),"");
    }
}
