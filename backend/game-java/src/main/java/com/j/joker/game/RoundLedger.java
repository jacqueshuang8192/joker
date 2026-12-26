package com.j.joker.game;

import static com.j.joker.game.GameSql.field;
import static com.j.joker.game.GameSql.prepare;
import static com.j.joker.game.GameSql.select;
import static com.mybatisflex.core.query.QueryMethods.coalesce;
import static com.mybatisflex.core.query.QueryMethods.number;
import static com.mybatisflex.core.query.QueryMethods.sum;

import com.mybatisflex.core.query.QueryWrapper;
import com.mybatisflex.core.row.Row;
import lombok.RequiredArgsConstructor;
import com.j.joker.game.niuniu.domain.table.NiuNiuTable;
import com.j.joker.game.niuniu.application.history.RoundRecord;

import io.netty.buffer.ByteBuf;
import redis.clients.jedis.Jedis;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/** data 的单线程派发器串行处理整局结算与缓存补记。SQL 事务是整局入账边界。 */
@RequiredArgsConstructor
final class RoundLedger {
    private static final String SETTLEMENT = "joker_douniu_settlement";
    private static final String HOLD = "joker_douniu_side_hold";
    private static final String CHARGE = "joker_table_charge";
    private static final String DEBIT = "joker_douniu_club_debit";
    private static final String HISTORY = "t_free_game_round";
    private static final String MAPPER = "com.j.joker.game.RoundLedger.";

    record Balance(int uid, int before, int after) {
        String encode() { return uid + ":" + before + ":" + after; }
    }

    private final GameSettings.Database database;
    private final short gameId;
    private boolean needsRecovery = true;

    private record Hold(String round, int chips) {}
    private Hold hold(java.sql.Connection db, int uid) throws SQLException {
        try (var q = prepare(db, select(HOLD, "round_id", "before_chips").where(field("uid").eq(uid)))) {
            try (var rs = q.executeQuery()) { return rs.next() ? new Hold(rs.getString(1), rs.getInt(2)) : null; }
        }
    }

    boolean held(int uid) throws SQLException {
        try (var db = database.connect()) { return hold(db, uid) != null; }
    }

    private static boolean matchesCachedChips(String live, int expected) {
        try {
            return Integer.parseInt(live.trim()) == expected;
        } catch (NumberFormatException badCache) {
            return false;
        }
    }

    int reserve(DataGame game, Jedis redis, ByteBuf in) throws SQLException {
        String id = UUID.fromString(DataPacket.string(in)).toString();
        if (in.readableBytes() != 8) return 1;
        int uid = in.readInt(), before = in.readInt();
        if (uid <= 0 || before <= 0) return 1;
        try (var db = database.connect()) {
            db.setAutoCommit(false);
            try {
                Hold prior = hold(db, uid);
                if (prior != null) return prior.round.equals(id) && prior.chips == before ? 0 : 1;
                var player = game.find(redis, uid);
                if (player == null || player.chips() != before) return 1;
                String live = redis.hget("MEMDATA_" + uid, "CHIPS");
                if (live != null && !matchesCachedChips(live, before)) return 1;
                String table = "bullfight_gameinfo" + Math.floorMod(uid, database.shards);
                try (var q = prepare(db, select(table, "chip").where(field("mid").eq(uid)).forUpdate())) {
                    try (var rs = q.executeQuery()) { if (!rs.next() || rs.getInt(1) != before) return 1; }
                }
                try (var reserve = GameSql.mapped(db, MAPPER + "reserve",
                        Map.of("uid", uid, "round", id, "before", before))) {
                    int inserted = reserve.executeUpdate();
                    db.commit();
                    return inserted == 1 ? 0 : 1;
                }
            } catch (Exception failure) { db.rollback(); throw failure; }
        }
    }

