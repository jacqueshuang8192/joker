package com.j.joker.tables.application;

import static com.j.joker.datasource.FlexStore.field;
import static com.j.joker.datasource.FlexStore.select;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.j.joker.datasource.FlexStore;
import com.j.joker.game.mahjong.domain.HongzhongOptions;
import com.j.joker.game.tables.domain.FriendRound;
import com.j.joker.game.tables.domain.FriendRules;
import com.j.joker.mapper.FriendTableMapper;
import com.mybatisflex.core.row.Row;
import java.security.SecureRandom;
import java.util.*;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name="JOKER_PURE_JAVA",havingValue="true")
public class FriendTables {
    private static final int WAITING_MINUTES = 30;
    private static final String ROOM = "joker_friend_table";
    static final String SEAT = "joker_friend_seat";
    private final FlexStore db;
    private final FriendTableMapper queries;
    private final TransactionTemplate tx;
    private final FriendTableHistory history;
    private final ObjectMapper json;
    private final SecureRandom random = new SecureRandom();

    public FriendTables(FlexStore db, FriendTableMapper queries,
                        @Qualifier("transactionManager") PlatformTransactionManager manager, ObjectMapper json, FriendTableHistory history) {
        this.history = history;
        this.db = db;
        this.queries = queries;
        tx = new TransactionTemplate(manager);
        this.json = json;
    }

    record Journal(List<Integer> deck, List<FriendRound.Move> moves, Integer first,HongzhongOptions mahjong) {
        Journal { if (mahjong==null) mahjong=HongzhongOptions.DEFAULT; }
        FriendRound restore(FriendRules rules) {
            if (deck.isEmpty()) return null;
            var round = rules.start(deck,first == null ? -1 : first,mahjong);
            moves.forEach(round::apply);
            return round;
        }
    }
    private record Room(int code, FriendRules rules, int owner, int version, String phase, Journal journal,
                        boolean timedOut, int number, int limit, int next, boolean voting, boolean voteExpired) {}
    private record Seat(int uid, Integer points, boolean ready, boolean voted) {}
    private record Table(Room room, List<Seat> seats, FriendRound round) {
        boolean hasActiveSeat(int uid) {
            return !room.phase.equals("CLOSED") && !room.phase.equals("FINISHED") && seatOf(uid)>=0;
        }
        int seatOf(int uid) {
            for (int i = 0; i < seats.size(); i++) if (seats.get(i).uid == uid) return i;
            return -1;
        }
    }

    private String encode(Journal value) {
        try { return json.writeValueAsString(value); }
        catch (JsonProcessingException failure) { throw new IllegalStateException("牌局保存失败", failure); }
    }
    private Journal decode(String value) {
        try { return json.readValue(value,Journal.class); }
        catch (JsonProcessingException failure) { throw new IllegalStateException("牌局存档损坏", failure); }
    }

