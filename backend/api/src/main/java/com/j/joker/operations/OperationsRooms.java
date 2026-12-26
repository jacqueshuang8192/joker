package com.j.joker.operations;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.j.joker.datasource.FlexStore;
import com.mybatisflex.core.query.QueryWrapper;
import com.mybatisflex.core.query.RawQueryCondition;
import jakarta.servlet.http.HttpServletRequest;
import java.util.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import static com.j.joker.datasource.FlexStore.field;
import static com.j.joker.datasource.FlexStore.select;
import static com.mybatisflex.core.query.QueryMethods.fromUnixTime;
import static org.springframework.http.HttpStatus.*;

/**
 * 运营客服跨玩法牌桌与结算核查接口：
 * 支持好友桌、牛牛邀请码/活动号及百人场桌号的局单检索，并提供牌面花色、牛牛牌型、百人门区及百家乐点数的中文可读解码。
 */
@RestController
@RequestMapping("/ops/rooms")
public class OperationsRooms {
    private static final int PAGE = 50;
    private static final Set<String> KINDS = Set.of("friend", "douniu", "activity", "hundred");
    private final OperationsController access;
    private final FlexStore db;
    private final ObjectMapper json;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private LiveRoomMonitorService liveMonitor;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private HundredEcologyService hundredEcology;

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

    /** 将协议整数牌值（高4位花色、低4位点数）转换为客服可读的扑克符号（如 ♠A、♥10、大王）。 */
    static String formatCard(int code) {
        if (code <= 0) return "牌背";
        int masked = code & 0xFF;
        if (masked == 0x4E) return "小王";
        if (masked == 0x4F) return "大王";
        int pip = masked & 0x0F;
        int suit = masked & 0xF0;
        String suitSymbol = switch (suit) {
            case 0x00 -> "♦";
            case 0x10 -> "♣";
            case 0x20 -> "♥";
            case 0x30 -> "♠";
            case 0x40 -> "★";
            default -> "";
        };
        if (suitSymbol.isEmpty() || pip < 1 || pip > 13) {
            return String.format(Locale.ROOT, "0x%02X", masked);
        }
        String rank = switch (pip) {
            case 1 -> "A";
            case 11 -> "J";
            case 12 -> "Q";
            case 13 -> "K";
            default -> Integer.toString(pip);
        };
        return suitSymbol + rank;
    }

    static String formatCards(List<Integer> cards) {
        if (cards == null || cards.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < cards.size(); i++) {
            if (i > 0) sb.append(' ');
            sb.append(formatCard(cards.get(i)));
        }
        return sb.toString();
    }

    static String formatCards(JsonNode cardsNode) {
        if (cardsNode == null || !cardsNode.isArray() || cardsNode.isEmpty()) return "";
        List<Integer> codes = new ArrayList<>(cardsNode.size());
        for (JsonNode n : cardsNode) codes.add(n.asInt(0));
        return formatCards(codes);
    }

    /** 牛牛牌型编号转中文名称（与游戏引擎 CardType 严格一致）。 */
    static String douniuCardTypeLabel(int id) {
        return switch (id) {
            case -1 -> "金牌牛";
            case 1 -> "无牛";
            case 2 -> "牛一";
            case 3 -> "牛二";
            case 4 -> "牛三";
            case 5 -> "牛四";
            case 6 -> "牛五";
            case 7 -> "牛六";
            case 8 -> "牛七";
            case 9 -> "牛八";
            case 10 -> "牛九";
            case 11 -> "牛牛";
            case 12 -> "顺子牛";
            case 13 -> "五花牛";
            case 14 -> "同花牛";
            case 15 -> "葫芦牛";
            case 16 -> "四炸牛";
            case 17 -> "五小牛";
            case 18 -> "四十大";
            case 19 -> "同花顺";
            default -> "牌型#" + id;
        };
    }

    /** 百人场下注门区编号转中文名称（101 龙虎 / 102 神兽 / 9103 百家乐）。 */
    static String hundredAreaLabel(int level, int area) {
        return switch (level) {
            case 101 -> switch (area) {
                case 1 -> "龙";
                case 2 -> "虎";
                case 3 -> "和";
                default -> "区域#" + area;
            };
            case 102 -> switch (area) {
                case 1 -> "青龙";
                case 2 -> "白虎";
                case 3 -> "朱雀";
                case 4 -> "玄武";
                default -> "区域#" + area;
            };
            case 9103 -> switch (area) {
                case 1 -> "庄";
                case 2 -> "闲";
                case 3 -> "和";
                case 4 -> "庄对";
                case 5 -> "闲对";
                default -> "区域#" + area;
            };
            default -> "区域#" + area;
        };
    }

