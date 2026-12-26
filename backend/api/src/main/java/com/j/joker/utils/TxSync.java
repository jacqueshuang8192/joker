package com.j.joker.utils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 事务提交后副作用同步与常量时间摘要比较工具。
 * 用于避免在 Spring 事务未提交前提前写入/失效 Redis 缓存，以及统一防时序侧信道签名校验。
 */
public final class TxSync {
    private static final Logger LOG = LoggerFactory.getLogger(TxSync.class);

    private TxSync() {}

    /** 在当前事务提交成功后执行回调；若当前无活跃事务同步，则立即执行。 */
    public static void afterCommit(Runnable action) {
        if (action == null) return;
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    try {
                        action.run();
                    } catch (RuntimeException e) {
                        LOG.warn("事务提交后回调执行失败 [{}]", e.getClass().getSimpleName(), e);
                    }
                }
            });
        } else {
            action.run();
        }
    }

    /** 在当前事务未提交（回滚或未知状态）时执行补偿动作；用于原子预扣 Redis 后的失败退款。 */
    public static void afterRollback(Runnable action) {
        if (action == null) return;
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    if (status != STATUS_COMMITTED) {
                        try {
                            action.run();
                        } catch (RuntimeException e) {
                            LOG.warn("事务回滚补偿回调执行失败 [{}]", e.getClass().getSimpleName(), e);
                        }
                    }
                }
            });
        }
    }

    /** 忽略大小写的常量时间摘要对比，防止支付回调签名时序探测与空指针异常。 */
    public static boolean constantTimeEqualsIgnoreCase(String expected, String actual) {
        if (expected == null || actual == null) return false;
        byte[] a = expected.toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8);
        byte[] b = actual.toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(a, b);
    }

    /** 区分大小写的常量时间摘要对比。 */
    public static boolean constantTimeEquals(String expected, String actual) {
        if (expected == null || actual == null) return false;
        byte[] a = expected.getBytes(StandardCharsets.UTF_8);
        byte[] b = actual.getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(a, b);
    }
}