    int settle(DataGame game, Jedis redis, ByteBuf in) throws SQLException {
        String id = UUID.fromString(DataPacket.string(in)).toString();
        int count = in.readInt();
        if (count < 2 || count > NiuNiuTable.MAX_SEATS || in.readableBytes() < 12 * count) return 1;
        var balances = new ArrayList<Balance>(count);
        var users = new HashSet<Integer>();
        long net = 0;
        for (int i = 0; i < count; i++) {
            var b = new Balance(in.readInt(), in.readInt(), in.readInt());
            if (b.uid <= 0 || b.before < 0 || b.after < 0 || !users.add(b.uid)) return 1;
            balances.add(b);
            net += (long) b.after - b.before;
        }
        RoundRecord record = null;
        if (in.isReadable()) {
            record = RoundRecord.parse(in.readCharSequence(in.readableBytes(), java.nio.charset.StandardCharsets.UTF_8).toString());
            if (record.activity() <= 0 || record.level() <= 0 || record.index() <= 0 || record.userinfos().size() != count) return 1;
            for (var seat : record.userinfos()) {
                if (!users.remove(seat.uid()) || balances.stream().noneMatch(b -> b.uid == seat.uid() && b.after - b.before == seat.score())) return 1;
            }
        }
        var side = record == null ? null : record.side();
        if (side != null) {
            var positions = new HashSet<String>();
            long exposure = 0;
            for (var bet : side.positions()) {
                if (bet.amount() < 1 || Math.abs((long)bet.delta()) != bet.amount()
                        || (balances.stream().noneMatch(b -> b.uid == bet.uid()) && !side.standingBalances().containsKey(bet.uid())) || bet.seat() < 0
                        || bet.seat() >= NiuNiuTable.MAX_SEATS || !positions.add(bet.uid() + ":" + bet.seat())) return 1;
                exposure += bet.amount();
            }
            if (side.dealer() < 0 || exposure > Integer.MAX_VALUE) return 1;
            for (var entry : side.standingBalances().entrySet()) {
                int uid = Math.toIntExact(entry.getKey());
                long before = entry.getValue(), delta = side.delta(uid);
                long risk = side.positions().stream().filter(p -> p.uid() == uid).mapToLong(p -> p.amount()).sum();
                if (uid <= 0 || risk == 0 || uid == side.dealer() || balances.stream().anyMatch(b -> b.uid() == uid)
                        || risk > Math.min(before, Integer.MAX_VALUE - before)) return 1;
                balances.add(new Balance(uid, Math.toIntExact(before), Math.toIntExact(before + delta)));
                net += delta;
            }
            net += side.dealerDelta();
            if (side.dealer() > 0) {
                if (balances.stream().anyMatch(b -> b.uid == side.dealer())
                        || exposure > Math.min(side.dealerBefore(), Integer.MAX_VALUE - side.dealerBefore())) return 1;
                balances.add(new Balance(Math.toIntExact(side.dealer()), Math.toIntExact(side.dealerBefore()),
                        Math.toIntExact(side.dealerBefore() + side.dealerDelta())));
            }
        }
        var fees = record == null ? null : record.fees();
        if (fees != null) {
            if (record.club() <= 0 || fees.charges().keySet().stream().anyMatch(uid -> balances.stream().noneMatch(b -> b.uid == uid))) return 1;
            net += fees.total();
        }
        if (net != 0) return 1;
        balances.sort(java.util.Comparator.comparingInt(Balance::uid));
        String payload = balances.stream().map(Balance::encode).collect(Collectors.joining(","));
        try (var db = database.connect()) {
            db.setAutoCommit(false);
            boolean committed = false;
            try {
                try (var lookup = prepare(db, select(SETTLEMENT, "game_id", "balances").where(field("round_id").eq(id)))) {
                    try (var rows = lookup.executeQuery()) {
                        if (rows.next()) {
                            if (rows.getInt(1) != gameId || !rows.getString(2).equals(payload)) return 1;
                            if (record == null) return 0;
                            // 升级前已经入账的局可以补录原快照中的战绩，余额只写一次。
                            try (var read = prepare(db, select(HISTORY, "content").where(field("douniu_round_id").eq(id)))) {
                                try (var history = read.executeQuery()) {
                                    if (history.next()) return record.equals(RoundRecord.parse(history.getString(1))) ? 0 : 1;
                                }
                            }
                            saveRecord(db, id, record);
                            db.commit();
                            committed = true;
                            return 0;
                        }
                    }
                }
                for (var b : balances) {
                    Hold locked = hold(db, b.uid);
                    boolean sidePlayer = side != null && (side.dealer() == b.uid || side.positions().stream().anyMatch(p -> p.uid() == b.uid));
                    if (locked == null ? sidePlayer : !locked.round.equals(id) || locked.chips != b.before) return 2;
                    var player = game.find(redis, b.uid);
                    String live = redis.hget("MEMDATA_" + b.uid, "CHIPS");
                    if (player == null || player.chips() != b.before || (live != null && !matchesCachedChips(live, b.before))) {
                        return 2;
                    }
                    String table = "bullfight_gameinfo" + Math.floorMod(b.uid, database.shards);
                    if (GameSql.update(db, table, Row.of("chip", b.after), field("mid").eq(b.uid)
                            .and(coalesce(field("chip"), number(0)).eq(b.before))) != 1) {
                        return 2;
                    }
                }
                GameSql.insert(db, SETTLEMENT, Row.of("round_id", id).set("game_id", gameId).set("balances", payload));
                if (fees != null) {
                    var after = new java.util.HashMap<Integer,Long>();
                    balances.forEach(b -> after.put(b.uid,(long)b.after));
                    ClubLedger.post(db, record.club(), record.activity(), record.index(), record.level(), fees, after);
                }
                if (side != null) {
                    GameSql.insert(db, "joker_douniu_side_ledger", Row.of("round_id", id)
                            .set("activity_id", record.activity()).set("dealer_uid", side.dealer())
                            .set("dealer_delta", side.dealerDelta()).set("orders", record.json()));
                }
                if (record != null) saveRecord(db, id, record);
                // 包括已占用但抢庄确认丢失、以及无人下注的局。
                GameSql.delete(db, HOLD, field("round_id").eq(id));
                needsRecovery = true;
                db.commit();
                committed = true;
            } finally {
                if (!committed) try { db.rollback(); } catch (SQLException ignored) {}
                try { db.setAutoCommit(true); } catch (SQLException ignored) {}
            }
        }
        recover(game, redis);
        return 0;
    }

