package com.j.joker.game;

import com.j.joker.game.niuniu.application.RoundAccounts.Member;
import org.w3c.dom.Element;
import com.mybatisflex.core.query.QueryWrapper;
import static com.j.joker.game.GameSql.field;
import static com.j.joker.game.GameSql.select;
import static com.mybatisflex.core.query.QueryMethods.cast;
import static com.mybatisflex.core.query.QueryMethods.coalesce;
import static com.mybatisflex.core.query.QueryMethods.distinct;
import static com.mybatisflex.core.query.QueryMethods.exists;
import static com.mybatisflex.core.query.QueryMethods.left;
import static com.mybatisflex.core.query.QueryMethods.max;
import static com.mybatisflex.core.query.QueryMethods.number;
import redis.clients.jedis.Jedis;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.io.IOException;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;
import org.slf4j.LoggerFactory;

/** 每种配置玩法使用独立实例，数据服务按接收顺序串行处理钱包命令。 */
final class DataGame implements AutoCloseable {
    record Player(long money, int exp, int score, int wins, int losses, int chips) {
        private static int clampAddInt(int base, int diff) {
            return (int) Math.clamp((long) base + diff, 0L, Integer.MAX_VALUE);
        }
        private static long clampAddLong(long base, long diff, long maxLimit) {
            long cap = maxLimit > 0L ? maxLimit : Long.MAX_VALUE;
            if (diff > 0 && base >= cap - diff) return cap;
            return Math.min(cap, Math.max(0L, base + diff));
        }
        Player delta(long moneyDiff, int expDiff, int scoreDiff, int winsDiff, int lossesDiff, int chipDiff) {
            return delta(moneyDiff, expDiff, scoreDiff, winsDiff, lossesDiff, chipDiff, Long.MAX_VALUE);
        }
        Player delta(long moneyDiff, int expDiff, int scoreDiff, int winsDiff, int lossesDiff, int chipDiff, long maxMoney) {
            return new Player(clampAddLong(money, moneyDiff, maxMoney), clampAddInt(exp, expDiff),
                    clampAddInt(score, scoreDiff), clampAddInt(wins, winsDiff),
                    clampAddInt(losses, lossesDiff), clampAddInt(chips, chipDiff));
        }
        Player balance(long amount, int chipCount) { return new Player(amount, exp, score, wins, losses, chipCount); }
    }

