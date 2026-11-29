package com.j.joker.operations;

import com.j.joker.cache.CacheManager;
import com.j.joker.service.common.PhonePasswords;
import com.j.joker.mapper.TUserMapper;
import com.j.joker.service.common.UserService;
import com.j.joker.service.player.PlayerService;
import com.j.joker.vo.response.Response;
import jakarta.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.*;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/playerUser")
public class PlayerIdentityController {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Pbkdf2PasswordEncoder HASH = Pbkdf2PasswordEncoder.defaultsForSpringSecurity_v5_8();
    private final IdentityProvider provider;
    private final Environment env;
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final Channels channels;
    private final PlayerService players;
    private final UserService sessions;
    private final TUserMapper users;

    public PlayerIdentityController(Channels channels, Environment env,IdentityProvider provider,PlayerService players,
            UserService sessions,TUserMapper users,@Qualifier("transactionManager") PlatformTransactionManager manager) {
        this.channels=channels; this.db=channels.db; this.env=env; this.provider=provider;
        this.players=players; this.sessions=sessions; this.users=users; this.tx=new TransactionTemplate(manager);
    }

    public record Phone(String phone,String oldPassword,String code,String newPassword) {}
    public record Wechat(String code,Integer device) {}

    @ModelAttribute
    void noCache(HttpServletResponse res){res.setHeader("Cache-Control","no-store");}

    static Response ok(Object data){var r=new Response();r.setData(data);return r;}
    static Response fail(String msg){var r=new Response();r.setReturnCode("1");r.setError(msg);return r;}

    private Long lockPhone(String phone){
        var ids=db.queryForList("SELECT userid FROM t_user WHERE account=? AND phone=? AND deprecated=0 FOR UPDATE",Long.class,phone,phone);
        return ids.size()==1?ids.getFirst():null;
    }

    private static boolean validPhone(String phone){return phone!=null && phone.matches("1[3-9][0-9]{9}");}

    @PostMapping(value="/phone/requestCode",consumes="application/json")
    public Response send(@RequestBody Phone input) {
        if (!validPhone(input.phone())) return fail("请输入正确手机号");
        String key=env.getProperty("sms.APPKEY",""),template=env.getProperty("sms.tpl_id","");
        if(key.isBlank() || template.isBlank()) return fail("短信渠道尚未配置");
        String code=String.format(Locale.ROOT,"%06d",RANDOM.nextInt(1000000));
        record Delivery(long uid, String digest) {}
        Delivery delivery=tx.execute(s -> {
            Long id=lockPhone(input.phone());
            if(id==null) return null;
            if(db.queryForObject("SELECT COUNT(*) FROM joker_phone_challenge WHERE uid=? AND issued_at>DATE_SUB(NOW(),INTERVAL 60 SECOND)",Integer.class,id)>0) return null;
            String digest=HASH.encode(code);
            db.update("INSERT INTO joker_phone_challenge(uid,code_hash,issued_at) VALUES(?,?,NOW()) ON DUPLICATE KEY UPDATE code_hash=VALUES(code_hash),issued_at=VALUES(issued_at),failures=0",id,digest);
            return new Delivery(id,digest);
        });
        if(delivery!=null){
            try{
                provider.sendSms(input.phone(),template,key,code);
            } catch(Exception e){
                if(e instanceof InterruptedException) Thread.currentThread().interrupt();
                db.update("UPDATE joker_phone_challenge SET failures=5 WHERE uid=? AND code_hash=?",delivery.uid(),delivery.digest());
                return fail("短信发送失败，请稍后重试");
            }
        }
        return ok("如该手机号已注册，请查收短信");
    }

    @PostMapping(value="/phone/changePassword",consumes="application/json")
    public Response change(@RequestBody Phone input){return replace(input,false);}
    @PostMapping(value="/phone/resetPassword",consumes="application/json")
    public Response reset(@RequestBody Phone input){return replace(input,true);}

