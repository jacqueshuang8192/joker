package com.j.joker.utils;

import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.http.HttpStatus;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.server.ResponseStatusException;

/**
 * 进程内轻量滑动窗口限流器（带过期淘汰与饱和 fail-closed 容量保护），供公开认证、注册、短信与支付下单入口共用。
 * 绝不执行全表 clear()，避免高基数未认证流量冲刷掉活跃 IP/账号的限流窗口。
 */
public final class RateLimiter {
    static final int MAX_BUCKETS = 20_000;
    private static final long PRUNE_INTERVAL_MS = 10_000L;

    private static final class Bucket {
        final Deque<Long> calls = new ArrayDeque<>();
        volatile long windowMs;

        Bucket(long windowMs) {
            this.windowMs = windowMs;
        }
    }

    private static final ConcurrentHashMap<String, Bucket> BUCKETS = new ConcurrentHashMap<>();
    private static final AtomicLong LAST_PRUNE_MS = new AtomicLong(0L);

    private RateLimiter() {}

    public static String clientIp(HttpServletRequest req) {
        if (req == null) return "unknown";
        String addr = req.getRemoteAddr();
        if (addr == null || addr.isBlank()) return "unknown";
        addr = addr.trim();
        return addr.length() > 45 ? addr.substring(0, 45) : addr;
    }

    /** 从当前 Spring 请求上下文获取规范化后的客户端 IP（无请求上下文时返回 null）。 */
    public static String currentRequestIp() {
        var attrs = RequestContextHolder.getRequestAttributes();
        if (!(attrs instanceof ServletRequestAttributes sra)) return null;
        String ip = clientIp(sra.getRequest());
        return "unknown".equals(ip) ? null : ip;
    }

    private static void pruneExpired(long now, boolean force) {
        long prev = LAST_PRUNE_MS.get();
        if (!force && now - prev < PRUNE_INTERVAL_MS) return;
        if (!LAST_PRUNE_MS.compareAndSet(prev, now)) return;
        BUCKETS.entrySet().removeIf(e -> {
            Bucket b = e.getValue();
            synchronized (b.calls) {
                long w = b.windowMs;
                while (!b.calls.isEmpty() && now - b.calls.peekFirst() > w) {
                    b.calls.pollFirst();
                }
                return b.calls.isEmpty();
            }
        });
    }

    public static boolean tryAcquire(String key, int maxCalls, long windowMs) {
        if (key == null || key.isBlank() || maxCalls <= 0 || windowMs <= 0) return true;
        long now = System.currentTimeMillis();
        Bucket bucket = BUCKETS.get(key);
        if (bucket == null) {
            if (BUCKETS.size() >= MAX_BUCKETS) {
                pruneExpired(now, false);
                if (BUCKETS.size() >= MAX_BUCKETS) {
                    // 仅当距上次清理已逾间隔时强制清理一次；若活跃桶仍满则 fail-closed 拒绝新键，严禁清空已有活跃窗口
                    pruneExpired(now, now - LAST_PRUNE_MS.get() >= PRUNE_INTERVAL_MS);
                    if (BUCKETS.size() >= MAX_BUCKETS) {
                        return false;
                    }
                }
            }
            bucket = BUCKETS.computeIfAbsent(key, k -> new Bucket(windowMs));
        }
        if (windowMs > bucket.windowMs) {
            bucket.windowMs = windowMs;
        }
        synchronized (bucket.calls) {
            while (!bucket.calls.isEmpty() && now - bucket.calls.peekFirst() > windowMs) {
                bucket.calls.pollFirst();
            }
            if (bucket.calls.size() >= maxCalls) {
                return false;
            }
            bucket.calls.addLast(now);
            return true;
        }
    }

    public static void check(String scope, HttpServletRequest req, String subject, int ipLimit, int subjectLimit, long windowMs, String message) {
        String ip = clientIp(req);
        if (!tryAcquire(scope + ":ip:" + ip, ipLimit, windowMs)) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, message);
        }
        if (subject != null && !subject.isBlank() && subjectLimit > 0) {
            if (!tryAcquire(scope + ":sub:" + Objects.toString(subject, "").trim().toLowerCase(java.util.Locale.ROOT), subjectLimit, windowMs)) {
                throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, message);
            }
        }
    }

    public static boolean allow(String scope, HttpServletRequest req, String subject, int ipLimit, int subjectLimit, long windowMs) {
        String ip = clientIp(req);
        if (!tryAcquire(scope + ":ip:" + ip, ipLimit, windowMs)) return false;
        if (subject != null && !subject.isBlank() && subjectLimit > 0) {
            return tryAcquire(scope + ":sub:" + subject.trim().toLowerCase(java.util.Locale.ROOT), subjectLimit, windowMs);
        }
        return true;
    }
}