    private static void saveRecord(java.sql.Connection db, String id, RoundRecord record) throws SQLException {
        try (var write = GameSql.mapped(db, MAPPER + "markDeducted", Map.of("activity", record.activity()))) {
            write.executeUpdate();
        }
        try (var write = GameSql.mapped(db, MAPPER + "recordRound", Map.of("round", id, "activity", record.activity(),
                "level", record.level(), "club", record.club(), "index", record.index(), "json", record.json()))) {
            write.executeUpdate();
        }
        try (var write = GameSql.mapped(db, MAPPER + "recordSeats", Map.of("activity", record.activity(),
                "level", record.level(), "seats", record.userinfos()))) {
            write.executeUpdate();
        }
        upsertActivityResult(db, record);
    }

    private static String truncateCodePoints(String text, int maxCodePoints) {
        if (text == null || text.isEmpty() || maxCodePoints <= 0) return "";
        int count = text.codePointCount(0, text.length());
        if (count <= maxCodePoints) return text;
        int end = text.offsetByCodePoints(0, maxCodePoints);
        return text.substring(0, end);
    }

    private static final com.fasterxml.jackson.databind.ObjectMapper SUMMARY_JSON =
            new com.fasterxml.jackson.databind.ObjectMapper();

    /**
     * 渐进压缩 t_free_game_result.content JSON 使其严格不超过 VARCHAR(2000)（上限 1950 字符），
     * 避免轮换玩家较多的长局活动在结算事务内因字段截断报错导致整桌永久卡结算。
     */
    public static String formatSummaryJson(String gameName, String roomNum, List<Map<String, Object>> userList)
            throws com.fasterxml.jackson.core.JsonProcessingException {
        var mapper = SUMMARY_JSON;
        var items = new ArrayList<Map<String, Object>>(userList.size());
        for (var src : userList) {
            items.add(new java.util.LinkedHashMap<>(src));
        }
        var payload = new java.util.LinkedHashMap<String, Object>();
        payload.put("gameName", gameName == null ? "" : gameName);
        payload.put("roomNum", roomNum == null ? "" : roomNum);
        payload.put("userinfos", items);
        String json = mapper.writeValueAsString(payload);
        if (json.length() <= 1950) return json;
        for (var item : items) item.put("photo_url", "");
        json = mapper.writeValueAsString(payload);
        if (json.length() <= 1950) return json;
        for (var item : items) {
            Object nick = item.get("nickName");
            item.put("nickName", nick == null ? "" : truncateCodePoints(String.valueOf(nick), 8));
        }
        json = mapper.writeValueAsString(payload);
        if (json.length() <= 1950) return json;
        for (var item : items) item.put("nickName", "");
        json = mapper.writeValueAsString(payload);
        if (json.length() <= 1950) return json;
        // 极端轮换场景（>45 人）：按输赢绝对值降序保留核心成员直至严格 <= 1950 字符
        items.sort((a, b) -> Long.compare(
                Math.abs(b.get("score") instanceof Number n ? n.longValue() : 0L),
                Math.abs(a.get("score") instanceof Number n ? n.longValue() : 0L)));
        while (!items.isEmpty() && json.length() > 1950) {
            items.remove(items.size() - 1);
            json = mapper.writeValueAsString(payload);
        }
        return json;
    }