    public Map<String,Object> create(int uid, int level, String key,int limit,HongzhongOptions options) {
        var rules = FriendRules.forLevel(level);
        if (rules!=FriendRules.HONGZHONG && !options.equals(HongzhongOptions.DEFAULT))
            throw new IllegalArgumentException("此玩法没有红中或抓鸟选项");
        if (limit != 1 && limit != 10 && limit != 20) throw new IllegalArgumentException("请选择 1、10 或 20 局");
        if (!key.matches("[a-zA-Z0-9_-]{8,64}")) throw new IllegalArgumentException("开桌请求编号无效");
        // 唯一约束仲裁来自多台 API 的并发开桌。重复请求在新事务中读取已提交回执。
        for (int retry=0; retry<16; retry++) {
            try {
                return tx.execute(status -> {
                    var prior = db.rows(select(ROOM, "code")
                            .where(field("owner_uid").eq(uid)).and(field("create_key").eq(key)));
                    if (!prior.isEmpty()) {
                        var table = load(prior.getFirst().getInt("code"));
                        if (table.room.rules != rules || table.room.limit != limit || !table.room.journal.mahjong.equals(options)) throw new IllegalArgumentException("此请求编号已用于其他开桌配置");
                        return view(expireWaiting(table),uid);
                    }
                    var active = active(uid,rules);
                    if (!active.isEmpty()) {
                        var table = advanceTimeout(load(active.getFirst()));
                        if (table.hasActiveSeat(uid))
                            return view(table,uid);
                    }
                    int code = random.nextInt(10_000_000,100_000_000);
                    db.insert(ROOM, Row.of("code", code).set("level", level).set("owner_uid", uid)
                            .set("created_ms", System.currentTimeMillis()).set("create_key", key).set("journal", encode(new Journal(List.of(), List.of(), -1, options)))
                            .set("round_limit", limit));
                    addSeat(code,uid,rules,0);
                    return view(load(code),uid);
                });
            } catch (DuplicateKeyException collision) {
                if (retry == 15) throw new IllegalArgumentException("开桌繁忙，请重试");
            }
        }
        throw new IllegalStateException();
    }
    private List<Integer> active(int uid, FriendRules rules) {
        return db.rows(select(SEAT, "code").where(field("active_uid").eq(uid)).and(field("level").eq(rules.level)))
                .stream().map(row -> row.getInt("code")).toList();
    }
    public Map<String,Object> current(int uid, int level) {
        var rules=FriendRules.forLevel(level);
        return tx.execute(status -> {
            var codes=active(uid,rules);
            if (!codes.isEmpty()) {
                var table = load(codes.getFirst());
                if (table.hasActiveSeat(uid)) {
                    table = advanceTimeout(table);
                    if (table.hasActiveSeat(uid)) return view(table,uid);
                }
            }
            return rules.terms.isEmpty() ? Map.of() : Map.of("terms",rules.terms);
        });
    }
    private Table load(int code) {
        var locked = queries.lockRoom(code, WAITING_MINUTES);
        if (locked == null) throw new IllegalArgumentException("找不到此房号");
        var room = new Room(code, FriendRules.forLevel(locked.level()), locked.owner(), locked.version(),
                locked.phase(), decode(locked.journal()), locked.expired(), locked.round(), locked.roundLimit(),
                locked.next(), locked.voting(), locked.voteExpired());
        var seats = queries.lockSeats(code).stream()
                .map(s -> new Seat(s.uid(), s.points(), s.ready(), s.voted())).toList();
        return new Table(room,seats,room.journal.restore(room.rules));
    }
    private void addSeat(int code, int uid, FriendRules rules, int position) {
        db.insert(SEAT, Row.of("code", code).set("uid", uid).set("level", rules.level)
                .set("position", position).set("active_uid", uid));
    }
    public Map<String,Object> join(int uid, int level, int code) {
        // 允许玩家直接加入新房。先释放其过期旧座位（含等待超期与局间超期），避免同时持有两张房间的锁。
        var expired = queries.expiredWaitingSeats(uid, level, code, WAITING_MINUTES);
        for (int oldCode : expired) tx.executeWithoutResult(status -> advanceTimeout(load(oldCode)));

        var result = tx.execute(status -> {
            var table = expireWaiting(load(code));
            var room = table.room;
            if (room.rules.level != level) throw new IllegalArgumentException("房号属于其他玩法");
            if (table.seatOf(uid) >= 0) return view(table,uid);
            if (!room.phase.equals("WAITING")) return null;
            int position = queries.nextPosition(code);
            try { addSeat(code,uid,room.rules,position); }
            catch (DuplicateKeyException occupied) { throw new IllegalArgumentException("请先返回本场次已有的牌桌"); }
            if (table.seats.size()+1 == room.rules.seats) save(room,deal(room),"ACTIVE");
            else save(room,room.journal,"WAITING");
            return view(load(code),uid);
        });
        // 先提交到期关桌和座位释放，再向迟到的非成员返回拒绝。
        if (result == null) throw new IllegalArgumentException("牌桌已经开局或关闭");
        return result;
    }
    private Journal deal(Room room) {
        var options=room.journal.mahjong;
        return new Journal(room.rules.deck(random,options),new ArrayList<>(),room.next,options);
    }
    private void save(Room room, Journal journal, String phase) {
        queries.save(room.code, encode(journal), phase);
    }
    private int member(Table table,int uid) {
        int seat = table.seatOf(uid);
        if (seat < 0) throw new IllegalArgumentException("只有本桌玩家可以查看或操作");
        return seat;
    }

