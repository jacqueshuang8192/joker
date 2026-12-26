package com.j.joker.tables.application;

import static com.j.joker.datasource.FlexStore.field;
import static com.j.joker.datasource.FlexStore.select;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.j.joker.datasource.FlexStore;
import com.j.joker.game.tables.domain.FriendRules;
import com.j.joker.mapper.FriendTableMapper;
import com.mybatisflex.core.row.Row;
import java.util.*;
import org.springframework.stereotype.Repository;

@Repository
public class FriendTableHistory {
    private final FlexStore db;
    private final FriendTableMapper queries;
    private final ObjectMapper json;

    public FriendTableHistory(FlexStore db, FriendTableMapper queries, ObjectMapper json) {
        this.db = db;
        this.queries = queries;
        this.json = json;
    }

    void archive(int code, int round, String journal, String outcome) {
        // 调用方持有房间行锁；整局封存、积分和房间状态在同一事务内生效。
        int deal = queries.nextDeal(code, round);
        db.insert("joker_friend_replay", Row.of("code", code).set("round_no", round).set("deal_no", deal)
                .set("journal", journal).set("outcome", outcome).setRaw("archived_at","UTC_TIMESTAMP(3)"));
    }

    public Map<String,Object> history(int uid, int level, int before) {
        FriendRules.forLevel(level);
        // 已结束的桌不再修改 changed_at。用房号作并列时间的第二排序键。
        var rooms = queries.history(uid, level, before);
        return Map.of("rooms",rooms.subList(0,Math.min(6,rooms.size())),"more",rooms.size()>6);
    }

    public Map<String,Object> rounds(int uid, int code) {
        requireMember(uid,code);
        var rounds = queries.rounds(uid, code);
        return Map.of("rounds",rounds);
    }

    private void requireMember(int uid,int code) {
        if (db.count(select(FriendTables.SEAT, "uid").where(field("uid").eq(uid)).and(field("code").eq(code))) == 0)
            throw new IllegalArgumentException("只有本桌玩家可以查看战绩");
    }

    public Map<String,Object> replay(int uid,int code,int round,int deal,int step) {
        // 重新发牌的片段也须等本局完成或解散后才能读，防止泄露当前牌局。
        var stored = queries.finishedReplay(uid, code, round, deal);
        return frame(uid,code,step,stored);
    }

    /** 客服复核与玩家回放共用解牌逻辑和封存条件，桌面以首个座位为视角。 */
    public Map<String,Object> review(int code, int round, int deal, int step) {
        return frame(null,code,step,queries.sealedReplay(code,round,deal));
    }

    /** 一次性重建整局全部步数快照，供客服复盘台时间轴拖拽零延迟切换且单次仅写一条审计日志。 */
    public Map<String, Object> reviewFull(int code, int round, int deal) {
        var stored = queries.sealedReplay(code, round, deal);
        if (stored == null) throw new IllegalArgumentException("本局没有可查看的已封存牌谱");
        FriendTables.Journal journal;
        try { journal = json.readValue(stored.journal(), FriendTables.Journal.class); }
        catch (JsonProcessingException ex) { throw new IllegalStateException("牌谱读取失败", ex); }
        int total = journal.moves().size();
        var rules = FriendRules.forLevel(stored.level());
        var state = rules.start(journal.deck(), Objects.requireNonNullElse(journal.first(), -1), journal.mahjong());
        var players = db.rows(select(FriendTables.SEAT, "uid").where(field("code").eq(code))
                .orderBy(field("position").asc())).stream().map(row -> row.getInt("uid")).toList();
        List<String> playerNames;
        if (!players.isEmpty()) {
            Map<Integer, String> names = new HashMap<>();
            for (var row : db.rows(select("t_user", "userid", "nick_name").where(field("userid").in(players)))) {
                Long id = row.getLong("userid");
                String nick = row.getString("nick_name");
                if (id != null && nick != null && !nick.isBlank()) names.put(id.intValue(), nick.trim());
            }
            playerNames = players.stream().map(id -> names.getOrDefault(id, "玩家" + id)).toList();
        } else {
            playerNames = List.of();
        }
        List<Map<String, Object>> frames = new ArrayList<>(total + 1);
        for (int step = 0; step <= total; step++) {
            if (step > 0) state.apply(journal.moves().get(step - 1));
            var snapshot = new LinkedHashMap<String, Object>();
            snapshot.put("step", step);
            snapshot.put("phase", state.phase());
            snapshot.put("board", state.board(0));
            if (step > 0) snapshot.put("move", journal.moves().get(step - 1));
            var hands = new ArrayList<List<Integer>>(rules.seats);
            for (int i = 0; i < rules.seats; i++) hands.add(List.copyOf(state.hand(i)));
            snapshot.put("hands", hands);
            if ("FINISHED".equals(state.phase())) snapshot.put("points", state.points());
            frames.add(snapshot);
        }
        var out = new LinkedHashMap<String, Object>();
        out.put("code", code);
        out.put("level", rules.level);
        out.put("gameName", rules.displayName);
        out.put("round", round);
        out.put("deal", deal);
        out.put("outcome", stored.outcome());
        out.put("steps", total);
        out.put("players", players);
        out.put("playerNames", playerNames);
        out.put("frames", frames);
        return out;
    }

    private Map<String,Object> frame(Integer uid,int code,int step,FriendTableMapper.Replay stored) {
        if (stored == null) throw new IllegalArgumentException("本局没有可查看的已封存牌谱");
        FriendTables.Journal journal;
        try { journal=json.readValue(stored.journal(),FriendTables.Journal.class); }
        catch (JsonProcessingException ex) { throw new IllegalStateException("牌谱读取失败",ex); }
        int total=journal.moves().size();
        if (step == -1) step=total; // 从下一次发牌回退到上一次的最后一手
        if (step<0 || step>total) throw new IllegalArgumentException("牌谱步数无效");
        var rules=FriendRules.forLevel(stored.level());
        var state=rules.start(journal.deck(),Objects.requireNonNullElse(journal.first(),-1),journal.mahjong());
        for (int i=0;i<step;i++) state.apply(journal.moves().get(i));
        var result=new LinkedHashMap<String,Object>();
        result.put("step",step); result.put("steps",total); result.put("phase",state.phase());
        result.put("outcome",stored.outcome());
        var players = db.rows(select(FriendTables.SEAT, "uid").where(field("code").eq(code))
                .orderBy(field("position").asc())).stream().map(row -> row.getInt("uid")).toList();
        result.put("players",players);
        if (!players.isEmpty()) {
            Map<Integer, String> names = new HashMap<>();
            for (var row : db.rows(select("t_user", "userid", "nick_name").where(field("userid").in(players)))) {
                Long id = row.getLong("userid");
                String nick = row.getString("nick_name");
                if (id != null && nick != null && !nick.isBlank()) names.put(id.intValue(), nick.trim());
            }
            result.put("playerNames", players.stream().map(id -> names.getOrDefault(id, "玩家" + id)).toList());
        } else {
            result.put("playerNames", List.of());
        }
        result.put("board",state.board(uid==null ? 0 : players.indexOf(uid)));
        if (step>0) result.put("move",journal.moves().get(step-1));
        var hands = new ArrayList<List<Integer>>();
        for (int i=0;i<rules.seats;i++) hands.add(state.hand(i));
        result.put("hands",hands);
        if ("FINISHED".equals(state.phase())) result.put("points",state.points());
        return result;
    }

}
