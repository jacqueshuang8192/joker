package com.j.joker.operations;

import com.j.joker.datasource.FlexStore;
import com.j.joker.mapper.PlayerIdentityMapper;
import com.mybatisflex.core.query.QueryCondition;
import com.mybatisflex.core.row.Row;
import java.sql.Timestamp;
import java.util.List;
import org.springframework.stereotype.Repository;

import static com.j.joker.datasource.FlexStore.field;
import static com.j.joker.datasource.FlexStore.select;
import static com.mybatisflex.core.query.QueryMethods.now;
import static com.mybatisflex.core.query.QueryMethods.number;
import static com.mybatisflex.core.query.QueryMethods.secToTime;
import static com.mybatisflex.core.query.QueryMethods.subTime;

/** 手机验证码、微信绑定和第三方微信授权流沿用玩家登录事务，行锁由外层事务持有至提交。 */
@Repository
public class PlayerIdentityStore {
    private static final String CHALLENGE = "joker_phone_challenge";
    private static final String WECHAT = "joker_wechat_account";
    private static final String RELAY_FLOW = "joker_wechat_relay_flow";
    private final FlexStore db;
    private final PlayerIdentityMapper bindings;

    public record RelayFlow(
            String flowId,
            String state,
            byte[] pollTokenHash,
            String purpose,
            Long bindUid,
            int device,
            String clientId,
            String verifier,
            String authorizeUrl,
            String status,
            String resultSub,
            String resultNickname,
            String resultAvatar,
            String errorMessage,
            boolean expired) {}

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