    /** 同步写入大厅与亲友圈战绩汇总表（t_free_game_result 与 player_result_activityid0..9）。 */
    private static void upsertActivityResult(java.sql.Connection db, RoundRecord record) throws SQLException {
        String roomNum = Integer.toString(record.activity());
        Integer groupId = record.club() > 0 ? record.club() : null;
        String gameName = "牛牛";
        int roomType = 2;
        try (var q = db.prepareStatement(
                "SELECT a.invite_code, a.group_id, COALESCE(g.name, '牛牛'), COALESCE(g.is_gold, 2) "
                        + "FROM t_activity a LEFT JOIN t_game g ON g.level = a.level WHERE a.activity_id = ? LIMIT 1")) {
            q.setInt(1, record.activity());
            try (var r = q.executeQuery()) {
                if (r.next()) {
                    if (r.getString(1) != null && !r.getString(1).isBlank()) roomNum = r.getString(1);
                    if (groupId == null && r.getObject(2) != null && r.getInt(2) > 0) groupId = r.getInt(2);
                    if (r.getString(3) != null && !r.getString(3).isBlank()) gameName = r.getString(3);
                    roomType = r.getInt(4);
                }
            }
        }
        record Summary(int uid, String nickName, String photoUrl, long score) {}
        var totals = new java.util.LinkedHashMap<Integer, Summary>();
        try (var q = db.prepareStatement(
                "SELECT content FROM t_free_game_round WHERE activity_id = ? AND douniu_round_id IS NOT NULL ORDER BY round_index ASC")) {
            q.setInt(1, record.activity());
            try (var r = q.executeQuery()) {
                while (r.next()) {
                    var parsed = RoundRecord.parse(r.getString(1));
                    for (var s : parsed.userinfos()) {
                        var prev = totals.get(s.uid());
                        totals.put(s.uid(), new Summary(s.uid(), s.nickName(), s.photo_url(),
                                (prev == null ? 0L : prev.score) + s.score()));
                    }
                }
            }
        }
        if (totals.isEmpty()) return;
        var userList = new ArrayList<Map<String, Object>>(totals.size());
        for (var s : totals.values()) {
            var item = new java.util.LinkedHashMap<String, Object>();
            item.put("uid", s.uid);
            item.put("nickName", s.nickName);
            item.put("photo_url", s.photoUrl);
            item.put("score", s.score);
            userList.add(item);
        }
        String json;
        try {
            json = formatSummaryJson(gameName, roomNum, userList);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new SQLException("战绩汇总编码失败", e);
        }
        int updated;
        try (var u = db.prepareStatement(
                "UPDATE t_free_game_result SET content = ?, round_index = ?, end_date = NOW(), group_id = ? WHERE activity_id = ?")) {
            u.setString(1, json);
            u.setInt(2, record.index());
            if (groupId == null) u.setNull(3, java.sql.Types.INTEGER); else u.setInt(3, groupId);
            u.setInt(4, record.activity());
            updated = u.executeUpdate();
        }
        if (updated == 0) {
            try (var ins = db.prepareStatement(
                    "INSERT INTO t_free_game_result(activity_id, content, level, end_date, round_index, group_id) VALUES(?, ?, ?, NOW(), ?, ?)")) {
                ins.setInt(1, record.activity());
                ins.setString(2, json);
                ins.setInt(3, record.level());
                ins.setInt(4, record.index());
                if (groupId == null) ins.setNull(5, java.sql.Types.INTEGER); else ins.setInt(5, groupId);
                ins.executeUpdate();
            }
        }
        for (var uid : totals.keySet()) {
            String shardTable = "player_result_activityid" + Math.floorMod(uid, 10);
            int pUpdated;
            try (var pu = db.prepareStatement(
                    "UPDATE " + shardTable + " SET round_index = ?, create_time = NOW() WHERE player_id = ? AND activity_id = ?")) {
                pu.setString(1, Integer.toString(record.index()));
                pu.setInt(2, uid);
                pu.setInt(3, record.activity());
                pUpdated = pu.executeUpdate();
            }
            if (pUpdated == 0) {
                try (var pi = db.prepareStatement(
                        "INSERT INTO " + shardTable + "(player_id, activity_id, round_index, type, create_time, group_id) VALUES(?, ?, ?, ?, NOW(), ?)")) {
                    pi.setInt(1, uid);
                    pi.setInt(2, record.activity());
                    pi.setString(3, Integer.toString(record.index()));
                    pi.setString(4, Integer.toString(roomType));
                    if (groupId == null) pi.setNull(5, java.sql.Types.INTEGER); else pi.setInt(5, groupId);
                    pi.executeUpdate();
                }
            }
        }
    }