    public Map<String,Object> state(int uid, int code,int knownVersion) {
        // 多数轮询只读版本号；只有新局面或到期操作才需锁桌并重建牌局。
        if (knownVersion >= 0 && queries.unchanged(code, uid, knownVersion, WAITING_MINUTES) != null)
            return Map.of("unchanged",true);
        return tx.execute(status -> {
            var table = load(code);
            member(table,uid);
            return view(advanceTimeout(table),uid);
        });
    }
    private Table expireWaiting(Table table) {
        if (table.room.phase.equals("WAITING") && table.room.timedOut) {
            closeTable(table,"CLOSED");
            return load(table.room.code);
        }
        return table;
    }

    private Table advanceTimeout(Table table) {
        if (table.room.phase.equals("WAITING")) return expireWaiting(table);
        if (table.room.voteExpired) {
            clearVote(table.room.code);
            table = load(table.room.code);
        }
        if (table.room.phase.equals("INTERMISSION") && table.room.timedOut) {
            closeTable(table,"FINISHED");
            return load(table.room.code);
        }
        if (table.room.phase.equals("ACTIVE") && table.room.timedOut) {
            apply(table, table.round.automatic(table.round.currentSeat()));
            return load(table.room.code);
        }
        return table;
    }

    private final java.util.Map<Integer, Long> idleFailureBackoffUntil = new java.util.concurrent.ConcurrentHashMap<>();

    @org.springframework.scheduling.annotation.Scheduled(fixedDelay=2000)
    public void advanceIdleTables() {
        long nowMs = System.currentTimeMillis();
        if (idleFailureBackoffUntil.size() > 512) {
            idleFailureBackoffUntil.entrySet().removeIf(e -> e.getValue() <= nowMs);
        }
        var due = queries.idleRooms(WAITING_MINUTES);
        for (int code : due) {
            Long retryAfter = idleFailureBackoffUntil.get(code);
            if (retryAfter != null && retryAfter > nowMs) continue;
            try {
                // 锁内重查时限。玩家请求、多台 API 以及重启后的扫描可以安全交错。
                tx.executeWithoutResult(status -> advanceTimeout(load(code)));
                idleFailureBackoffUntil.remove(code);
            } catch (RuntimeException failure) {
                idleFailureBackoffUntil.put(code, nowMs + 60_000L);
                org.slf4j.LoggerFactory.getLogger(FriendTables.class).error("好友桌 {} 超时处理失败（退避 60s）", code, failure);
            }
        }
    }

    /** 定期清理超过 30 天、无任何对局与牌谱归档的未开局废弃空桌，释放 8 位房号空间。 */
    @org.springframework.scheduling.annotation.Scheduled(fixedDelay = 3_600_000L, initialDelay = 120_000L)
    public void purgeAbandonedClosedTables() {
        List<Integer> staleCodes;
        try {
            staleCodes = queries.staleEmptyClosedRooms(30);
        } catch (RuntimeException failure) {
            org.slf4j.LoggerFactory.getLogger(FriendTables.class).warn("查询超期空好友桌失败", failure);
            return;
        }
        for (int code : staleCodes) {
            try {
                tx.executeWithoutResult(status -> {
                    // 先锁主表并重验 CLOSED 空桌状态，防止多节点并发复用同房号时误删新活桌座位
                    var locked = queries.lockRoom(code, WAITING_MINUTES);
                    if (locked == null || !"CLOSED".equals(locked.phase()) || locked.round() > 1) return;
                    if (db.count(select("joker_friend_replay", "code").where(field("code").eq(code))) > 0) return;
                    if (db.count(select("joker_friend_round_score", "code").where(field("code").eq(code))) > 0) return;
                    db.delete(SEAT, field("code").eq(code));
                    if (queries.deleteEmptyClosedRoom(code) == 0) {
                        status.setRollbackOnly();
                    }
                });
            } catch (RuntimeException failure) {
                org.slf4j.LoggerFactory.getLogger(FriendTables.class).warn("清理超期空好友桌 {} 失败，已跳过继续", code, failure);
            }
        }
    }