    Long findWechatAccount(String app, String openId) {
        var rows = db.rows(select(WECHAT, "uid").where(wechatAccount(app, openId)));
        return rows.isEmpty() ? null : rows.getFirst().getLong("uid");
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

    public boolean hasWechatBinding(long uid) {
        if (db.count(select(WECHAT, "uid").where(field("uid").eq(uid))) > 0) return true;
        var rows = db.rows(select("t_user", "wechat").where(field("userid").eq(uid)));
        if (rows.isEmpty()) return false;
        String legacy = rows.getFirst().getString("wechat");
        return legacy != null && !legacy.isBlank();
    }

    boolean hasWechatBindingForUpdate(long uid) {
        if (!db.rows(select(WECHAT, "uid").where(field("uid").eq(uid)).forUpdate()).isEmpty()) return true;
        var rows = db.rows(select("t_user", "wechat").where(field("userid").eq(uid)));
        if (rows.isEmpty()) return false;
        String legacy = rows.getFirst().getString("wechat");
        return legacy != null && !legacy.isBlank();
    }

    /**
     * 运营客服解除玩家微信绑定（同步清除 joker_wechat_account 关联与 t_user.wechat 旧字段）。
     * 调用方需在同一事务中持有行锁并记录审计日志。
     */
    public boolean unbindWechat(long uid) {
        var userRows = db.rows(select("t_user", "userid", "wechat").where(field("userid").eq(uid)).forUpdate());
        if (userRows.isEmpty()) return false;
        String legacy = userRows.getFirst().getString("wechat");
        boolean hadLegacy = legacy != null && !legacy.isBlank();
        var boundRows = db.rows(select(WECHAT, "app_id", "open_id").where(field("uid").eq(uid)).forUpdate());
        boolean hadModern = !boundRows.isEmpty();
        if (hadModern) {
            db.update(WECHAT, new Row().setRaw("uid", "NULL"), field("uid").eq(uid));
        }
        if (hadLegacy) {
            db.update("t_user", Row.of("wechat", ""), field("userid").eq(uid));
        }
        if (hadModern || hadLegacy) {
            Runnable evict = () -> {
                var cache = com.j.joker.cache.CacheManager.getCache();
                try {
                    if (cache != null) cache.del(com.j.joker.constants.Constants.PLAYER_ + uid);
                } finally {
                    com.j.joker.cache.CacheManager.releaseCache(cache);
                }
            };
            if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
                org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                        new org.springframework.transaction.support.TransactionSynchronization() {
                            @Override
                            public void afterCommit() {
                                evict.run();
                            }
                        });
            } else {
                evict.run();
            }
        }
        return hadModern || hadLegacy;
    }

    void createRelayFlow(
            String flowId,
            String state,
            byte[] pollTokenHash,
            String purpose,
            Long bindUid,
            int device,
            String clientId,
            String verifier,
            String authorizeUrl,
            int expiresInSeconds) {
        int clamped = Math.max(60, Math.min(900, expiresInSeconds));
        db.insert(RELAY_FLOW, Row.of("flow_id", flowId)
                .set("state", state)
                .set("poll_token_hash", pollTokenHash)
                .set("purpose", purpose)
                .set("bind_uid", bindUid)
                .set("device", device)
                .set("client_id", clientId)
                .set("verifier", verifier)
                .set("authorize_url", authorizeUrl)
                .set("status", "pending")
                .setRaw("expires_at", "DATE_ADD(NOW(), INTERVAL " + clamped + " SECOND)"));
    }

    void pruneExpiredRelayFlows() {
        db.delete(RELAY_FLOW, field("expires_at").le(subTime(now(), secToTime(number(300)))));
    }

    private static final String[] FLOW_COLUMNS = {
            "flow_id", "state", "poll_token_hash", "purpose", "bind_uid", "device",
            "client_id", "verifier", "authorize_url", "status",
            "result_sub", "result_nickname", "result_avatar", "error_message", "expires_at"
    };

    private RelayFlow toRelayFlow(Row row) {
        boolean expired = row.getInt("is_expired", 0) != 0;
        if (row.get("is_expired") == null) {
            Timestamp expires = row.getTimestamp("expires_at");
            expired = expires != null && expires.getTime() <= System.currentTimeMillis();
        }
        Object hashObj = row.get("poll_token_hash");
        byte[] hash = hashObj instanceof byte[] bytes ? bytes : new byte[0];
        return new RelayFlow(
                row.getString("flow_id"),
                row.getString("state"),
                hash,
                row.getString("purpose"),
                row.getLong("bind_uid"),
                row.getInt("device", 1),
                row.getString("client_id"),
                row.getString("verifier"),
                row.getString("authorize_url"),
                row.getString("status"),
                row.getString("result_sub"),
                row.getString("result_nickname"),
                row.getString("result_avatar"),
                row.getString("error_message"),
                expired);
    }

    private static com.mybatisflex.core.query.QueryWrapper selectFlow() {
        return select(RELAY_FLOW, FLOW_COLUMNS)
                .select(new com.mybatisflex.core.query.RawQueryColumn("(expires_at <= NOW())").as("is_expired"));
    }

    RelayFlow lockPendingRelayByState(String state) {
        var rows = db.rows(selectFlow()
                .where(field("state").eq(state))
                .and(field("status").eq("pending"))
                .and(field("expires_at").gt(now()))
                .forUpdate());
        return rows.isEmpty() ? null : toRelayFlow(rows.getFirst());
    }

    RelayFlow lockRelayById(String flowId) {
        var rows = db.rows(selectFlow()
                .where(field("flow_id").eq(flowId))
                .forUpdate());
        return rows.isEmpty() ? null : toRelayFlow(rows.getFirst());
    }

    RelayFlow findRelayById(String flowId) {
        var rows = db.rows(selectFlow()
                .where(field("flow_id").eq(flowId)));
        return rows.isEmpty() ? null : toRelayFlow(rows.getFirst());
    }

    void markRelayExchanging(String flowId) {
        db.update(RELAY_FLOW, Row.of("status", "exchanging"), field("flow_id").eq(flowId));
    }

    void markRelayAuthorized(String flowId, String sub, String nickname, String avatar) {
        db.update(RELAY_FLOW,
                Row.of("status", "authorized")
                        .set("result_sub", sub)
                        .set("result_nickname", nickname == null ? "" : nickname)
                        .set("result_avatar", avatar == null ? "" : avatar)
                        .setRaw("expires_at", "DATE_ADD(NOW(), INTERVAL 180 SECOND)"),
                field("flow_id").eq(flowId));
    }

    void markRelayFailed(String flowId, String errorMessage) {
        String msg = errorMessage == null ? "微信授权未完成" : errorMessage;
        if (msg.length() > 250) msg = msg.substring(0, 250);
        db.update(RELAY_FLOW,
                Row.of("status", "failed").set("error_message", msg),
                field("flow_id").eq(flowId));
    }

    void markRelayCompleted(String flowId) {
        db.update(RELAY_FLOW, Row.of("status", "completed"), field("flow_id").eq(flowId));
    }
}
