package com.j.joker.operations;

import com.j.joker.datasource.FlexStore;
import com.j.joker.game.tables.domain.FriendRules;
import com.mybatisflex.core.query.QueryWrapper;
import com.mybatisflex.core.row.Row;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import static com.j.joker.datasource.FlexStore.field;
import static com.j.joker.datasource.FlexStore.select;
import static com.mybatisflex.core.query.QueryMethods.count;

/** 运营查看纯 Java 实际实现的场次。旧大厅的 t_game 配置由原报表单独提供。 */
@RestController
public class OperationsGameCatalog {
    private static final Map<Integer, String> HUNDRED_GAMES =
            Map.of(101, "百人龙虎", 102, "百人神兽", 9103, "百家乐");

    private final OperationsController access;
    private final FlexStore db;
    private final boolean pureJava;

    OperationsGameCatalog(OperationsController access, FlexStore db,
                          @Value("${JOKER_PURE_JAVA:false}") boolean pureJava) {
        this.access = access;
        this.db = db;
        this.pureJava = pureJava;
    }

    public record Game(int level, String name, String category, Integer seats, Integer tableCount) {}
    public record Catalog(boolean pureJava, List<Game> games, List<Map<String, Object>> hundredTables) {}
    public record HundredRoomSpec(Integer bankerSeats, Integer minCapital, Integer maxRounds,
                                  Integer areaLimit, Integer betSeconds) {}

    @GetMapping("/ops/workbench/game-catalog")
    public Catalog catalog(HttpServletRequest request, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        access.permit(request, "rooms");
        if (!pureJava) return new Catalog(false, List.of(), List.of());

        // 经典桌与拼庄桌属于同一场次。运营移除所有桌后，仍显示规则与零张配置桌。
        var level = field("level_id");
        var query = QueryWrapper.create().select(level, count().as("table_count"))
                .from("joker_hundred_room").where(level.in(HUNDRED_GAMES.keySet())).groupBy(level);
        Map<Integer, Integer> tableCounts = new HashMap<>();
        for (var row : db.rows(query)) {
            tableCounts.put(row.getInt("level_id"), row.getInt("table_count"));
        }
        var hundredTables = db.list(select("joker_hundred_room",
                "tid", "level_id", "banker_seats", "min_capital", "max_rounds", "area_limit", "bet_seconds")
                .where(level.in(HUNDRED_GAMES.keySet()))
                .orderBy(level.asc(), field("tid").asc()));
        for (var t : hundredTables) {
            enrichHundredTable(t);
        }
        return new Catalog(true, definitions(tableCounts), hundredTables);
    }

