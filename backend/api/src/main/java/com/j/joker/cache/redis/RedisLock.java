package com.j.joker.cache.redis;

import com.j.joker.cache.CacheManager;
import com.j.joker.cache.ICache;
import org.springframework.stereotype.Service;

import java.util.Random;

/**
 * Created by yrou on 3/21/2016.
 */
public class RedisLock implements AutoCloseable {
    /** 加锁标志 */
    public static final String LOCKED = "TRUE";
    /** 毫秒与毫微秒的换算单位 1毫秒 = 1000000毫微秒 */
    public static final long MILLI_NANO_CONVERSION = 1000 * 1000L;
    /** 默认超时时间（毫秒） */
    public static final long DEFAULT_TIME_OUT = 1000;

    /** 锁的超时时间（秒），过期删除 */
    public static final int EXPIRE = 3 * 60;

    private final String key;
    private final String ownerToken = java.util.UUID.randomUUID().toString();
    /** 仅当当前实例真正持有该锁时才允许释放，防止超时线程误删他人持有的活跃锁。 */
    private boolean locked = false;

    /**
     * This creates a RedisLock
     * @param key key
     */
    public RedisLock(String key) {
        this.key = key + "_lock";
    }

    /**
     * 加锁
     * 应该以：
     * lock();
     * try {
     *      doSomething();
     * } finally {
     *      unlock()；
     * }
     * 的方式调用
     * @param timeout 超时时间
     * @return 成功或失败标志
     */
    public boolean lock(long timeout) {
        return lock(timeout, EXPIRE);
    }

    /**
     * 加锁
     * 应该以：
     * lock();
     * try {
     *      doSomething();
     * } finally {
     *      unlock()；
     * }
     * 的方式调用
     * @param timeout 超时时间
     * @param expire 锁的超时时间（秒），过期删除
     * @return 成功或失败标志
     */
    public boolean lock(long timeout, int expire) {
        long nano = System.nanoTime();
        timeout *= MILLI_NANO_CONVERSION;
        ICache cache = null;
        try {
            cache = CacheManager.getCache();
            while ((System.nanoTime() - nano) < timeout) {
                if (cache.setNxEx(this.key, this.ownerToken, expire)) {
                    this.locked = true;
                    return true;
                }
                // 短暂休眠，避免出现活锁
                Thread.sleep(3, java.util.concurrent.ThreadLocalRandom.current().nextInt(500));
            }
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            throw new RuntimeException("Locking interrupted", ie);
        } catch (Exception e) {
            throw new RuntimeException("Locking error", e);
        } finally {
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }
        return false;
    }

    /**
     * 加锁
     * 应该以：
     * lock();
     * try {
     *      doSomething();
     * } finally {
     *      unlock()；
     * }
     * 的方式调用
     * @return 成功或失败标志
     */
    public boolean lock() {
        return lock(DEFAULT_TIME_OUT);
    }

    /**
     * 解锁
     * 无论是否加锁成功，都需要调用unlock
     * 应该以：
     * lock();
     * try {
     *      doSomething();
     * } finally {
     *      unlock()；
     * }
     * 的方式调用
     */
    public void unlock() {
        if (!this.locked) {
            return;
        }
        ICache cache = null;
        try {
            cache = CacheManager.getCache();
            cache.delIfEquals(this.key, this.ownerToken);
        } finally {
            this.locked = false;
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }
    }

    @Override
    public void close() {
        unlock();
    }
}