    private void clearVote(int code) {
        db.update(SEAT, Row.of("dissolve_yes", false), field("code").eq(code));
        queries.clearVote(code);
    }

    private void releaseSeats(int code) {
        db.update(SEAT, Row.of("active_uid", null), field("code").eq(code));
    }

    private void closeTable(Table table, String phase) {
        releaseSeats(table.room.code);
        save(table.room,table.room.journal,phase);
    }

    private void vote(Table table, int uid, boolean agree) {
        var room = table.room;
        if (!room.phase.equals("ACTIVE")) throw new IllegalArgumentException("只有进行中的牌局可以投票");
        if (!agree) {
            if (room.voting) clearVote(room.code);
            return;
        }
        if (table.seats.get(table.seatOf(uid)).voted) return;
        db.update(SEAT, Row.of("dissolve_yes", true), field("code").eq(room.code).and(field("uid").eq(uid)));
        // 投票不改变出牌时钟；普通出牌也不延长两分钟的投票有效期。
        queries.startVote(room.code);
        if (table.seats.stream().filter(Seat::voted).count()+1 == table.seats.size()) {
            history.archive(room.code,room.number,encode(room.journal),"DISSOLVED");
            clearVote(room.code);
            closeTable(table,"CLOSED");
        }
    }

    public Map<String,Object> act(int uid,int code,int version,String action,List<Integer> cards) {
        return tx.execute(status -> {
            var table = load(code);
            int seat = member(table,uid);
            table = advanceTimeout(table);
            var room = table.room;
            // 旧版本的重复点击或响应丢失后重试，只返回当前视图。
            if (room.version != version) return view(table,uid);
            if (action.equals("dissolveYes") || action.equals("dissolveNo")) {
                vote(table,uid,action.equals("dissolveYes"));
                return view(load(code),uid);
            }
            if (room.phase.equals("INTERMISSION")) {
                if (action.equals("leave")) {
                    closeTable(table,"FINISHED");
                } else if (action.equals("next")) {
                    if (table.seats.get(seat).ready) return view(table,uid);
                    db.update(SEAT, Row.of("ready_next", true), field("code").eq(code).and(field("uid").eq(uid)));
                    long othersReady = table.seats.stream().filter(Seat::ready).count();
                    if (othersReady+1 == room.rules.seats) {
                        db.update(SEAT, Row.of("ready_next", false), field("code").eq(code));
                        db.update(ROOM, Row.of("round_no", room.number + 1), field("code").eq(code));
                        save(room,deal(room),"ACTIVE");
                    } else save(room,room.journal,"INTERMISSION");
                } else throw new IllegalArgumentException("请确认下一局或结束此桌");
                return view(load(code),uid);
            }
            if (action.equals("leave") && room.phase.equals("WAITING")) {
                if (uid == room.owner) {
                    releaseSeats(code);
                    save(room,room.journal,"CLOSED");
                } else {
                    db.delete(SEAT, field("code").eq(code).and(field("uid").eq(uid)));
                    save(room,room.journal,"WAITING");
                }
                return Map.of();
            }
            if (!room.phase.equals("ACTIVE") || table.round.currentSeat() != seat)
                throw new IllegalArgumentException("尚未轮到此玩家");
            if (!action.equals("auto") && !table.round.actions(seat).contains(action))
                throw new IllegalArgumentException("当前不能执行此操作");
            var move = action.equals("auto") ? table.round.automatic(seat) : new FriendRound.Move(seat,action,cards);
            apply(table,move);
            return view(load(code),uid);
        });
    }