    private static int baccaratPoint(int card) {
        return Math.min(card & 15, 10) % 10;
    }

    private static int baccaratPoints(List<Integer> hand) {
        int sum = 0;
        for (int c : hand) sum += baccaratPoint(c);
        return sum % 10;
    }

    private static boolean baccaratBankerDraw(int total, int third) {
        return switch (total) {
            case 0, 1, 2 -> true;
            case 3 -> third != 8;
            case 4 -> third >= 2 && third <= 7;
            case 5 -> third >= 4 && third <= 7;
            case 6 -> third == 6 || third == 7;
            default -> false;
        };
    }

    /** 解码百人场本局发牌与胜负摘要（含百家乐补牌后的真实闲/庄手牌与点数）。 */
    static Map<String, Object> decodeHundredDeal(int level, JsonNode cardsNode) {
        var row = new LinkedHashMap<String, Object>();
        List<Integer> codes = new ArrayList<>();
        if (cardsNode != null && cardsNode.isArray()) {
            for (JsonNode n : cardsNode) codes.add(n.asInt(0));
        }
        if (level == 101 && codes.size() >= 2) {
            int dragon = codes.get(0), tiger = codes.get(1);
            int dr = dragon & 15, tr = tiger & 15;
            String verdict = dr == tr ? "和局" : (dr > tr ? "龙赢" : "虎赢");
            row.put("summary", "龙 " + formatCard(dragon) + " vs 虎 " + formatCard(tiger));
            row.put("verdict", verdict);
        } else if (level == 102 && codes.size() >= 5) {
            int house = codes.get(0);
            int hr = house & 15, hs = house >>> 4;
            String[] names = {"青龙", "白虎", "朱雀", "玄武"};
            List<String> detail = new ArrayList<>(4);
            List<String> winners = new ArrayList<>(4);
            for (int i = 0; i < 4; i++) {
                int c = codes.get(i + 1);
                int r = c & 15, s = c >>> 4;
                boolean win = (r == hr) ? (s > hs) : (r > hr);
                detail.add(names[i] + " " + formatCard(c) + (win ? "(胜)" : "(负)"));
                if (win) winners.add(names[i]);
            }
            row.put("summary", "庄 " + formatCard(house) + " ｜ " + String.join(" · ", detail));
            row.put("verdict", winners.isEmpty() ? "庄家通杀" : (winners.size() == 4 ? "四门通赢" : String.join("、", winners) + "胜出"));
        } else if (level == 9103 && codes.size() >= 6) {
            List<Integer> p = new ArrayList<>(List.of(codes.get(0), codes.get(2)));
            List<Integer> b = new ArrayList<>(List.of(codes.get(1), codes.get(3)));
            int pPts = baccaratPoints(p), bPts = baccaratPoints(b);
            if (pPts < 8 && bPts < 8) {
                int cursor = 4;
                boolean draw = pPts <= 5;
                if (draw) p.add(codes.get(cursor++));
                if (draw ? baccaratBankerDraw(bPts, baccaratPoint(p.getLast())) : bPts <= 5) {
                    b.add(codes.get(cursor));
                }
                pPts = baccaratPoints(p);
                bPts = baccaratPoints(b);
            }
            boolean pPair = (p.get(0) & 15) == (p.get(1) & 15);
            boolean bPair = (b.get(0) & 15) == (b.get(1) & 15);
            String verdict = bPts == pPts ? "和局" : (bPts > pPts ? "庄赢" : "闲赢");
            if (bPair) verdict += " · 庄对";
            if (pPair) verdict += " · 闲对";
            row.put("banker_cards", formatCards(b) + "（" + bPts + "点）");
            row.put("player_cards", formatCards(p) + "（" + pPts + "点）");
            row.put("verdict", verdict);
        }
        row.put("card_labels", formatCards(codes));
        row.put("cards", cardsNode);
        return row;
    }

    private Map<Long, String> lookupNickNames(Collection<Long> uids) {
        List<Long> valid = uids.stream()
                .filter(u -> u != null && u > 0 && u != GameActivityReports.SYSTEM_BANKER_UID)
                .distinct().toList();
        if (valid.isEmpty()) return Map.of();
        Map<Long, String> map = new HashMap<>();
        for (var r : db.rows(select("t_user", "userid", "nick_name").where(field("userid").in(valid)))) {
            Long id = r.getLong("userid");
            if (id != null) map.put(id, Objects.toString(r.getString("nick_name"), ""));
        }
        return map;
    }