    int gift(DataGame game, Jedis redis, ByteBuf in) throws SQLException {
        needsRecovery = true;
        int result = GiftLedger.transfer(database,game,redis,in);
        recover(game,redis);
        return result;
    }

    int tableCharge(DataGame game, Jedis redis, ByteBuf in) throws SQLException {
        String id = UUID.fromString(DataPacket.string(in)).toString();
        String kind = DataPacket.string(in);
        if (!List.of("START","UP","DOWN").contains(kind) || in.readableBytes() != 28) return 1;
        int activity = in.readInt(), club = in.readInt(), level = in.readInt(), round = in.readInt();
        int uid = in.readInt(), before = in.readInt(), amount = in.readInt();
        if (activity <= 0 || club <= 0 || level <= 0 || round <= 0 || uid <= 0 || amount <= 0 || before < amount) return 1;
        try (var db = database.connect()) {
            db.setAutoCommit(false);
            boolean committed = false;
            try {
                try (var receipt = GameSql.mapped(db, MAPPER + "matchesCharge",
                        Map.of("activity", activity, "club", club, "level", level, "round", round, "kind", kind,
                                "uid", uid, "before", before, "amount", amount, "id", id));
                     var row = receipt.executeQuery()) {
                    if (row.next()) return row.getBoolean(1) ? 0 : 1;
                }
                int owner = ClubLedger.owner(db, club);
                var player = game.find(redis, uid);
                if (player == null || player.chips() != before || hold(db,uid) != null) return 2;
                String table = "bullfight_gameinfo" + Math.floorMod(uid,database.shards);
                if (GameSql.update(db, table, Row.of("chip", before - amount),
                        field("mid").eq(uid).and(field("chip").eq(before)))!=1) return 2;
                GameSql.insert(db, CHARGE, Row.of("event_id", id).set("activity_id", activity).set("club_id", club)
                        .set("level_id", level).set("round_index", round).set("kind", kind).set("uid", uid)
                        .set("before_chips", before).set("amount", amount));
                var plan = new com.j.joker.game.niuniu.domain.rules.ClubFee.Plan(
                        java.util.Map.of(uid,new com.j.joker.game.niuniu.domain.rules.ClubFee.Charge(amount,0)), java.util.Map.of(uid,amount));
                ClubLedger.distribute(db,club,activity,level,owner,plan);
                needsRecovery = true;
                db.commit();
                committed = true;
            } finally {
                if (!committed) try { db.rollback(); } catch (SQLException ignored) {}
                try { db.setAutoCommit(true); } catch (SQLException ignored) {}
            }
        }
        recover(game,redis);
        return 0;
    }

