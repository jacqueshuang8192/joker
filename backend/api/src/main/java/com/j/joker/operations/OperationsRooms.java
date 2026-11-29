package com.j.joker.operations;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/ops/rooms")
public class OperationsRooms {
    private static final int PAGE = 50;
    private static final Set<String> KINDS = Set.of("friend", "douniu", "activity", "hundred");
    private final OperationsController access;
    private final JdbcTemplate db;
    private final ObjectMapper json;

    OperationsRooms(OperationsController access, Channels channels, ObjectMapper json) {
        this.access = access;
        this.db = channels.db;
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
        access.operator(req, "support");
        if (!validReference(kind, code) || offset < 0) throw new ResponseStatusException(BAD_REQUEST);
        // 旧客户端只传 code，继续按好友桌查询。邀请码可重用，先列出活动再选定唯一活动号。
        return switch (kind) {
            case "friend" -> Map.of("rooms", db.queryForList("""
                    SELECT code,level,owner_uid,phase,round_no,changed_at FROM joker_friend_table WHERE code=?""", code),
                    "scores", db.queryForList("""
                    SELECT round_no,uid,points FROM joker_friend_round_score WHERE code=? ORDER BY round_no,uid""", code));
            case "douniu" -> Map.of("activities", db.queryForList("""
                    SELECT activity_id,invite_code,owner_id,status,group_id FROM t_activity
                    WHERE level=302 AND invite_code=? ORDER BY activity_id DESC LIMIT ? OFFSET ?""", code, PAGE, offset));
            case "activity" -> Map.of("rooms", db.queryForList("""
                    SELECT activity_id,invite_code,owner_id,status,group_id FROM t_activity WHERE level=302 AND activity_id=?""", code),
                    "rounds", db.queryForList("""
                    SELECT r.douniu_round_id AS round_id,r.round_index,r.end_time FROM t_free_game_round r
                    JOIN joker_douniu_settlement s ON s.round_id=r.douniu_round_id
                    WHERE r.level=302 AND r.activity_id=? ORDER BY r.round_index DESC,r.id DESC LIMIT ? OFFSET ?""",
                    code, PAGE, offset));
            default -> Map.of("rooms", db.queryForList("""
                    SELECT tid,level_id,banker_seats FROM joker_hundred_room WHERE tid=?""", code),
                    "rounds", db.queryForList("""
                    SELECT id AS round_id,FROM_UNIXTIME(closed_at/1000) AS end_time FROM joker_hundred_round
                    WHERE tid=? AND closed_at IS NOT NULL AND receipt IS NOT NULL ORDER BY closed_at DESC,id DESC LIMIT ? OFFSET ?""",
                    code, PAGE, offset));
        };
    }

    @GetMapping("/round")
    public Map<String,?> detail(HttpServletRequest req, @RequestParam String kind, @RequestParam long code,
                                @RequestParam UUID id, @RequestParam(defaultValue="0") int offset) throws Exception {
        access.operator(req, "support");
        if (code <= 0 || offset < 0) throw new ResponseStatusException(BAD_REQUEST);
        return switch (kind) {
            case "activity" -> douniu(code, id.toString());
            case "hundred" -> hundred(code, id.toString(), offset);
            default -> throw new ResponseStatusException(BAD_REQUEST);
        };
    }

    private Map<String,?> douniu(long activity, String id) throws Exception {
        // 战绩与资金回执在同一事务内提交。对局中的快照不在客服可见范围内。
        var rows = db.query("""
                SELECT r.content,s.balances FROM t_free_game_round r JOIN joker_douniu_settlement s
                ON s.round_id=r.douniu_round_id WHERE r.level=302 AND r.activity_id=? AND r.douniu_round_id=?""",
                (rs, i) -> Map.of("content",rs.getString(1),"balances",rs.getString(2)), activity, id);
        if (rows.isEmpty()) throw new ResponseStatusException(NOT_FOUND);
        var row = rows.getFirst();
        JsonNode history = json.readTree(row.get("content"));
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
            details.put("sideDealer", db.queryForList("""
                    SELECT dealer_uid,dealer_delta FROM joker_douniu_side_ledger WHERE round_id=? AND activity_id=?""", id, activity));
            details.put("sideOrders", side.path("positions"));
        }
        var balances = new java.util.ArrayList<Map<String,String>>();
        for (String entry : row.get("balances").split(",")) {
            String[] fields = entry.split(":");
            if (fields.length == 3) balances.add(Map.of("uid",fields[0],"before_chips",fields[1],"after_chips",fields[2]));
        }
        details.put("balances", balances);
        return details;
    }

    private Map<String,?> hundred(long tid, String id, int offset) throws Exception {
        // 牌序在开盘时已入库。先用桌号和局号确认封盘回执，成功后才能读取该局订单与牌面。
        var rounds = db.query("""
                SELECT cards,bankers,receipt FROM joker_hundred_round WHERE tid=? AND id=?
                AND closed_at IS NOT NULL AND receipt IS NOT NULL""",
                (rs, i) -> List.of(rs.getString(1),rs.getString(2),rs.getString(3)), tid, id);
        if (rounds.isEmpty()) throw new ResponseStatusException(NOT_FOUND);
        var round = rounds.getFirst();
        return Map.of("deal", List.of(Map.of("cards", json.readTree(round.get(0)))),
                "bankers", json.readTree(round.get(1)), "receipts", json.readTree(round.get(2)),
                "orders", db.queryForList("""
                        SELECT uid,request_id,area,chips FROM joker_hundred_order WHERE round_id=?
                        ORDER BY uid,request_id LIMIT ? OFFSET ?""", id, PAGE, offset));
    }
}