    private static String displayName(long uid, Map<Long, String> names) {
        if (uid == GameActivityReports.SYSTEM_BANKER_UID) return "系统庄家";
        if (uid <= 0) return "系统";
        return names.getOrDefault(uid, "");
    }

    @GetMapping
    public Map<String,?> search(HttpServletRequest req, @RequestParam(defaultValue="friend") String kind,
                                @RequestParam String code, @RequestParam(defaultValue="0") int offset,
                                @RequestParam(defaultValue="true") boolean activeOnly) {
        access.permit(req,"rooms");
        if (!validReference(kind, code) || offset < 0 || offset > 500_000) throw new ResponseStatusException(BAD_REQUEST);
        // 旧客户端只传 code，继续按好友桌查询。邀请码可重用，先列出活动再选定唯一活动号。
        long number=Long.parseLong(code);
        return switch (kind) {
            case "friend" -> {
                var rooms = db.list(select("joker_friend_table","code","level","owner_uid","phase","round_no","changed_at")
                        .where(field("code").eq(code)));
                var scores = db.list(select("joker_friend_round_score","round_no","uid","points")
                        .where(field("code").eq(code)).orderBy(field("round_no").asc(),field("uid").asc()));
                Set<Long> uids = new HashSet<>();
                for (var r : rooms) if (r.get("owner_uid") instanceof Number n) uids.add(n.longValue());
                for (var s : scores) if (s.get("uid") instanceof Number n) uids.add(n.longValue());
                var names = lookupNickNames(uids);
                for (var r : rooms) {
                    if (r.get("owner_uid") instanceof Number n) r.put("owner_name", displayName(n.longValue(), names));
                }
                for (var s : scores) {
                    if (s.get("uid") instanceof Number n) s.put("nick_name", displayName(n.longValue(), names));
                }
                yield Map.of("rooms", rooms, "scores", scores);
            }
            case "douniu" -> {
                // 通过 idx_t_free_game_activity_invite 先反查主键集合，杜绝对 t_activity.invite_code 做无索引全表扫
                var idRows = db.rows(select("t_free_game_activity", "activity_id")
                        .where(field("invite_code").eq(code))
                        .orderBy(field("activity_id").desc()).limit(offset, PAGE + 1));
                List<Long> actIds = new ArrayList<>(idRows.size());
                for (var r : idRows) {
                    long aid = r.getLong("activity_id", 0L);
                    if (aid > 0L) actIds.add(aid);
                }
                List<Map<String, Object>> acts = actIds.isEmpty() ? List.of() : db.list(
                        activities().and(field("activity_id").in(actIds)).orderBy(field("activity_id").desc()));
                enrichActivityOwnerNames(acts);
                yield Map.of("activities", acts);
            }
            case "activity" -> {
                var rooms = db.list(activities().and(field("activity_id").eq(number)));
                enrichActivityOwnerNames(rooms);
                yield Map.of(
                        "rooms", rooms,
                        "rounds", db.list(settledDouniu(number).select(field("douniu_round_id").as("round_id"),
                                field("round_index"), field("end_time"))
                                .orderBy(field("round_index").desc(), field("t_free_game_round.id").desc()).limit(offset, PAGE + 1)));
            }
            default -> {
                var roundQuery = closedHundred(number);
                if (activeOnly) {
                    roundQuery.and(new RawQueryCondition(
                            "(EXISTS (SELECT 1 FROM joker_hundred_order o WHERE o.round_id = joker_hundred_round.id)"
                            + " OR CAST(bankers AS CHAR) NOT LIKE '%999999999%')"));
                }
                yield Map.of(
                        "rooms",db.list(select("joker_hundred_room","tid","level_id","banker_seats","min_capital","area_limit","bet_seconds").where(field("tid").eq(number))),
                        "rounds",db.list(roundQuery.select(field("id").as("round_id"),
                                fromUnixTime(field("closed_at").divide(1000)).as("end_time"))
                                .orderBy(field("closed_at").desc(),field("id").desc()).limit(offset,PAGE + 1)));
            }
        };
    }

    private static QueryWrapper activities() {
        return select("t_activity","activity_id","invite_code","owner_id","status","group_id").where(field("level").eq(302));
    }