    int closeClub(DataGame game, Jedis redis, ByteBuf in) throws SQLException {
        int club=in.readInt(), activity=in.readInt(), level=in.readInt(), expected=in.readInt();
        var fields = com.j.joker.game.niuniu.util.Json.parseObject(in.readCharSequence(in.readableBytes(),
                java.nio.charset.StandardCharsets.UTF_8).toString());
        var activeElsewhere = new HashSet<Integer>();
        if (fields.remove("activeElsewhere") instanceof List<?> ids) {
            for (Object id : ids) activeElsewhere.add(((Number) id).intValue());
        }
        var rules = com.j.joker.game.niuniu.domain.rules.GameConfig.fromMap(fields);
        if (expected < 1 || club <= 0 || !rules.clubFee().enabled() || rules.gongNiu()) return 1;
        var fee = rules.clubFee();
        // 只将影响本次扣款的字段计入回执，JSON 键序和额外的显示字段可不同。
        String terms = List.of(club, level, expected, fee.mode(), fee.profit().toPlainString(), fee.threshold(),
                fee.winners(), fee.share(), fee.additional(), fee.partnerFunded(), new java.util.TreeMap<>(fee.tiers())).toString();
        try (var db=database.connect()) {
            db.setAutoCommit(false);
            boolean committed = false;
            try {
                ClubLedger.owner(db,club);
                try (var q = GameSql.mapped(db, MAPPER + "matchesClose", Map.of("terms", terms, "activity", activity))) {
                    try(var rs=q.executeQuery()) { if(rs.next()) return rs.getBoolean(1) ? 0 : 1; }
                }
                var scores=new java.util.TreeMap<Integer,Long>();
                try(var q = prepare(db, roundHistory(activity, level))) {
                    try(var rs=q.executeQuery()) {
                        int index=0;
                        while(rs.next()) {
                            var row=RoundRecord.parse(rs.getString(1));
                            if(row.club()!=club || row.activity()!=activity || row.index()!=++index) return 1;
                            for(var seat:row.userinfos()) scores.merge(seat.uid(),seat.score() -
                                    (row.side()==null ? 0L : row.side().delta(seat.uid())),Long::sum);
                        }
                        if(index!=expected) return 1;
                    }
                }
                var balances=new java.util.HashMap<Integer,Long>();
                for(int uid:scores.keySet()) {
                    var player=game.find(redis,uid);
                    if(player==null) return 1;
                    balances.put(uid,(long)player.chips());
                }
                var plan=rules.clubFee().calculate(scores,balances);
                for(var e:plan.charges().entrySet()) {
                    int uid=e.getKey();
                    if (activeElsewhere.contains(uid) || hold(db, uid) != null) return 2;
                    long before=balances.get(uid), after=before-e.getValue().total();
                    String table="bullfight_gameinfo"+Math.floorMod(uid,database.shards);
                    if (GameSql.update(db, table, Row.of("chip", after),
                            field("mid").eq(uid).and(field("chip").eq(before)))!=1) return 2;
                    balances.put(uid,after);
                }
                ClubLedger.post(db,club,activity,0,level,plan,balances);
                try (var save = GameSql.mapped(db, MAPPER + "recordClose", Map.of("terms", terms, "activity", activity))) {
                    save.executeUpdate();
                }
                needsRecovery=true;
                db.commit();
                committed = true;
            } finally {
                if (!committed) try { db.rollback(); } catch (SQLException ignored) {}
                try { db.setAutoCommit(true); } catch (SQLException ignored) {}
            }
        }
        recover(game,redis);
        return 0;
    }

    private static QueryWrapper roundHistory(int activity, int level) {
        return select(HISTORY, "content").where(field("activity_id").eq(activity)).and(field("level").eq(level))
                .and(field("douniu_round_id").isNotNull(true)).orderBy(field("round_index").asc());
    }

