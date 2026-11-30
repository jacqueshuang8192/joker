package com.j.joker.controller.common;

import com.j.joker.interceptor.PlayerSessionRequired;
import java.util.List;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import redis.clients.jedis.JedisPool;

@RestController
public class PlayerLogoutController {
    private final JedisPool pool;

    public PlayerLogoutController(JedisPool pool) {
        this.pool = pool;
    }

    @PlayerSessionRequired
    @PostMapping("/playerUser/logout")
    public void logout(@RequestParam String XYUid, @RequestParam String XYToken) {
        // 校验与撤销放在同一条 Redis 操作，迟到的退出请求不能注销新登录。
        try (var jedis = pool.getResource()) {
            jedis.eval("if redis.call('hget', KEYS[1], 'token') == ARGV[1] then return redis.call('del', KEYS[1]) end return 0",
                    List.of("TOKEN_" + XYUid), List.of(XYToken));
        }
    }
}
