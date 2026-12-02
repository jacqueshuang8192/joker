package com.j.joker.operations;

import com.j.joker.datasource.FlexStore;
import com.j.joker.game.tables.domain.FriendRules;
import com.mybatisflex.core.query.QueryWrapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import static com.j.joker.datasource.FlexStore.field;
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
    public record Catalog(boolean pureJava, List<Game> games) {}

    @GetMapping("/ops/workbench/game-catalog")
    public Catalog catalog(HttpServletRequest request, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        access.permit(request, "rooms");
        if (!pureJava) return new Catalog(false, List.of());

        // 经典桌与拼庄桌属于同一场次。运营移除所有桌后，仍显示规则与零张配置桌。
        var level = field("level_id");
        var query = QueryWrapper.create().select(level, count().as("table_count"))
                .from("joker_hundred_room").where(level.in(HUNDRED_GAMES.keySet())).groupBy(level);
        Map<Integer, Integer> tableCounts = new HashMap<>();
        for (var row : db.rows(query)) {
            tableCounts.put(row.getInt("level_id"), row.getInt("table_count"));
        }
        return new Catalog(true, definitions(tableCounts));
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