    DataPacket billboard(ByteBuf in) throws SQLException {
        if (in.readableBytes() != 12) throw new IllegalArgumentException("总战绩请求长度无效");
        int activity = in.readInt(), level = in.readInt(), expected = in.readInt();
        var board = new com.j.joker.game.niuniu.application.history.RoomBillboard();
        try (var db = database.connect()) {
            try (var read = prepare(db, roundHistory(activity, level)); var rows = read.executeQuery()) {
                while (rows.next()) board.add(RoundRecord.parse(rows.getString(1)));
            }
            try (var read = prepare(db, select(DEBIT, "uid", "base_fee", "additional_fee")
                    .where(field("activity_id").eq(activity)).and(field("round_index").eq(0)));
                 var rows = read.executeQuery()) {
                while (rows.next()) board.deduct(rows.getInt(1), rows.getLong(2) + rows.getLong(3));
            }
            try (var q = prepare(db, QueryWrapper.create()
                    .select(field("uid"), sum(field("amount"))).from(CHARGE)
                    .where(field("activity_id").eq(activity)).groupBy(field("uid")));
                 var rs = q.executeQuery()) {
                while (rs.next()) board.deduct(rs.getInt(1), rs.getLong(2));
            }
        }
        var reply = new DataPacket(0x2013);
        var fields = board.packet(expected);
        return fields == null ? reply : reply.utf8(com.j.joker.game.niuniu.util.Json.write(fields));
    }

    DataPacket history(ByteBuf in) throws SQLException {
        if (in.readableBytes() != 12) throw new IllegalArgumentException("战绩请求长度无效");
        int activity = in.readInt(), level = in.readInt(), wanted = in.readInt();
        try (var db = database.connect(); var read = GameSql.mapped(db, MAPPER + "history",
                Map.of("activity", activity, "level", level, "wanted", wanted))) {
            try (var rows = read.executeQuery()) {
                rows.next();
                var reply = new DataPacket(0x2012).ints(rows.getInt(1));
                String detail = rows.getString(2);
                return detail == null ? reply : reply.utf8(detail);
            }
        }
    }

    // 即使在 SQL 提交和 Redis 同步之间重启，也要在处理下一条数据命令前补记。
    void recover(DataGame game, Jedis redis) throws SQLException {
        if (!needsRecovery) return;
        try (var db = database.connect();
             var pending = prepare(db, select(SETTLEMENT, "round_id", "balances")
                     .where(field("game_id").eq(gameId)).and(field("projected").eq(0)))) {
            try (var rows = pending.executeQuery()) {
                while (rows.next()) {
                    List<String> keys = new ArrayList<>(), values = new ArrayList<>();
                    for (String item : rows.getString(2).split(",")) {
                        String[] fields = item.split(":");
                        keys.add("MEMDATA_" + fields[0]);
                        values.add(fields[2]);
                        game.players.remove(Integer.valueOf(fields[0]));
                    }
                    redis.eval("""
                            for _,k in ipairs(KEYS) do
                                local t = redis.call('TYPE',k).ok
                                if t ~= 'none' and t ~= 'hash' then return redis.error_reply('invalid player cache') end
                            end
                            for i,k in ipairs(KEYS) do
                                if redis.call('EXISTS',k) == 1 then redis.call('HSET',k,'CHIPS',ARGV[i]) end
                            end
                            return 1
                            """, keys, values);
                    GameSql.update(db, SETTLEMENT, Row.of("projected", 1), field("round_id").eq(rows.getString(1)));
                }
            }
            try (var q=prepare(db, select(DEBIT, "activity_id", "uid", "after_chips").where(field("projected").eq(0))
                    .orderBy(field("activity_id").asc(), field("uid").asc()));
                 var rs=q.executeQuery()) {
                while(rs.next()) {
                    int uid=rs.getInt(2);
                    if (redis.exists("MEMDATA_"+uid)) redis.hset("MEMDATA_"+uid,"CHIPS",rs.getString(3));
                    game.players.remove(uid);
                    GameSql.update(db, DEBIT, Row.of("projected", 1), field("activity_id").eq(rs.getInt(1))
                            .and(field("round_index").eq(0)).and(field("uid").eq(uid)));
                }
            }
            try (var q = prepare(db, QueryWrapper.create().select(field("event_id"), field("uid"),
                    field("before_chips").subtract(field("amount"))).from(CHARGE).where(field("projected").eq(0)));
                 var rs = q.executeQuery()) {
                while (rs.next()) {
                    int uid = rs.getInt(2);
                    if (redis.exists("MEMDATA_"+uid)) redis.hset("MEMDATA_"+uid, "CHIPS", rs.getString(3));
                    game.players.remove(uid);
                    GameSql.update(db, CHARGE, Row.of("projected", 1), field("event_id").eq(rs.getString(1)));
                }
            }
            GiftLedger.project(game, redis, db);
            needsRecovery = false;
        }
    }
}
