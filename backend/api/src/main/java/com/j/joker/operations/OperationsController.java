package com.j.joker.operations;

import static org.springframework.http.HttpStatus.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import com.j.joker.cache.CacheManager;

@RestController
public class OperationsController {
    private final Channels channels;
    private final JdbcTemplate db;
    private final Environment env;
    private final TransactionTemplate tx;

    public OperationsController(Channels channels, Environment env,
                                @Qualifier("transactionManager") PlatformTransactionManager manager) {
        this.channels = channels;
        this.db = channels.db;
        this.env = env;
        tx = new TransactionTemplate(manager);
    }

    @ModelAttribute
    void noCache(HttpServletResponse res) { res.setHeader("Cache-Control", "no-store"); }

    @GetMapping("/public/channels")
    public Map<String,Boolean> channels() { return channels.current(); }

    public record Login(String username, String password) {}
    public record Switch(Boolean enabled) {}
    public record State(Boolean banned, String reason) {}
    private static final Set<String> ROLES = Set.of("admin","support","finance");
    private final Map<String,ArrayDeque<Long>> failures = new HashMap<>();

    @PostMapping(value="/ops/login", consumes="application/json", headers="X-Joker-Ops=1")
    public synchronized Map<String,String> login(@RequestBody Login input, HttpServletRequest request) {
        String name = input.username();
        if (name == null || !ROLES.contains(name)) throw new ResponseStatusException(UNAUTHORIZED);
        var attempts = failures.computeIfAbsent(name, unused -> new ArrayDeque<>());
        long now = System.currentTimeMillis();
        while (!attempts.isEmpty() && attempts.getFirst() < now - 60000) attempts.removeFirst();
        if (attempts.size() >= 8) throw new ResponseStatusException(TOO_MANY_REQUESTS);
        var expected = env.getProperty("JOKER_OPS_"+name.toUpperCase(Locale.ROOT)+"_PASSWORD","");
        if (expected.length()<12 || input.password()==null || !MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),input.password().getBytes(StandardCharsets.UTF_8))) {
            attempts.add(now);
            throw new ResponseStatusException(UNAUTHORIZED);
        }
        attempts.clear();
        var old = request.getSession(false);
        if (old!=null) old.invalidate();
        audit(name,"登录","后台","");
        var session=request.getSession();
        session.setMaxInactiveInterval(1800);
        session.setAttribute("joker.operator",name);
        return Map.of("role",name);
    }

    String operator(HttpServletRequest request, String... allowed) {
        HttpSession session=request.getSession(false);
        String role=session==null ? null : (String)session.getAttribute("joker.operator");
        if (role==null) throw new ResponseStatusException(UNAUTHORIZED);
        if (!role.equals("admin") && !Arrays.asList(allowed).contains(role)) throw new ResponseStatusException(FORBIDDEN);
        return role;
    }

    @PostMapping(value="/ops/logout",headers="X-Joker-Ops=1")
    public void logout(HttpServletRequest req) {
        var session=req.getSession(false);
        if (session!=null) session.invalidate();
    }

    @GetMapping("/ops/session")
    public Map<String,String> session(HttpServletRequest req) { return Map.of("role",operator(req,"finance","support")); }

    void audit(String who,String action,String subject,String detail) {
        db.update("INSERT INTO joker_ops_audit(operator_name,action,subject,detail) VALUES(?,?,?,?)",who,action,subject,detail);
    }

    @PostMapping(value="/ops/channels/{name}",consumes="application/json",headers="X-Joker-Ops=1")
    public Map<String,Boolean> change(HttpServletRequest req,@PathVariable String name,@RequestBody Switch value) {
        String who=operator(req);
        if (!Set.of("wechatLogin","recharge").contains(name) || value.enabled()==null) throw new ResponseStatusException(BAD_REQUEST);
        tx.executeWithoutResult(s -> {
            db.queryForObject("SELECT enabled FROM joker_channel WHERE name=? FOR UPDATE",Boolean.class,name);
            db.update("UPDATE joker_channel SET enabled=? WHERE name=?",value.enabled(),name);
            audit(who,"渠道设置",name,value.enabled()?"开启":"关闭");
        });
        return channels.current();
    }

    @GetMapping("/ops/players")
    public List<Map<String,Object>> players(HttpServletRequest req,@RequestParam String key) {
        operator(req,"support");
        if (key.isBlank() || key.length()>64) throw new ResponseStatusException(BAD_REQUEST);
        return db.queryForList("SELECT u.userid,u.nick_name,u.state,u.last_login,c.username FROM t_user u LEFT JOIN t_username_credential c ON c.user_id=u.userid WHERE u.userid=CAST(? AS UNSIGNED) OR c.username=? OR u.account=? ORDER BY u.userid LIMIT 50",
                key.matches("[0-9]{1,18}")?key:"0",key,key);
    }

    @PostMapping(value="/ops/players/{uid}/state",headers="X-Joker-Ops=1",consumes="application/json")
    public void state(HttpServletRequest req,@PathVariable long uid,@RequestBody State input) {
        String who=operator(req);
        if (input.banned()==null || input.reason()==null || input.reason().isBlank() || input.reason().length()>200) throw new ResponseStatusException(BAD_REQUEST);
        tx.executeWithoutResult(s -> {
            if (db.queryForList("SELECT userid FROM t_user WHERE userid=? FOR UPDATE",Long.class,uid).isEmpty()) throw new ResponseStatusException(NOT_FOUND);
            db.update("UPDATE t_user SET state=? WHERE userid=?",input.banned()?"0":"1",uid);
            if (input.banned()) {
                var cache=CacheManager.getCache();
                try { cache.del("TOKEN_"+uid); } finally { CacheManager.releaseCache(cache); }
            }
            audit(who,input.banned()?"封禁":"解封",String.valueOf(uid),input.reason());
        });
    }

    @GetMapping("/ops/rooms")
    public Map<String,Object> room(HttpServletRequest req,@RequestParam int code) {
        operator(req,"support");
        return Map.of("rooms",db.queryForList("SELECT code,level,owner_uid,phase,round_no,changed_at FROM joker_friend_table WHERE code=?",code),
                "scores",db.queryForList("SELECT round_no,uid,points FROM joker_friend_round_score WHERE code=? ORDER BY round_no,uid",code));
    }

    @GetMapping("/ops/ledger")
    public List<Map<String,Object>> ledger(HttpServletRequest req,@RequestParam String kind,@RequestParam String key) {
        operator(req,"finance");
        if (key.isBlank() || key.length()>100) throw new ResponseStatusException(BAD_REQUEST);
        String id=key.matches("[0-9]{1,18}")?key:"0";
        return switch(kind) {
            case "payments" -> db.queryForList("SELECT order_no,player_id,price,ordersstatus,create_at FROM ims_tporders WHERE order_no=? OR player_id=? ORDER BY orderid DESC LIMIT 100",key,id);
            case "chips" -> db.queryForList("SELECT request_id,uid,wanted,accepted,money_after,chips_after FROM joker_chip_purchase WHERE request_id=? OR uid=? ORDER BY activity DESC LIMIT 100",key,id);
            case "gifts" -> db.queryForList("SELECT id,user_id,to_user_id,roomcard_num,create_time FROM t_gift_room_card WHERE user_id=? OR to_user_id=? ORDER BY id DESC LIMIT 100",id,id);
            case "club" -> db.queryForList("SELECT activity_id,round_index,club_id,fee_total,created_at FROM joker_douniu_club_bill WHERE activity_id=? OR club_id=? ORDER BY created_at DESC LIMIT 100",id,id);
            default -> throw new ResponseStatusException(BAD_REQUEST);
        };
    }

    @GetMapping("/ops/audit")
    public List<Map<String,Object>> audit(HttpServletRequest req) {
        operator(req);
        return db.queryForList("SELECT operator_name,action,subject,detail,created_at FROM joker_ops_audit ORDER BY id DESC LIMIT 100");
    }
}
