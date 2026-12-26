package com.j.joker.game;

import static com.j.joker.game.GameSql.*;
import static com.mybatisflex.core.query.QueryMethods.now;

import com.j.joker.game.rooms.infrastructure.RedisRoomAssignments;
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
                boolean depositBlocked = action == 0
                        && (game.rounds.held(uid)
                        || (game.hundred != null && game.hundred.holds(uid))
                        || RedisRoomAssignments.read(redis, uid) != null);
                var wallet = new HallWallet(db, redis, table(uid), uid);
                var result = wallet.execute(action, a, b, key, depositBlocked);
                if (read(db, uid, false) != null) {
                    markPending(db, uid);
                }
                db.commit();
                if (!wallet.migratedCardKeys().isEmpty()) {
                    try {
                        redis.hdel("PLAYER_ROOM_CARD", wallet.migratedCardKeys().toArray(String[]::new));
                    } catch (RuntimeException ignored) {
                        // joker_card_sql = 1 已持久化提交，后续读写均以 SQL 为准，缓存清理异常不影响账务正确性
                    }
                }
                if (action == 7) {
                    try {
                        redis.del("PLAYER_" + uid);
                    } catch (RuntimeException ignored) {
                        // 推荐人绑定已落库，档案缓存过期或下次读取时会自动重建
                    }
                }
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
            boolean committed = false;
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
                committed = true;
                return true;
            } finally {
                if (!committed) try { db.rollback(); } catch (SQLException ignored) {}
                try { db.setAutoCommit(true); } catch (SQLException ignored) {}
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
            boolean committed = false;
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
                long cost = wanted > 0 ? RoomOwnerRebate.purchaseCost(wanted) : 0L;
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
                                    .set("rebate_time", accepted ? now() : null);
                    insert(db, "joker_chip_purchase", values);
                }
                db.commit();
                committed = true;
                return new Purchase(accepted, wallet.chips(), wallet.money(), accepted);
            } finally {
                if (!committed) try { db.rollback(); } catch (SQLException ignored) {}
                try { db.setAutoCommit(true); } catch (SQLException ignored) {}
            }
        }
    }

    record Redemption(boolean accepted, int redeemedChips, int chipsAfter, long moneyAfter) {}

    /**
     * 幂等筹码兑回金币：支持按指定数量或全额（wanted == 0）兑回，并在同一分表事务内落盘回执。
     */
    Redemption redeem(
            int uid,
            int wanted,
            int rate,
            String key,
            boolean held,
            DataGame.Player expected)
            throws SQLException {
        if (rate <= 0 || rate > 10000 || wanted < 0) {
            return new Redemption(false, 0, 0, 0L);
        }
        try (var db = database.connect()) {
            db.setAutoCommit(false);
            try {
                var wallet = read(db, uid, true);
                if (wallet == null) {
                    db.rollback();
                    return new Redemption(false, 0, 0, 0L);
                }
                if (key != null && !key.isEmpty()) {
                    var existing =
                            select(
                                            "joker_chip_redemption",
                                            "wanted",
                                            "redeemed_chips",
                                            "accepted",
                                            "chips_after",
                                            "money_after")
                                    .where(field("game_id").eq(game))
                                    .and(field("uid").eq(uid))
                                    .and(field("request_id").eq(key))
                                    .forUpdate();
                    try (var q = prepare(db, existing);
                            var row = q.executeQuery()) {
                        if (row.next()) {
                            if (row.getInt(1) != wanted) {
                                db.rollback();
                                return new Redemption(false, 0, wallet.chips(), wallet.money());
                            }
                            db.commit();
                            return new Redemption(
                                    row.getBoolean(3),
                                    row.getInt(2),
                                    row.getInt(4),
                                    row.getLong(5));
                        }
                    }
                }
                long maxMoney = GiftLedger.moneyColumnLimit(db, table(uid));
                int redeemAmount = wanted == 0 ? wallet.chips() : wanted;
                long credit =
                        redeemAmount > 0
                                ? Math.multiplyExact((long) redeemAmount, (long) rate) / 1000L
                                : 0L;
                boolean accepted =
                        !held
                                && redeemAmount > 0
                                && redeemAmount <= wallet.chips()
                                && credit > 0
                                && credit <= maxMoney
                                && wallet.equals(expected)
                                && wallet.money() >= 0L
                                && wallet.money() <= maxMoney - credit;
                int redeemed = 0;
                if (accepted) {
                    redeemed = redeemAmount;
                    wallet =
                            wallet.balance(
                                    wallet.money() + credit, wallet.chips() - redeemAmount);
                    update(
                            db,
                            table(uid),
                            Row.of("money", wallet.money()).set("chip", wallet.chips()),
                            field("mid").eq(uid));
                    markPending(db, uid);
                }
                if (key != null && !key.isEmpty()) {
                    insert(
                            db,
                            "joker_chip_redemption",
                            Row.of("game_id", game)
                                    .set("uid", uid)
                                    .set("request_id", key)
                                    .set("wanted", wanted)
                                    .set("redeemed_chips", redeemed)
                                    .set("gold_credited", accepted ? credit : 0L)
                                    .set("accepted", accepted)
                                    .set("chips_after", wallet.chips())
                                    .set("money_after", wallet.money()));
                }
                db.commit();
                return new Redemption(accepted, redeemed, wallet.chips(), wallet.money());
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
                    if (player == null) {
                        // 仅涉及房卡或未初始化分表的新玩家不持有游戏分表缓存，清理残留同步标记防止阻塞 data 通道。
                        redis.del("MEMDATA_" + uid);
                        data.players.remove(uid);
                        delete(
                                db,
                                "joker_player_cache_sync",
                                field("game_id").eq(game).and(field("uid").eq(uid)));
                        continue;
                    }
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