    private Response replace(Phone input,boolean reset){
        String password=input.newPassword();
        if(!validPhone(input.phone()) || password==null || password.isBlank() || password.getBytes(StandardCharsets.UTF_8).length<8 || password.getBytes(StandardCharsets.UTF_8).length>64)
            return fail("请核对手机号，新密码须为 8 至 64 字节");
        return tx.execute(s -> {
            Long uid=lockPhone(input.phone());
            if(uid==null) return fail("手机号或验证信息无效");
            if(reset){
                var codes=db.queryForList("SELECT code_hash FROM joker_phone_challenge WHERE uid=? AND failures<5 AND issued_at>DATE_SUB(NOW(),INTERVAL 5 MINUTE) FOR UPDATE",String.class,uid);
                if(codes.isEmpty() || input.code()==null || !input.code().matches("[0-9]{6}")) return fail("验证码无效或已过期");
                if(!HASH.matches(input.code(),codes.getFirst())){
                    db.update("UPDATE joker_phone_challenge SET failures=failures+1 WHERE uid=?",uid);
                    return fail("验证码无效或已过期");
                }
            } else if(!PhonePasswords.matches(input.oldPassword(),db.queryForObject("SELECT password FROM t_user WHERE userid=?",String.class,uid))) return fail("手机号或验证信息无效");
            db.update("UPDATE t_user SET password=? WHERE userid=?",PhonePasswords.encode(password),uid);
            db.update("DELETE FROM joker_phone_challenge WHERE uid=?",uid);
            var cache=CacheManager.getCache();
            try{cache.del("TOKEN_"+uid);}finally{CacheManager.releaseCache(cache);}
            return ok("密码已更新");
        });
    }

    @PostMapping(value="/wechat/login",consumes="application/json")
    public Response wechat(@RequestBody Wechat input){
        channels.requireOpen("wechatLogin");
        String app=env.getProperty("weixin.AppId",""),secret=env.getProperty("weixin.appsecret","");
        if(app.isBlank()||secret.isBlank()) return fail("微信渠道尚未配置");
        if(input.code()==null || !input.code().matches("[a-zA-Z0-9_-]{4,256}"))return fail("微信授权码无效");
        String open;
        try{
            open=provider.openId(app,secret,input.code());
            if(open==null || !open.matches("[a-zA-Z0-9_-]{8,128}")) return fail("微信授权未通过");
        }catch(Exception e){if(e instanceof InterruptedException)Thread.currentThread().interrupt();return fail("微信服务暂不可用");}
        return tx.execute(s->{
            channels.requireOpen("wechatLogin");
            db.update("INSERT INTO joker_wechat_account(app_id,open_id) VALUES(?,?) ON DUPLICATE KEY UPDATE open_id=VALUES(open_id)",app,open);
            Long uid=db.queryForObject("SELECT uid FROM joker_wechat_account WHERE app_id=? AND open_id=? FOR UPDATE",Long.class,app,open);
            if(uid==null){
                var existing=db.queryForList("SELECT userid FROM t_user WHERE BINARY wechat=? AND deprecated=0",Long.class,open);
                if(existing.size()>1) return fail("此微信账号需要人工核对");
                uid=existing.isEmpty()?players.createWechatPlayer():existing.getFirst();
                db.update("UPDATE joker_wechat_account SET uid=? WHERE app_id=? AND open_id=?",uid,app,open);
            }
            try{
                users.lockUser(uid);
                var user=users.findById(uid);
                if(user==null || !Integer.valueOf(0).equals(user.getDeprecated())) return fail("账号不可用");
                var session=sessions.finishLogin(user,input.device()==null?3:input.device(),null,null,null);
                return ok(Map.of("userId",uid,"token",session.getToken(),"nickName",Objects.toString(user.getNickName(),"微信玩家")));
            }catch(Exception e){s.setRollbackOnly();return fail("账号无法登录");}
        });
    }
}
