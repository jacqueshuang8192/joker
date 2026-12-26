package com.j.joker.mapper;

import com.j.joker.model.UsernameCredential;
import com.mybatisflex.core.BaseMapper;
import com.mybatisflex.core.query.QueryWrapper;
import com.mybatisflex.core.update.UpdateWrapper;

public interface UsernameCredentialMapper extends BaseMapper<UsernameCredential> {
    record Credential(long userId, String passwordHash, byte[] recoveryHash) {}

    default Credential find(String username) {
        if (username == null) return null;
        var row =
                selectOneByQuery(
                        QueryWrapper.create()
                                .where(UsernameCredential::getUsername)
                                .eq(username));
        return row == null
                ? null
                : new Credential(row.getUserId(), row.getPasswordHash(), row.getRecoveryHash());
    }

    default Credential lock(String username) {
        if (username == null) return null;
        // 同一账号的登录、改密与恢复码轮换共用此行锁，直至调用方的事务结束。
        var row =
                selectOneByQuery(
                        QueryWrapper.create()
                                .where(UsernameCredential::getUsername)
                                .eq(username)
                                .forUpdate());
        return row == null
                ? null
                : new Credential(row.getUserId(), row.getPasswordHash(), row.getRecoveryHash());
    }

    default void insert(String username, long userId, String hash, byte[] recovery) {
        insertWithPk(new UsernameCredential(username, userId, hash, recovery));
    }

    default void enroll(long userId, byte[] recovery) {
        var change =
                UpdateWrapper.of(UsernameCredential.class)
                        .set(UsernameCredential::getRecoveryHash, recovery);
        updateByQuery(
                change.toEntity(),
                QueryWrapper.create().where(UsernameCredential::getUserId).eq(userId));
    }

    default void replace(long userId, String hash, byte[] recovery) {
        var change =
                UpdateWrapper.of(UsernameCredential.class)
                        .set(UsernameCredential::getPasswordHash, hash)
                        .set(UsernameCredential::getRecoveryHash, recovery);
        updateByQuery(
                change.toEntity(),
                QueryWrapper.create().where(UsernameCredential::getUserId).eq(userId));
    }

    default int countByName(String username) {
        if (username == null) return 0;
        return Math.toIntExact(
                selectCountByQuery(
                        QueryWrapper.create().where(UsernameCredential::getUsername).eq(username)));
    }

    default String findUsernameByUserId(long userId) {
        var row =
                selectOneByQuery(
                        QueryWrapper.create()
                                .where(UsernameCredential::getUserId)
                                .eq(userId));
        return row == null ? null : row.getUsername();
    }

    default Credential lockByUserId(long userId) {
        var row =
                selectOneByQuery(
                        QueryWrapper.create()
                                .where(UsernameCredential::getUserId)
                                .eq(userId)
                                .forUpdate());
        return row == null
                ? null
                : new Credential(row.getUserId(), row.getPasswordHash(), row.getRecoveryHash());
    }
}
