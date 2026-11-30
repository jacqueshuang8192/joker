package com.j.joker.operations;

import com.j.joker.datasource.FlexStore;
import com.j.joker.mapper.PlayerIdentityMapper;
import com.mybatisflex.core.query.QueryCondition;
import com.mybatisflex.core.row.Row;
import java.util.List;
import org.springframework.stereotype.Repository;

import static com.j.joker.datasource.FlexStore.field;
import static com.j.joker.datasource.FlexStore.select;
import static com.mybatisflex.core.query.QueryMethods.now;
import static com.mybatisflex.core.query.QueryMethods.number;
import static com.mybatisflex.core.query.QueryMethods.secToTime;
import static com.mybatisflex.core.query.QueryMethods.subTime;

/** 手机验证码和微信绑定沿用玩家登录事务，行锁由外层事务持有至提交。 */
@Repository
class PlayerIdentityStore {
    private static final String CHALLENGE = "joker_phone_challenge";
    private static final String WECHAT = "joker_wechat_account";
    private final FlexStore db;
    private final PlayerIdentityMapper bindings;

    PlayerIdentityStore(FlexStore db, PlayerIdentityMapper bindings) {
        this.db = db;
        this.bindings = bindings;
    }

    Long lockPhone(String phone) {
        var rows = db.rows(select("t_user", "userid").where(field("account").eq(phone))
                .and(field("phone").eq(phone)).and(field("deprecated").eq(0)).forUpdate());
        return rows.size() == 1 ? rows.getFirst().getLong("userid") : null;
    }

    private static QueryCondition issuedWithin(long uid, int seconds) {
        // 与签发时使用同一数据库时钟，避免多台 API 主机的时间偏差。
        return field("uid").eq(uid).and(field("issued_at").gt(subTime(now(), secToTime(number(seconds)))));
    }

    boolean recentlyIssued(long uid) {
        return db.count(select(CHALLENGE, "uid").where(issuedWithin(uid, 60))) > 0;
    }

    void issueCode(long uid, String digest) {
        bindings.issueCode(uid, digest);
    }

    void invalidateDelivery(long uid, String digest) {
        db.update(CHALLENGE, Row.of("failures", 5), field("uid").eq(uid).and(field("code_hash").eq(digest)));
    }

    String lockActiveCode(long uid) {
        var rows = db.rows(select(CHALLENGE, "code_hash").where(issuedWithin(uid, 300))
                .and(field("failures").lt(5)).forUpdate());
        return rows.isEmpty() ? null : rows.getFirst().getString("code_hash");
    }

    void failedAttempt(long uid) {
        db.update(CHALLENGE, Row.of("failures", field("failures").add(1)), field("uid").eq(uid));
    }

    String password(long uid) {
        return db.one(select("t_user", "password").where(field("userid").eq(uid))).getString("password");
    }

    void changePassword(long uid, String encoded) {
        db.update("t_user", Row.of("password", encoded), field("userid").eq(uid));
        db.delete(CHALLENGE, field("uid").eq(uid));
    }

    private static QueryCondition wechatAccount(String app, String openId) {
        return field("app_id").eq(app).and(field("open_id").eq(openId));
    }

    Long lockWechatAccount(String app, String openId) {
        bindings.reserveWechat(app, openId);
        return db.one(select(WECHAT, "uid").where(wechatAccount(app, openId)).forUpdate()).getLong("uid");
    }

    List<Long> legacyWechatPlayers(String openId) {
        return bindings.legacyWechatPlayers(openId);
    }

    void bindWechat(String app, String openId, long uid) {
        db.update(WECHAT, Row.of("uid", uid), wechatAccount(app, openId));
    }
}
