package com.j.joker.operations;

import com.j.joker.datasource.FlexStore;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import com.mybatisflex.core.query.QueryWrapper;
import static com.mybatisflex.core.query.QueryMethods.fromUnixTime;
import static com.j.joker.datasource.FlexStore.field;
import static com.j.joker.datasource.FlexStore.select;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/ops/rooms")
public class OperationsRooms {
    private static final int PAGE = 50;
    private static final Set<String> KINDS = Set.of("friend", "douniu", "activity", "hundred");
    private final OperationsController access;
    private final FlexStore db;
    private final ObjectMapper json;

    OperationsRooms(OperationsController access, FlexStore db, ObjectMapper json) {
        this.access = access;
        this.db = db;
        this.json = json;
    }

    @ModelAttribute
    void noCache(jakarta.servlet.http.HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
    }

    // 邀请码按字符串查找，可保留前导零；活动号和桌号在各自玩法内使用。
    static boolean validReference(String kind, String code) {
        return KINDS.contains(kind) && code != null && code.matches("[0-9]{1,18}")
                && Long.parseLong(code) > 0;
    }

    @GetMapping
    public Map<String,?> search(HttpServletRequest req, @RequestParam(defaultValue="friend") String kind,
                                @RequestParam String code, @RequestParam(defaultValue="0") int offset) {
        access.permit(req,"rooms");
        if (!validReference(kind, code) || offset < 0) throw new ResponseStatusException(BAD_REQUEST);
        // 旧客户端只传 code，继续按好友桌查询。邀请码可重用，先列出活动再选定唯一活动号。
        long number=Long.parseLong(code);
        return switch (kind) {
            case "friend" -> Map.of(
                    "rooms",db.list(select("joker_friend_table","code","level","owner_uid","phase","round_no","changed_at")
                            .where(field("code").eq(code))),
                    "scores",db.list(select("joker_friend_round_score","round_no","uid","points")
                            .where(field("code").eq(code)).orderBy(field("round_no").asc(),field("uid").asc())));
            case "douniu" -> Map.of("activities",db.list(activities().and(field("invite_code").eq(code))
                    .orderBy(field("activity_id").desc()).limit(offset,PAGE)));
            case "activity" -> Map.of(
                    "rooms",db.list(activities().and(field("activity_id").eq(number))),
                    "rounds",db.list(settledDouniu(number).select(field("douniu_round_id").as("round_id"),
                            field("round_index"),field("end_time"))
                            .orderBy(field("round_index").desc(),field("t_free_game_round.id").desc()).limit(offset,PAGE)));
            default -> Map.of(
                    "rooms",db.list(select("joker_hundred_room","tid","level_id","banker_seats").where(field("tid").eq(number))),
                    "rounds",db.list(closedHundred(number).select(field("id").as("round_id"),
                            fromUnixTime(field("closed_at").divide(1000)).as("end_time"))
                            .orderBy(field("closed_at").desc(),field("id").desc()).limit(offset,PAGE)));
        };
    }

    private static QueryWrapper activities() {
        return select("t_activity","activity_id","invite_code","owner_id","status","group_id").where(field("level").eq(302));
    }

    private static QueryWrapper settledDouniu(long activity) {
        return QueryWrapper.create().from("t_free_game_round").innerJoin("joker_douniu_settlement")
                .on(field("joker_douniu_settlement.round_id").eq(field("t_free_game_round.douniu_round_id")))
                .where(field("t_free_game_round.level").eq(302)).and(field("t_free_game_round.activity_id").eq(activity));
    }

    private static QueryWrapper closedHundred(long tid) {
        return QueryWrapper.create().from("joker_hundred_round").where(field("tid").eq(tid))
                .and(field("closed_at").isNotNull()).and(field("receipt").isNotNull());
    }

    @GetMapping("/round")
    public Map<String,?> detail(HttpServletRequest req, @RequestParam String kind, @RequestParam long code,
                                @RequestParam UUID id, @RequestParam(defaultValue="0") int offset) throws Exception {
        access.permit(req,"rooms");
        if (code <= 0 || offset < 0) throw new ResponseStatusException(BAD_REQUEST);
        return switch (kind) {
            case "activity" -> douniu(code, id.toString());
            case "hundred" -> hundred(code, id.toString(), offset);
            default -> throw new ResponseStatusException(BAD_REQUEST);
        };
    }

    private Map<String,?> douniu(long activity, String id) throws Exception {
        // 战绩与资金回执在同一事务内提交。对局中的快照不在客服可见范围内。
        var rows = db.list(settledDouniu(activity).select(field("t_free_game_round.content"),field("joker_douniu_settlement.balances"))
                .and(field("douniu_round_id").eq(id)));
        if (rows.isEmpty()) throw new ResponseStatusException(NOT_FOUND);
        var row = rows.getFirst();
        JsonNode history = json.readTree((String)row.get("content"));
        var details = new LinkedHashMap<String,Object>();
        var seats = json.createArrayNode();
        for (JsonNode seat : history.path("userinfos")) {
            var display = seats.addObject();
            for (String field : List.of("uid","nickName","isZhuang","cardType","grab","xiazhu","score","cards")) {
                if (seat.has(field)) display.set(field,seat.get(field));
            }
        }
        details.put("seats", seats);
        var side = history.path("side");
        if (side.isObject()) {
            details.put("sideDealer", db.list(select("joker_douniu_side_ledger","dealer_uid","dealer_delta")
                    .where(field("round_id").eq(id)).and(field("activity_id").eq(activity))));
            details.put("sideOrders", side.path("positions"));
        }
        var balances = new java.util.ArrayList<Map<String,String>>();
        for (String entry : row.get("balances").toString().split(",")) {
            String[] fields = entry.split(":");
            if (fields.length == 3) balances.add(Map.of("uid",fields[0],"before_chips",fields[1],"after_chips",fields[2]));
        }
        details.put("balances", balances);
        return details;
    }

    private Map<String,?> hundred(long tid, String id, int offset) throws Exception {
        // 牌序在开盘时已入库。先用桌号和局号确认封盘回执，成功后才能读取该局订单与牌面。
        var rounds = db.list(closedHundred(tid).select(field("cards"),field("bankers"),field("receipt")).and(field("id").eq(id)));
        if (rounds.isEmpty()) throw new ResponseStatusException(NOT_FOUND);
        var round = rounds.getFirst();
        return Map.of("deal", List.of(Map.of("cards", json.readTree((String)round.get("cards")))),
                "bankers", json.readTree((String)round.get("bankers")), "receipts", json.readTree((String)round.get("receipt")),
                "orders", db.list(select("joker_hundred_order","uid","request_id","area","chips").where(field("round_id").eq(id))
                        .orderBy(field("uid").asc(),field("request_id").asc()).limit(offset,PAGE)));
    }
}