    /**
     * 在线调整纯 Java 百人场牌桌参数（上庄门槛、连庄上限、单区限红、下注秒数、拼庄席数）。
     * 修改在下一局开盘时由 HundredLedger.lockRoom 自动读取生效，当前进行中的牌局保持原快照限额不受影响。
     */
    @Transactional(rollbackFor = Exception.class)
    @PostMapping(value = "/ops/workbench/hundred-rooms/{tid}", headers = "X-Joker-Ops=1", consumes = "application/json")
    public Map<String, Object> updateHundredRoom(HttpServletRequest request, HttpServletResponse response,
                                                 @PathVariable int tid,
                                                 @RequestBody(required = false) HundredRoomSpec body) {
        response.setHeader("Cache-Control", "no-store");
        String operator = access.permit(request, "settings");
        if (!pureJava) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "当前未启用纯 Java 百人场引擎");
        }
        if (body == null || body.bankerSeats() == null || body.minCapital() == null
                || body.maxRounds() == null || body.areaLimit() == null || body.betSeconds() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请完整填写百人场各项桌台参数");
        }
        var locked = db.list(select("joker_hundred_room",
                "tid", "level_id", "banker_seats", "min_capital", "max_rounds", "area_limit", "bet_seconds")
                .where(field("tid").eq(tid)).forUpdate());
        if (locked.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "未找到该百人场牌桌 #" + tid);
        }
        Map<String, Object> current = locked.getFirst();
        int levelId = ((Number) current.get("level_id")).intValue();
        if (!HUNDRED_GAMES.containsKey(levelId)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "不支持的百人场次 " + levelId);
        }
        validateHundredSpec(tid, body);

        db.update("joker_hundred_room",
                Row.of("banker_seats", body.bankerSeats())
                        .set("min_capital", body.minCapital())
                        .set("max_rounds", body.maxRounds())
                        .set("area_limit", body.areaLimit())
                        .set("bet_seconds", body.betSeconds()),
                field("tid").eq(tid));

        String gameName = HUNDRED_GAMES.getOrDefault(levelId, "百人桌");
        access.audit(operator, "调整百人场参数", Integer.toString(tid),
                String.format("%s #%d · 庄席 %d · 门槛 %d · 连庄 %d 局 · 单区限红 %d · 下注 %d 秒",
                        gameName, tid, body.bankerSeats(), body.minCapital(),
                        body.maxRounds(), body.areaLimit(), body.betSeconds()));

        var updated = new HashMap<>(current);
        updated.put("banker_seats", body.bankerSeats());
        updated.put("min_capital", body.minCapital());
        updated.put("max_rounds", body.maxRounds());
        updated.put("area_limit", body.areaLimit());
        updated.put("bet_seconds", body.betSeconds());
        enrichHundredTable(updated);
        return updated;
    }

    static void validateHundredSpec(int tid, HundredRoomSpec body) {
        int seats = body.bankerSeats();
        int minCap = body.minCapital();
        int maxRounds = body.maxRounds();
        int areaLimit = body.areaLimit();
        int betSeconds = body.betSeconds();
        if (seats < 1 || seats > 6) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "庄席数须在 1 至 6 之间");
        }
        int tableIndex = tid & 65535;
        if (tableIndex == 1 && seats != 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "经典单庄桌庄席数固定为 1");
        }
        if (tableIndex == 2 && seats < 2) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "拼庄桌庄席数须在 2 至 6 之间");
        }
        if (minCap < 100 || minCap > 500_000_000 || minCap % 100 != 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "上庄门槛须为 100 的整数倍且范围在 100 ~ 500,000,000");
        }
        if (maxRounds < 1 || maxRounds > 1000) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "连庄上限须在 1 至 1000 局之间");
        }
        if (areaLimit < 100 || areaLimit > 500_000_000 || areaLimit % 100 != 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "单区限红须为 100 的整数倍且范围在 100 ~ 500,000,000");
        }
        if (betSeconds < 5 || betSeconds > 3600) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "下注时长须在 5 至 3600 秒之间");
        }
    }

    private static void enrichHundredTable(Map<String, Object> t) {
        Object rawLvl = t.get("level_id");
        int lvl = rawLvl instanceof Number n ? n.intValue() : 0;
        Object rawSeats = t.get("banker_seats");
        int seats = rawSeats instanceof Number n ? n.intValue() : 1;
        t.put("game_name", HUNDRED_GAMES.getOrDefault(lvl, "百人桌"));
        t.put("mode_label", seats > 1 ? "拼庄桌(" + seats + "席)" : "经典单庄桌");
    }

    static List<Game> definitions(Map<Integer, Integer> tableCounts) {
        List<Game> games = new ArrayList<>();
        games.add(new Game(302, "牛牛", "douniu", null, null));
        for (FriendRules rules : FriendRules.values()) {
            games.add(new Game(rules.level, rules.displayName, "friend", rules.seats, null));
        }
        HUNDRED_GAMES.forEach((id, name) ->
                games.add(new Game(id, name, "hundred", null, tableCounts.getOrDefault(id, 0))));
        games.sort(Comparator.comparingInt(Game::level));
        return games;
    }
}