    private static final int MAX_CACHED_PLAYERS = 100_000;
    private static <K, V> Map<K, V> lruMap() {
        return new java.util.LinkedHashMap<>(1024, 0.75f, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<K, V> eldest) {
                return size() > MAX_CACHED_PLAYERS;
            }
        };
    }

    final Map<Integer, Player> players = lruMap();
    private final GameSettings.Database database;
    private volatile long cachedMoneyLimit = -1L;
    final HundredLedger hundred;
    final RoundLedger rounds;
    final PlayerBalanceStore balances;
    private final Forwarder log;
    private final Forwarder update;
    // 沿用旧协议：后续兑换转发余额时，仍携带上一局的金币和积分变化量。
    private record Delta(long money, int score) {}
    private final Map<Integer, Delta> deltas = lruMap();

    DataGame(Element section, boolean pureJava) throws SQLException {
        if (!"0".equals(section.getAttribute("ServerType"))) throw new IllegalArgumentException("Unsupported ServerType");
        database = new GameSettings.Database((Element) section.getElementsByTagName("DB").item(0));
        try (var db = database.connect()) { if (!db.isValid(3)) throw new SQLException("MySQL check failed"); }
        rounds = new RoundLedger(database, Short.parseShort(section.getAttribute("GameID")));
        balances = pureJava ? new PlayerBalanceStore(database, Short.parseShort(section.getAttribute("GameID"))) : null;
        hundred = pureJava ? new HundredLedger(database, balances) : null;
        log = new Forwarder(section, "LogServer");
        update = new Forwarder(section, "UpdateServer");
    }

    long moneyColumnLimit(int uid) throws SQLException {
        long cached = cachedMoneyLimit;
        if (cached > 0L) return cached;
        String table = "bullfight_gameinfo" + Math.floorMod(uid, database.shards);
        try (var db = database.connect()) {
            long limit = GiftLedger.moneyColumnLimit(db, table);
            cachedMoneyLimit = limit;
            return limit;
        }
    }

    boolean isClubOwner(int club, int uid) throws SQLException {
        try (var db = database.connect();
             var read = GameSql.prepare(db, select("t_group_player", "group_id")
                     .where(field("group_id").eq(club)).and(field("ower_id").eq(uid)))) {
            try (var result = read.executeQuery()) { return result.next(); }
        }
    }

    java.util.List<Integer> clubMembersAfter(int club, int after) throws SQLException {
        var page = QueryWrapper.create().select(distinct(field("player_id"))).from("t_player_group")
                .where(field("group_id").eq(club)).and(field("player_id").gt(after))
                .orderBy(field("player_id").asc()).limit(256);
        try (var db = database.connect(); var read = GameSql.prepare(db, page)) {
            var members = new java.util.ArrayList<Integer>();
            try (var rows = read.executeQuery()) { while (rows.next()) members.add(rows.getInt(1)); }
            return members;
        }
    }

    java.util.List<Member> membersAfter(int club, int after, int limit) throws SQLException {
        if (limit < 1 || limit > 64) throw new IllegalArgumentException("成员分页大小无效");
        var membership = select("t_player_group", "player_id").where(field("group_id").eq(club))
                .and(field("player_id").eq(field("t_user.userid")));
        var page = QueryWrapper.create().select(field("t_user.userid"), left(field("t_user.nick_name"), 64),
                        left(field("t_user.small_icon"), 255), cast(field("t_user.gender"), "SIGNED"))
                .from("t_user").where(field("t_user.userid").gt(after))
                .and(coalesce(field("t_user.is_robot"), number(0)).eq(0)).and(exists(membership))
                .orderBy(field("t_user.userid").asc()).limit(limit);
        try (var db = database.connect(); var query = GameSql.prepare(db, page)) {
            var members = new java.util.ArrayList<Member>();
            try (var rows = query.executeQuery()) {
                while (rows.next()) members.add(new Member(rows.getInt(1),
                        java.util.Objects.toString(rows.getString(2),"玩家"+rows.getInt(1)),
                        java.util.Objects.toString(rows.getString(3),""),rows.getInt(4)));
            }
            return members;
        }
    }

    java.util.List<Member> robotsAfter(Jedis redis,int club, int level,int after) throws SQLException {
        var player = field("t_player_group.player_id");
        var nickname = field("t_user.nick_name");
        var avatar = field("t_user.small_icon");
        var gender = field("t_user.gender");
        var status = field("t_player_group.robot_status");
        var page = QueryWrapper.create().select(player, left(nickname, 32), left(avatar, 255),
                        cast(gender, "SIGNED"), max(status))
                .from("t_player_group").innerJoin("t_user").on(field("t_user.userid").eq(player))
                .where(field("t_player_group.group_id").eq(club)).and(player.gt(after))
                .and(field("t_player_group.is_robot").eq(1)).and(field("t_user.is_robot").eq(1))
                .and(coalesce(status, number(0)).ne(3)).groupBy(player, nickname, avatar, gender)
                .orderBy(player.asc()).limit(64);
        try (var db = database.connect(); var q = GameSql.prepare(db, page)) {
            var ids = new java.util.ArrayList<Member>();
            try (var rs=q.executeQuery()) {
                while (rs.next()) {
                    int uid=rs.getInt(1);
                    if (rs.getInt(5)==1) {
                        redis.hsetnx("ROBOT_STATUS",Integer.toString(uid),"0_"+club+"_1_"+level);
                        redis.hsetnx("TEMP_ROBOT_STATUS",Integer.toString(uid),"0_0");
                    }
                    ids.add(new Member(uid,
                            java.util.Objects.toString(rs.getString(2),"机器人"+uid),java.util.Objects.toString(rs.getString(3),""),rs.getInt(4)));
                }
            }
            return ids;
        }
    }

    boolean isClubMember(int club, int uid) throws SQLException {
        try (var db = database.connect();
             var read = GameSql.prepare(db, select("t_player_group", "player_id")
                     .where(field("group_id").eq(club)).and(field("player_id").eq(uid)).limit(1))) {
            try (var result = read.executeQuery()) { return result.next(); }
        }
    }

    Player find(Jedis redis, int uid) throws SQLException {
        Player p = players.get(uid);
        if (p != null) return p;
        if (balances != null) {
            try (var db = database.connect()) {
                p = balances.read(db, uid, false);
            }
            if (p == null) return null;
            players.put(uid, p);
            return p;
        }
        var fields = redis.hmget("MEMDATA_" + uid, "MONEY", "EXP", "SCORE", "WIN", "LOST", "CHIPS");
        if (!fields.contains(null)) {
            try {
                p = new Player(Long.parseLong(fields.get(0)), Integer.parseInt(fields.get(1)), Integer.parseInt(fields.get(2)),
                        Integer.parseInt(fields.get(3)), Integer.parseInt(fields.get(4)), Integer.parseInt(fields.get(5)));
            } catch (NumberFormatException corrupt) {
                LoggerFactory.getLogger(DataGame.class).warn("Malformed MEMDATA cache for uid {}, falling back to DB", uid, corrupt);
                p = null;
            }
        }
        if (p == null) {
            String table = "bullfight_gameinfo" + Math.floorMod(uid, database.shards);
            var account = select(table, "money", "exp", "score", "wintimes", "losetimes", "chip").where(field("mid").eq(uid));
            try (var db = database.connect(); var stmt = GameSql.prepare(db, account)) {
                try (var rows = stmt.executeQuery()) {
                    if (!rows.next()) return null;
                    p = new Player(rows.getLong(1), rows.getInt(2), rows.getInt(3),
                            rows.getInt(4), rows.getInt(5), rows.getInt(6));
                }
            }
        }
        players.put(uid, p);
        return p;
    }

    boolean save(Jedis redis, int uid, Player p, Player before, boolean moneyOnly, int source, String reason,
                 String client, GoldStore.Chips purchase, boolean logDelta) throws SQLException {
        if (balances != null) {
            if (!balances.save(uid, before, p, purchase)) return false;
            balances.recover(this, redis);
        } else {
            if (purchase != null) activity(uid, purchase.activity(), purchase.present(), purchase.bring());
            String key = "MEMDATA_" + uid;
            if (moneyOnly && redis.exists(key)) redis.hset(key, "MONEY", Long.toString(p.money));
            else redis.hset(key, Map.of("MONEY", Long.toString(p.money), "EXP", Integer.toString(p.exp),
                    "SCORE", Integer.toString(p.score), "WIN", Integer.toString(p.wins),
                    "LOST", Integer.toString(p.losses), "CHIPS", Integer.toString(p.chips)));
            players.put(uid, p);
        }
        if (logDelta && before != null) deltas.put(uid, new Delta(p.money - before.money, p.score - before.score));
        logBalance(uid,p,moneyOnly,source,reason,client);
        if (balances == null) update.send(new DataPacket(0x3004).ints(uid));
        return true;
    }

    void logBalance(int uid, Player p, boolean moneyOnly, int source, String reason, String client) {
        if (log.enabled()) {
            Delta delta = deltas.getOrDefault(uid, new Delta(0, 0));
            var packet = new DataPacket(0x3003).ints(uid).number(delta.money).number(p.money)
                    .ints(delta.score, p.score, source).text(reason).text(client);
            if (!moneyOnly) packet.ints(p.chips);
            log.send(packet);
        }
    }

    boolean delete(Jedis redis, int uid) {
        if (!players.containsKey(uid)) return false;
        redis.del("MEMDATA_" + uid);
        players.remove(uid);
        deltas.remove(uid);
        return true;
    }

    void activity(int uid, int activity, int chips, int bring) throws SQLException {
        if (balances != null) {
            try (var db = database.connect()) {
                GoldStore.updateChips(db, new GoldStore.Chips(uid, activity, chips, bring));
            }
            return;
        }
        update.send(new DataPacket(0x3005).ints(uid, activity, chips, bring));
    }

    private static final class Forwarder implements AutoCloseable {
        private final InetSocketAddress address;
        private Socket socket;

        Forwarder(Element section, String name) {
            Element element = (Element) section.getElementsByTagName(name).item(0);
            address = element == null ? null : new InetSocketAddress(element.getAttribute("ip"),
                    Integer.parseInt(element.getAttribute("port")));
        }
        boolean enabled() { return address != null; }

        void send(DataPacket packet) {
            if (!enabled()) return;
            byte[] payload = packet.bytes();
            for (int attempt = 0; attempt < 2; attempt++) {
                try {
                    if (socket == null || socket.isClosed()) {
                        socket = new Socket();
                        socket.connect(address, 1500);
                        socket.setSoTimeout(2000);
                        socket.setTcpNoDelay(true);
                    }
                    socket.getOutputStream().write(payload);
                    return;
                } catch (IOException ex) {
                    close();
                    if (attempt == 1) {
                        LoggerFactory.getLogger(DataGame.class).warn("Data notification to {} failed after retry", address, ex);
                    }
                }
            }
        }
        public void close() {
            if (socket != null) {
                try { socket.close(); } catch (IOException ignored) {}
                socket = null;
            }
        }
    }
    public void close() { log.close(); update.close(); database.close(); }
}
