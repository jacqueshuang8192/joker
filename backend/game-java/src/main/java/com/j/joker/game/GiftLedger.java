package com.j.joker.game;

import com.j.joker.game.rooms.infrastructure.GiftLock;
import com.mybatisflex.core.row.Row;
import io.netty.buffer.ByteBuf;
import static com.j.joker.game.GameSql.field;
import static com.j.joker.game.GameSql.select;
import static com.mybatisflex.core.query.QueryMethods.now;
import redis.clients.jedis.Jedis;
import java.sql.*;
import java.util.UUID;
import java.nio.charset.StandardCharsets;

/** data 串行处理钱包命令。玩家余额、赠送记录和待同步标志同时提交。 */
final class GiftLedger {
    private GiftLedger() {}

    /** 读取指定分表数值列的上界，兼容旧库 INT(11) 与已扩容 BIGINT 列，防止上溢截断或 SQL 报错。 */
    static long columnLimit(ResultSetMetaData meta, int columnIndex) throws SQLException {
        return meta.getColumnType(columnIndex) == Types.INTEGER
                ? (meta.isSigned(columnIndex) ? Integer.MAX_VALUE : 0xffffffffL)
                : Long.MAX_VALUE;
    }

    static long columnLimit(Connection db, String table, String column) throws SQLException {
        try (var q = GameSql.prepare(db, select(table, column).limit(0));
             var rs = q.executeQuery()) {
            return columnLimit(rs.getMetaData(), 1);
        }
    }

    static long moneyColumnLimit(Connection db, String table) throws SQLException {
        return columnLimit(db, table, "money");
    }

    static int transfer(GameSettings.Database database, DataGame game, Jedis redis, ByteBuf in) throws SQLException {
        int sender = in.readInt(), recipient = in.readInt(), count = in.readInt();
        String request = DataPacket.string(in);
        String remark = in.readCharSequence(in.readableBytes(), StandardCharsets.UTF_8).toString();
        if (sender <= 0 || recipient <= 0 || sender == recipient || count <= 0 || remark.length()>255
                || !request.matches("[a-zA-Z0-9_-]{8,64}")) return 1;
        try (var db = database.connect()) {
            try (var q = GameSql.prepare(db, select("t_gift_room_card", "to_user_id", "roomcard_num", "remark")
                    .where(field("user_id").eq(sender)).and(field("request_id").eq(request)))) {
                try (var rs=q.executeQuery()) {
                    if (rs.next()) return rs.getInt(1)==recipient && rs.getInt(2)==count && remark.equals(rs.getString(3)) ? 5 : 1;
                }
            }
            String owner = UUID.randomUUID().toString();
            if (!GiftLock.acquire(redis,sender,owner)) return 2;
            boolean committed = false;
            try {
                db.setAutoCommit(false);
                long from=0, to=0, maxFrom=0, maxTo=0;
                for (int uid : new int[]{Math.min(sender,recipient),Math.max(sender,recipient)}) {
                    String table = "bullfight_gameinfo"+Math.floorMod(uid,database.shards);
                    try (var q = GameSql.prepare(db, select(table, "money").where(field("mid").eq(uid)).forUpdate())) {
                        try (var rs=q.executeQuery()) {
                            if (!rs.next()) return 3;
                            var player = game.find(redis,uid);
                            if (player == null) return 3;
                            long dbMoney = rs.getLong(1);
                            // 旧库的 money 为 INT，也兼容已有业务库加宽后的 BIGINT。
                            long limit = columnLimit(rs.getMetaData(), 1);
                            if (uid==sender) { from=dbMoney; maxFrom=limit; }
                            else { to=dbMoney; maxTo=limit; }
                        }
                    }
                }
                if (from<count || from-count>maxFrom || to<0 || to>maxTo-count) return 4;
                for (int uid : new int[]{sender,recipient}) {
                    String table="bullfight_gameinfo"+Math.floorMod(uid,database.shards);
                    GameSql.update(db, table, Row.of("money", uid == sender ? from - count : to + count), field("mid").eq(uid));
                }
                GameSql.insert(db, "t_gift_room_card", Row.of("user_id", sender).set("to_user_id", recipient)
                        .set("roomcard_num", count).set("type", 1).set("remark", remark).set("create_time", now())
                        .set("request_id", request).set("money_after", from - count)
                        .set("recipient_after", to + count).set("projected", 0));
                if (!owner.equals(redis.get(GiftLock.key(sender)))) return 2;
                db.commit();
                committed = true;
                return 0;
            } catch (Throwable failure) {
                try { db.rollback(); } catch (Throwable rb) { failure.addSuppressed(rb); }
                throw failure;
            } finally {
                if (!committed) {
                    try { db.rollback(); } catch (Throwable ignored) {}
                }
                try { GiftLock.release(redis, sender, owner); } catch (RuntimeException ignored) {}
            }
        }
    }

    static void project(DataGame game, Jedis redis, Connection db) throws SQLException {
        try (var q=GameSql.prepare(db, select("t_gift_room_card", "id", "user_id", "to_user_id", "money_after", "recipient_after")
                .where(field("projected").eq(0)).orderBy(field("id").asc()));
             var rs=q.executeQuery()) {
            while (rs.next()) {
                int sender=rs.getInt(2), recipient=rs.getInt(3);
                redis.eval("""
                        if redis.call('EXISTS',KEYS[1]) == 1 then redis.call('HSET',KEYS[1],'MONEY',ARGV[1]) end
                        if redis.call('EXISTS',KEYS[2]) == 1 then redis.call('HSET',KEYS[2],'MONEY',ARGV[2]) end
                        """,java.util.List.of("MEMDATA_"+sender,"MEMDATA_"+recipient),
                            java.util.List.of(rs.getString(4),rs.getString(5)));
                game.players.remove(sender);
                game.players.remove(recipient);
                GameSql.update(db, "t_gift_room_card", Row.of("projected", 1), field("id").eq(rs.getLong(1)));
            }
        }
    }
}
