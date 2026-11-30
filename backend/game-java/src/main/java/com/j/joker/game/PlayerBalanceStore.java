package com.j.joker.game;

import static com.j.joker.game.GameSql.*;
import static com.mybatisflex.core.query.QueryMethods.now;

import com.j.joker.game.wallet.RoomOwnerRebate;
import com.mybatisflex.core.row.Row;

import redis.clients.jedis.Jedis;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Map;

/** 单个 data 写入实例使用分表作为账本。待同步标记与账本在同一事务提交。 */
final class PlayerBalanceStore {
    private final GameSettings.Database database;
    private final short game;
    private boolean pending = true;

    PlayerBalanceStore(GameSettings.Database database, short game) {
        this.database = database;
        this.game = game;
    }

    private String table(int uid) {
        return "bullfight_gameinfo" + Math.floorMod(uid, database.shards);
    }

    DataGame.Player read(Connection db, int uid, boolean lock) throws SQLException {
        var query =
                select(table(uid), "money", "exp", "score", "wintimes", "losetimes", "chip")
                        .where(field("mid").eq(uid));
        if (lock) query.forUpdate();
        try (var q = prepare(db, query)) {
            try (var row = q.executeQuery()) {
                return row.next()
                        ? new DataGame.Player(
                                row.getLong(1),
                                row.getInt(2),
                                row.getInt(3),
                                row.getInt(4),
                                row.getInt(5),
                                row.getInt(6))
                        : null;
            }
        }
    }

    void settleChips(Connection db, int uid, int before, int after) throws SQLException {
        var wallet = read(db, uid, true);
        if (wallet == null || wallet.chips() != before)
            throw new SQLException("玩家筹码与开局记录不一致 " + uid);
        update(db, table(uid), Row.of("chip", after), field("mid").eq(uid));
        markPending(db, uid);
    }

    Map<String, Object> hallOperation(DataGame game, Jedis redis, io.netty.buffer.ByteBuf input)
            throws SQLException {
        int uid = input.readInt(),
                action = input.readInt(),
                a = input.readInt(),
                b = input.readInt();
        String key = DataPacket.string(input);
        if (input.isReadable() || uid <= 0 || !key.matches("[A-Za-z0-9_-]{1,64}"))
            return Map.of("error", "请求格式无效");
        try (var db = database.connect()) {
            db.setAutoCommit(false);
            try {
                boolean depositBlocked = action == 0 && game.rounds.held(uid);
                var result =
                        new HallWallet(db, redis, table(uid), uid)
                                .execute(action, a, b, key, depositBlocked);
                markPending(db, uid);
                db.commit();
                return result;
            } catch (IllegalArgumentException e) {
                db.rollback();
                return Map.of("error", e.getMessage());
            } catch (Exception e) {
                db.rollback();
                throw e;
            }
        }
    }

    private void markPending(Connection db, int uid) throws SQLException {
        try (var mark =
                mapped(
                        db,
                        "com.j.joker.game.PlayerBalanceStore.markPending",
                        Map.of("game", game, "uid", uid))) {
            mark.executeUpdate();
        }
        pending = true;
    }

    boolean save(int uid, DataGame.Player before, DataGame.Player after, GoldStore.Chips activity)
            throws SQLException {
        try (var db = database.connect()) {
            db.setAutoCommit(false);
            try {
                var current = read(db, uid, true);
                if (before == null) {
                    // 注册端可能先创建了空分表行。迟到的初始化不得覆盖已经发生的交易。
                    var empty = new DataGame.Player(0, 0, 0, 0, 0, 0);
                    if (current != null && !current.equals(empty) && !current.equals(after))
                        return false;
                    if (current == null) insert(db, table(uid), Row.of("mid", uid));
                } else if (!before.equals(current)) {
                    return false;
                }
                update(
                        db,
                        table(uid),
                        Row.of("money", after.money())
                                .set("exp", after.exp())
                                .set("score", after.score())
                                .set("wintimes", after.wins())
                                .set("losetimes", after.losses())
                                .set("chip", after.chips()),
                        field("mid").eq(uid));
                if (activity != null) GoldStore.updateChips(db, activity);
                markPending(db, uid);
                db.commit();
                return true;
            } catch (Exception failure) {
                db.rollback();
                throw failure;
            }
        }
    }

    record Purchase(boolean accepted, int chips, long money, boolean newlyApplied) {}