    private void enrichActivityOwnerNames(List<Map<String, Object>> rows) {
        if (rows == null || rows.isEmpty()) return;
        Set<Long> uids = new HashSet<>();
        for (var r : rows) {
            if (r.get("owner_id") instanceof Number n && n.longValue() > 0) uids.add(n.longValue());
        }
        if (uids.isEmpty()) return;
        var names = lookupNickNames(uids);
        for (var r : rows) {
            if (r.get("owner_id") instanceof Number n && n.longValue() > 0) {
                r.put("owner_name", displayName(n.longValue(), names));
            }
        }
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
        Set<Long> balanceUids = new HashSet<>();
        String rawBalances = Objects.toString(row.get("balances"), "");
        for (String entry : rawBalances.split(",")) {
            String[] fields = entry.split(":");
            if (fields.length == 3) {
                try { balanceUids.add(Long.parseLong(fields[0])); } catch (NumberFormatException ignored) { }
            }
        }
        var names = lookupNickNames(balanceUids);
        for (JsonNode seat : history.path("userinfos")) {
            var display = seats.addObject();
            for (String field : List.of("uid","nickName","isZhuang","cardType","grab","xiazhu","score","cards")) {
                if (seat.has(field)) display.set(field,seat.get(field));
            }
            if (seat.has("cardType") && seat.get("cardType").canConvertToInt()) {
                display.put("card_type_label", douniuCardTypeLabel(seat.get("cardType").asInt()));
            }
            if (seat.has("cards") && seat.get("cards").isArray()) {
                display.put("card_labels", formatCards(seat.get("cards")));
            }
        }
        details.put("seats", seats);
        var side = history.path("side");
        if (side.isObject()) {
            details.put("sideDealer", db.list(select("joker_douniu_side_ledger","dealer_uid","dealer_delta")
                    .where(field("round_id").eq(id)).and(field("activity_id").eq(activity))));
            details.put("sideOrders", side.path("positions"));
        }
        var balances = new ArrayList<Map<String,Object>>();
        for (String entry : rawBalances.split(",")) {
            String[] fields = entry.split(":");
            if (fields.length == 3) {
                Map<String, Object> b = new LinkedHashMap<>();
                b.put("uid", fields[0]);
                try {
                    long uid = Long.parseLong(fields[0]);
                    b.put("nick_name", displayName(uid, names));
                } catch (NumberFormatException ignored) {
                    b.put("nick_name", "");
                }
                b.put("before_chips", fields[1]);
                b.put("after_chips", fields[2]);
                balances.add(b);
            }
        }
        details.put("balances", balances);
        return details;
    }

    private Map<String,?> hundred(long tid, String id, int offset) throws Exception {
        // 牌序在开盘时已入库。先用桌号和局号确认封盘回执，成功后才能读取该局订单与牌面。
        var rounds = db.list(closedHundred(tid).select(field("cards"),field("bankers"),field("receipt")).and(field("id").eq(id)));
        if (rounds.isEmpty()) throw new ResponseStatusException(NOT_FOUND);
        var round = rounds.getFirst();
        int level = (int) (tid >>> 16);
        JsonNode cardsNode = json.readTree((String) round.get("cards"));
        JsonNode bankersNode = json.readTree((String) round.get("bankers"));
        JsonNode receiptsNode = json.readTree((String) round.get("receipt"));
        var orders = db.list(select("joker_hundred_order","uid","request_id","area","chips").where(field("round_id").eq(id))
                .orderBy(field("uid").asc(),field("request_id").asc()).limit(offset,PAGE + 1));

        Set<Long> uids = new HashSet<>();
        if (bankersNode.isArray()) for (JsonNode b : bankersNode) uids.add(b.path("uid").asLong(0));
        if (receiptsNode.isArray()) for (JsonNode r : receiptsNode) uids.add(r.path("uid").asLong(0));
        for (var o : orders) if (o.get("uid") instanceof Number n) uids.add(n.longValue());
        var names = lookupNickNames(uids);

        List<Map<String, Object>> bankers = new ArrayList<>();
        if (bankersNode.isArray()) {
            for (JsonNode b : bankersNode) {
                long uid = b.path("uid").asLong(0);
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("uid", uid);
                item.put("nick_name", displayName(uid, names));
                if (b.has("chips")) item.put("chips", b.get("chips").asLong());
                if (b.has("capital")) item.put("capital", b.get("capital").asLong());
                bankers.add(item);
            }
        }
        List<Map<String, Object>> receipts = new ArrayList<>();
        if (receiptsNode.isArray()) {
            for (JsonNode r : receiptsNode) {
                long uid = r.path("uid").asLong(0);
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("uid", uid);
                item.put("nick_name", displayName(uid, names));
                var fields = r.fields();
                while (fields.hasNext()) {
                    var entry = fields.next();
                    if (!"uid".equals(entry.getKey())) item.put(entry.getKey(), entry.getValue());
                }
                receipts.add(item);
            }
        }
        for (var o : orders) {
            if (o.get("uid") instanceof Number n) {
                o.put("nick_name", displayName(n.longValue(), names));
            }
            if (o.get("area") instanceof Number a) {
                o.put("area_label", hundredAreaLabel(level, a.intValue()));
            }
        }
        return Map.of(
                "deal", List.of(decodeHundredDeal(level, cardsNode)),
                "bankers", bankers,
                "receipts", receipts,
                "orders", orders);
    }