    private void apply(Table table, FriendRound.Move move) {
        var round = table.round;
        round.apply(move);
        var room = table.room;
        var journal = room.journal;
        journal.moves.add(move);
        if (round.phase().equals("REDEAL")) {
            history.archive(room.code,room.number,encode(journal),"REDEAL");
            save(room,deal(room),"ACTIVE");
            return;
        }
        boolean done = round.phase().equals("FINISHED");
        String phase = "ACTIVE";
        if (done) {
            history.archive(room.code,room.number,encode(journal),"SETTLED");
            if (room.voting) clearVote(room.code);
            phase = room.number < room.limit ? "INTERMISSION" : "FINISHED";
            var points = round.points();
            for (int i=0; i<table.seats.size(); i++) {
                int uid = table.seats.get(i).uid;
                db.insert("joker_friend_round_score", Row.of("code", room.code).set("round_no", room.number)
                        .set("uid", uid).set("points", points.get(i)));
                queries.addScore(room.code, uid, points.get(i));
            }
            if (phase.equals("FINISHED")) releaseSeats(room.code);
            db.update(ROOM, Row.of("next_seat", round.nextStarter(random)), field("code").eq(room.code));
        }
        save(room,journal,phase);
    }

    private List<String> resolveNicknames(List<Integer> uids) {
        if (uids.isEmpty()) return List.of();
        Map<Integer, String> names = new HashMap<>();
        for (var row : db.rows(select("t_user", "userid", "nick_name").where(field("userid").in(uids)))) {
            Long id = row.getLong("userid");
            String nick = row.getString("nick_name");
            if (id != null && nick != null && !nick.isBlank()) {
                names.put(id.intValue(), nick.trim());
            }
        }
        return uids.stream().map(id -> names.getOrDefault(id, "玩家" + id)).toList();
    }

    private Map<String,Object> view(Table table,int uid) {
        int seat = member(table,uid);
        var room = table.room;
        var round = table.round;
        var result = new LinkedHashMap<String,Object>();
        result.put("code",room.code); result.put("level",room.rules.level); result.put("version",room.version);
        result.put("seat",seat); result.put("capacity",room.rules.seats);
        result.put("phase",room.phase.equals("ACTIVE") ? round.phase() : room.phase);
        if (room.rules==FriendRules.HONGZHONG) result.put("mahjong",room.journal.mahjong);
        result.put("roundNo",room.number); result.put("roundLimit",room.limit);
        if(!room.rules.terms.isEmpty()) result.put("terms",room.rules.terms);
        var playerUids = table.seats.stream().map(Seat::uid).toList();
        result.put("players", playerUids);
        result.put("playerNames", resolveNicknames(playerUids));
        if (room.phase.equals("WAITING")) result.put("waitingMinutes",WAITING_MINUTES);
        if (room.voting) {
            result.put("voteCount",table.seats.stream().filter(Seat::voted).count());
            result.put("voted",table.seats.get(seat).voted);
        }
        if ("CLOSED".equals(room.phase)) {
            result.put("points",table.seats.stream().map(s -> Objects.requireNonNullElse(s.points,0)).toList());
            return result;
        }
        if (round != null) {
            result.put("turn",round.currentSeat()); result.put("hand",round.hand(seat));
            result.put("counts",java.util.stream.IntStream.range(0,room.rules.seats).map(i -> round.hand(i).size()).toArray());
            result.put("board",round.board(seat)); result.put("actions",round.actions(seat));
            if (room.phase.equals("FINISHED") || room.phase.equals("INTERMISSION")) {
                result.put("points",table.seats.stream().map(Seat::points).toList());
                result.put("lastPoints",round.points());
                result.put("ready",table.seats.get(seat).ready);
                result.put("readyCount",table.seats.stream().filter(Seat::ready).count());
            }
        }
        return result;
    }
}