    Purchase buy(
            int uid,
            int activity,
            int wanted,
            int bring,
            String key,
            RoomOwnerRebate.Selection rebate,
            boolean held,
            DataGame.Player expected)
            throws SQLException {
        try (var db = database.connect()) {
            db.setAutoCommit(false);
            try {
                // 所有本账号购买先锁同一钱包行，再读取原回执，跨连接重试也只扣一次。
                var wallet = read(db, uid, true);
                if (wallet == null || !rebate.valid()) return new Purchase(false, 0, 0, false);
                var receipt =
                        select(
                                        "joker_chip_purchase",
                                        "activity",
                                        "wanted",
                                        "bring_amount",
                                        "accepted",
                                        "chips_after",
                                        "money_after",
                                        "rebate_activity",
                                        "rebate_owner",
                                        "expected_rebate_gold")
                                .where(field("game_id").eq(game))
                                .and(field("uid").eq(uid))
                                .and(field("request_id").eq(key));
                try (var q = prepare(db, receipt.forUpdate())) {
                    try (var row = q.executeQuery()) {
                        if (row.next()) {
                            if (row.getInt(1) != activity
                                    || row.getInt(2) != wanted
                                    || row.getInt(3) != bring
                                    || row.getInt(7) != rebate.activity()
                                    || row.getInt(8) != rebate.owner()
                                    || row.getInt(9) != rebate.gold())
                                return new Purchase(false, wallet.chips(), wallet.money(), false);
                            return new Purchase(
                                    row.getBoolean(4), row.getInt(5), row.getLong(6), false);
                        }
                    }
                }
                long cost = RoomOwnerRebate.purchaseCost(wanted);
                boolean accepted =
                        !held
                                && wanted > 0
                                && wallet.equals(expected)
                                && cost <= wallet.money()
                                && (long) wallet.chips() + wanted <= Integer.MAX_VALUE;
                RoomOwnerRebate.Quote quote = null;
                if (accepted && rebate.activity() > 0) {
                    quote = RoomOwnerRebate.quote(db, uid, wanted, rebate.activity(), true);
                    accepted = rebate.matches(quote) && RoomOwnerRebate.credit(db, quote);
                }
                if (accepted) {
                    wallet = wallet.balance(wallet.money() - cost, wallet.chips() + wanted);
                    update(
                            db,
                            table(uid),
                            Row.of("money", wallet.money()).set("chip", wallet.chips()),
                            field("mid").eq(uid));
                    GoldStore.updateChips(
                            db, new GoldStore.Chips(uid, activity, wallet.chips(), bring));
                    markPending(db, uid);
                }
                if (accepted || !key.startsWith("legacy:")) {
                    var values =
                            Row.of("game_id", game)
                                    .set("uid", uid)
                                    .set("request_id", key)
                                    .set("activity", activity)
                                    .set("wanted", wanted)
                                    .set("bring_amount", bring)
                                    .set("accepted", accepted)
                                    .set("chips_after", wallet.chips())
                                    .set("money_after", wallet.money())
                                    .set("rebate_activity", rebate.activity())
                                    .set("rebate_owner", rebate.owner())
                                    .set("expected_rebate_gold", rebate.gold())
                                    .set("fee_gold", accepted ? cost - wanted : 0)
                                    .set(
                                            "rebate_rate",
                                            accepted && quote != null ? quote.ratePercent() : 0)
                                    .set("rebate_gold", accepted ? rebate.gold() : 0)
                                    .set(
                                            "rebate_time",
                                            accepted && rebate.activity() > 0 ? now() : null);
                    insert(db, "joker_chip_purchase", values);
                }
                db.commit();
                return new Purchase(accepted, wallet.chips(), wallet.money(), accepted);
            } catch (Exception failure) {
                db.rollback();
                throw failure;
            }
        }
    }

    void recover(DataGame data, Jedis redis) throws SQLException {
        if (!pending) return;
        try (var db = database.connect();
                var q =
                        prepare(
                                db,
                                select("joker_player_cache_sync", "uid")
                                        .where(field("game_id").eq(game)))) {
            try (var rows = q.executeQuery()) {
                while (rows.next()) {
                    int uid = rows.getInt(1);
                    var player = read(db, uid, false);
                    if (player == null) throw new SQLException("待同步的玩家分表记录缺失 " + uid);
                    redis.hset(
                            "MEMDATA_" + uid,
                            Map.of(
                                    "MONEY",
                                    Long.toString(player.money()),
                                    "CHIPS",
                                    Integer.toString(player.chips()),
                                    "EXP",
                                    Integer.toString(player.exp()),
                                    "SCORE",
                                    Integer.toString(player.score()),
                                    "WIN",
                                    Integer.toString(player.wins()),
                                    "LOST",
                                    Integer.toString(player.losses())));
                    data.players.put(uid, player);
                    delete(
                            db,
                            "joker_player_cache_sync",
                            field("game_id").eq(game).and(field("uid").eq(uid)));
                }
            }
            pending = false;
        }
    }
}