    /** 实时牌桌与百人场运行态势监控（仅需 rooms 权限，严禁返回未开奖底牌与订单财务数据）。 */
    @GetMapping("/live-monitor")
    @org.springframework.transaction.annotation.Transactional(
            readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public Map<String, Object> liveMonitor(HttpServletRequest req,
                                           @RequestParam(defaultValue = "all") String phase,
                                           @RequestParam(required = false) Integer level,
                                           @RequestParam(defaultValue = "100") int limit) {
        access.permit(req, "rooms");
        if (liveMonitor == null) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "实时牌桌监控服务未就绪");
        return liveMonitor.snapshot(phase, level, limit);
    }

    /** 导出实时牌桌与百人场监控 CSV。 */
    @GetMapping("/live-monitor.csv")
    @org.springframework.transaction.annotation.Transactional(
            readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public void exportLiveMonitor(HttpServletRequest req, jakarta.servlet.http.HttpServletResponse res,
                                  @RequestParam(defaultValue = "hundred") String section,
                                  @RequestParam(defaultValue = "all") String phase,
                                  @RequestParam(required = false) Integer level) throws java.io.IOException {
        String who = access.permit(req, "rooms");
        if (liveMonitor == null) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "实时牌桌监控服务未就绪");
        LiveRoomMonitorService.validateCsvSection(section);
        Map<String, Object> data = liveMonitor.snapshot(phase, level, 100);
        var out = CsvExport.begin(res, "live-monitor-" + section + ".csv");
        liveMonitor.writeCsv(out, section, data);
        access.auditNewTx(who, "导出实时牌桌监控", section,
                "phase=" + phase + (level != null ? " · level=" + level : ""));
    }

    /** 百人场庄家生态、门区下注结构与限红利用率监控（rooms 或 ledger 权限，严禁输出底牌 cards，100% support 安全）。 */
    @GetMapping("/hundred-ecology")
    @org.springframework.transaction.annotation.Transactional(
            readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public Map<String, Object> hundredEcology(HttpServletRequest req,
                                              @RequestParam(defaultValue = "14") int days,
                                              @RequestParam(required = false) Integer tid,
                                              @RequestParam(defaultValue = "false") boolean refresh) {
        access.permitAny(req, "rooms", "ledger");
        if (hundredEcology == null) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "百人场庄家生态监控服务未就绪");
        return hundredEcology.analyze(days, tid, refresh);
    }

    /** 导出百人场庄家生态与门区限红利用率 CSV。 */
    @GetMapping("/hundred-ecology.csv")
    @org.springframework.transaction.annotation.Transactional(
            readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public void exportHundredEcology(HttpServletRequest req, jakarta.servlet.http.HttpServletResponse res,
                                     @RequestParam(defaultValue = "14") int days,
                                     @RequestParam(required = false) Integer tid,
                                     @RequestParam(defaultValue = "tables") String section) throws java.io.IOException {
        String who = access.permitAny(req, "rooms", "ledger");
        if (hundredEcology == null) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "百人场庄家生态监控服务未就绪");
        HundredEcologyService.validateCsvSection(section);
        Map<String, Object> data = hundredEcology.analyze(days, tid, false);
        var out = CsvExport.begin(res, "hundred-ecology-" + section.strip() + "-" + days + "d.csv");
        hundredEcology.writeCsv(out, section, data);
        access.auditNewTx(who, "导出百人场庄家生态与门区限红报表", section.strip() + "/" + days + "d",
                tid == null ? "all" : ("tid=" + tid));
    }
}
