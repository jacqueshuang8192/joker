package com.j.joker.operations;

import static com.j.joker.datasource.FlexStore.field;
import static com.j.joker.datasource.FlexStore.select;
import static com.mybatisflex.core.query.QueryMethods.coalesce;
import static com.mybatisflex.core.query.QueryMethods.fromUnixTime;
import static com.mybatisflex.core.query.QueryMethods.number;
import static org.springframework.http.HttpStatus.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.j.joker.cache.CacheManager;
import com.j.joker.constants.Constants;
import com.j.joker.datasource.FlexStore;
import com.j.joker.mapper.FriendTableMapper;
import com.mybatisflex.core.query.QueryColumn;
import com.mybatisflex.core.query.QueryWrapper;
import com.mybatisflex.core.row.Row;
import com.mybatisflex.core.row.RowKey;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/**
 * 玩家跨玩法一体化服务档案：
 * 按 UID 聚合账号绑定态、全量资产（含冻结筹码占用）、订单、派卡、筹码买兑、保险柜流水、兑换、工单、俱乐部及好友桌/牛牛/百人场对局记录。
 */
@RestController
@RequestMapping("/ops/workbench/players/{uid}")
@RequiredArgsConstructor
public class PlayerServiceProfile {
    private static final int RECENT = 20;
    private final FlexStore db;
    private final OperationsController access;
    private final FriendTableMapper rooms;
    private final PlayerIdentityStore identities;
    private final ObjectMapper json;

    @ModelAttribute void noCache(HttpServletResponse res) { res.setHeader("Cache-Control","no-store"); }

    private static QueryColumn balanceField(String column, String label) {
        return coalesce(field(column), number(0)).as(label);
    }

    static String maskPhone(String raw) {
        if (raw == null || raw.isBlank()) return "未绑定";
        String s = raw.trim();
        if (s.length() >= 11) {
            return s.substring(0, 3) + "****" + s.substring(s.length() - 4);
        }
        return "已绑定";
    }

    static String vaultTypeLabel(Object rawType) {
        int type = rawType instanceof Number n ? n.intValue() : -1;
        return switch (type) {
            case 0 -> "存入保险柜";
            case 1 -> "取出至钱包";
            case 3 -> "提取房主收益";
            default -> "操作#" + Objects.toString(rawType, "");
        };
    }

    private Map<String, Object> readAssets(long uid) {
        String shard = "bullfight_gameinfo" + Math.floorMod(uid, 10);
        var rows = db.list(QueryWrapper.create().select(
                        balanceField("t_user.card_count", "card_count"),
                        coalesce(field("t_user.joker_card_sql"), number(0)).as("joker_card_sql"),
                        balanceField(shard + ".money", "gold"),
                        balanceField(shard + ".money_repository", "vault_gold"),
                        balanceField(shard + ".chip", "chips"),
                        field("t_free_game_total.user_id").as("points_row_uid"),
                        balanceField("t_free_game_total.total", "points"),
                        balanceField("t_user.point", "legacy_points"),
                        balanceField("t_user.gift_gold", "claimable_income"),
                        balanceField("t_user.gift_gold_count", "total_income"),
                        balanceField("t_user.yaoqing_roomcards", "yaoqing_roomcards"))
                .from("t_user")
                .leftJoin(shard).on(field(shard + ".mid").eq(field("t_user.userid")))
                .leftJoin("t_free_game_total").on(field("t_free_game_total.user_id").eq(field("t_user.userid")))
                .where(field("t_user.userid").eq(uid)).limit(1));
        if (rows.isEmpty()) return Map.of();
        var assets = new LinkedHashMap<String, Object>(rows.getFirst());
        Object pointsRowUid = assets.remove("points_row_uid");
        Object legacyPoints = assets.remove("legacy_points");
        long currentPts = assets.get("points") instanceof Number n ? n.longValue() : 0L;
        long oldPts = legacyPoints instanceof Number n ? n.longValue() : 0L;
        if (pointsRowUid == null && currentPts == 0L && oldPts > 0L) {
            assets.put("points", oldPts);
        }
        boolean migrated = assets.remove("joker_card_sql") instanceof Number n && n.intValue() != 0;
        if (!migrated) {
            var cache = CacheManager.getCache();
            try {
                String old = cache.hget(Constants.PLAYER_ROOM_CARD, Long.toString(uid));
                if (old != null && !old.isBlank()) assets.put("card_count", Integer.parseInt(old.trim()));
            } catch (Exception ignored) {
            } finally {
                CacheManager.releaseCache(cache);
            }
        }
        return assets;
    }

    private Map<String, Object> readChipHold(long uid) {
        Map<String, Object> hold = new LinkedHashMap<>();
        boolean held = false;
        List<String> reasons = new ArrayList<>();
        if (uid <= Integer.MAX_VALUE) {
            var sideRows = db.rows(com.mybatisflex.core.query.QueryWrapper.create()
                    .select(
                            field("joker_douniu_side_hold.round_id").as("round_id"),
                            field("joker_douniu_side_hold.before_chips").as("before_chips"),
                            field("joker_hundred_round.tid").as("hundred_tid"))
                    .from("joker_douniu_side_hold")
                    .leftJoin("joker_hundred_round").on(field("joker_hundred_round.id").eq(field("joker_douniu_side_hold.round_id")))
                    .where(field("joker_douniu_side_hold.uid").eq((int) uid)));
            if (!sideRows.isEmpty()) {
                held = true;
                Row side = sideRows.getFirst();
                String roundId = side.getString("round_id");
                int hundredTid = side.getInt("hundred_tid", 0);
                if (hundredTid > 0) {
                    hold.put("hundredRoundId", roundId);
                    hold.put("hundredTid", hundredTid);
                    hold.put("hundredBeforeChips", side.getInt("before_chips"));
                    reasons.add("百人场下注结算占用中（桌号 " + hundredTid + "，局号 " + roundId + "）");
                } else {
                    hold.put("douniuRoundId", roundId);
                    hold.put("douniuBeforeChips", side.getInt("before_chips"));
                    reasons.add("牛牛外围结算占用中（局号 " + roundId + "）");
                }
            }
            var bankerRows = db.rows(select("joker_hundred_banker", "tid", "served", "retiring")
                    .where(field("uid").eq((int) uid)).orderBy(field("seq").asc()));
            if (!bankerRows.isEmpty()) {
                held = true;
                List<Map<String, Object>> queues = new ArrayList<>(bankerRows.size());
                for (Row b : bankerRows) {
                    int tid = b.getInt("tid", 0);
                    int served = b.getInt("served", 0);
                    boolean retiring = b.getBoolean("retiring", false);
                    queues.add(Map.of("tid", tid, "level", tid >>> 16, "served", served, "retiring", retiring));
                    reasons.add("百人场桌号 " + tid + (served > 0 ? " 在庄中" : " 排队候庄中")
                            + (retiring ? "（已申请下庄）" : ""));
                }
                hold.put("hundredBankers", queues);
            }
        }
        hold.put("held", held);
        hold.put("summary", held ? String.join("；", reasons) : "无冻结占用，可自由兑回金币");
        return hold;
    }

    private List<Map<String, Object>> readDouniuRounds(long uid) {
        if (uid <= 0 || uid > Integer.MAX_VALUE) return List.of();
        String shard = "player_result_activityid" + Math.floorMod(uid, 10);
        var rows = db.list(QueryWrapper.create()
                .select(
                        field(shard + ".activity_id").as("activity_id"),
                        field("t_activity.invite_code").as("invite_code"),
                        field(shard + ".group_id").as("group_id"),
                        field(shard + ".round_index").as("round_index"),
                        field("t_activity.status").as("status"),
                        field(shard + ".create_time").as("played_at"),
                        field("t_free_game_result.content").as("result_json"))
                .from(shard)
                .leftJoin("t_activity").on(field("t_activity.activity_id").eq(field(shard + ".activity_id")))
                .leftJoin("t_free_game_result").on(field("t_free_game_result.activity_id").eq(field(shard + ".activity_id")))
                .where(field(shard + ".player_id").eq(uid))
                .orderBy(field(shard + ".create_time").desc(), field(shard + ".activity_id").desc())
                .limit(RECENT * 2));
        List<Map<String, Object>> deduped = new ArrayList<>(RECENT);
        Set<Object> seenActivities = new HashSet<>();
        for (var row : rows) {
            Object actKey = row.get("activity_id");
            if (actKey != null && !seenActivities.add(actKey)) continue;
            Object rawJson = row.remove("result_json");
            Object totalScore = null;
            if (rawJson instanceof String s && !s.isBlank()) {
                try {
                    JsonNode root = json.readTree(s);
                    JsonNode list = root.isArray() ? root : root.path("userinfos");
                    if (list.isArray()) {
                        for (JsonNode item : list) {
                            long itemUid = item.path("uid").asLong(item.path("userId").asLong(-1));
                            if (itemUid == uid) {
                                if (item.has("score")) totalScore = item.get("score").asLong();
                                else if (item.has("totalScore")) totalScore = item.get("totalScore").asLong();
                                break;
                            }
                        }
                    }
                } catch (Exception ignored) { }
            }
            if (totalScore != null) row.put("player_score", totalScore);
            Object st = row.get("status");
            row.put("status", (st != null && !"2".equals(String.valueOf(st))) ? "进行中" : "已结束");
            deduped.add(row);
            if (deduped.size() >= RECENT) break;
        }
        return deduped;
    }

    private List<Map<String, Object>> readDouniuSideBets(long uid) {
        if (uid <= 0 || uid > Integer.MAX_VALUE) return List.of();
        return db.list(select("joker_douniu_side_ledger",
                "round_id", "activity_id", "dealer_uid", "dealer_delta", "created_at")
                .where(field("dealer_uid").eq((int) uid))
                .orderBy(field("created_at").desc())
                .limit(RECENT));
    }

    private List<Map<String, Object>> readWelfareRecords(long uid) {
        // t_player_sharegift_record 无 player_id 索引，采用主键倒序有界尾窗，避免全表倒扫。
        var tail = select("t_player_sharegift_record",
                "id", "player_id", "type", "card_cound", "gold_cound", "create_time")
                .orderBy(field("id").desc())
                .limit(20000).as("w");
        var rows = db.list(QueryWrapper.create()
                .select(field("w.id"), field("w.type"), field("w.card_cound"), field("w.gold_cound"), field("w.create_time"))
                .from(tail)
                .where(field("w.player_id").eq(uid))
                .orderBy(field("w.id").desc())
                .limit(RECENT));
        for (var r : rows) {
            int t = r.get("type") instanceof Number n ? n.intValue() : -1;
            String label = switch (t) {
                case 1 -> "每日分享奖励";
                case 4 -> "首次登录奖励";
                case 6 -> "充值任务奖励";
                case 8 -> "每日任务奖励";
                default -> "活动福利#" + Objects.toString(r.get("type"), "");
            };
            r.put("welfare_kind", label);
        }
        return rows;
    }

    private List<Map<String, Object>> readHundredRecords(long uid) {
        if (uid <= 0 || uid > Integer.MAX_VALUE) return List.of();
        var rows = db.list(QueryWrapper.create()
                .select(
                        field("joker_hundred_round.tid").as("tid"),
                        field("joker_hundred_order.round_id").as("round_id"),
                        field("joker_hundred_order.area").as("area"),
                        field("joker_hundred_order.chips").as("chips"),
                        field("joker_hundred_order.request_id").as("request_id"),
                        fromUnixTime(field("joker_hundred_round.closed_at").divide(1000)).as("settled_at"))
                .from("joker_hundred_order")
                .innerJoin("joker_hundred_round").on(field("joker_hundred_round.id").eq(field("joker_hundred_order.round_id")))
                .where(field("joker_hundred_order.uid").eq((int) uid))
                .orderBy(field("joker_hundred_round.closed_at").desc(), field("joker_hundred_order.round_id").desc())
                .limit(RECENT));
        for (var row : rows) {
            int tid = row.get("tid") instanceof Number n ? n.intValue() : 0;
            int level = tid >>> 16;
            int area = row.get("area") instanceof Number n ? n.intValue() : 0;
            row.put("level", level);
            row.put("area_label", OperationsRooms.hundredAreaLabel(level, area));
        }
        return rows;
    }

    @GetMapping("/profile")
    @Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
    public Map<String,Object> profile(HttpServletRequest req, @PathVariable long uid) {
        access.permit(req,"players");
        var permissions=access.session(req).permissions();
        var user=db.list(select("t_user","t_user.userid","nick_name","state","agent_id","phone","create_date","last_login","t_username_credential.username")
                .leftJoin("t_username_credential").on(field("t_username_credential.user_id").eq(field("t_user.userid")))
                .where(field("t_user.userid").eq(uid)));
        if(user.isEmpty()) throw new ResponseStatusException(NOT_FOUND,"找不到该玩家");
        var playerRow = new LinkedHashMap<String,Object>(user.getFirst());
        Object rawPhone = playerRow.remove("phone");
        playerRow.put("phone_bound", maskPhone(rawPhone == null ? null : rawPhone.toString()));
        playerRow.put("wechat_bound", identities.hasWechatBinding(uid) ? "已绑定" : "未绑定");
        var result=new LinkedHashMap<String,Object>();
        result.put("player",playerRow);
        result.put("assets",readAssets(uid));
        result.put("chipHold",readChipHold(uid));
        result.put("welfareRecords",readWelfareRecords(uid));
        if(permissions.contains("orders")) {
            var q=WorkbenchReports.joinVisibleOrders(select("ims_tporders","ims_tporders.orderid","ims_tporders.order_no",
                    "ims_tporders.price","joker_ops_order_edit.display_price","ims_tporders.ordersstatus","ims_tporders.create_at",
                    "ims_tporders.good_type","ims_tpcard.joker_order_id"))
                    .leftJoin("ims_tpcard").on(field("ims_tpcard.joker_order_id").eq(field("ims_tporders.orderid")))
                    .and(field("ims_tporders.player_id").eq(uid)).orderBy(field("ims_tporders.orderid").desc()).limit(RECENT);
            var orders=db.list(q);
            for(var row:orders) {
                boolean linked=row.remove("joker_order_id")!=null;
                String type=Objects.toString(row.remove("good_type"),"");
                row.put("card_receipt",linked?"已关联发卡流水":
                        "0".equals(type)||"3".equals(type)?"无关联发卡流水":"不适用");
            }
            result.put("orders",orders);
        }
        if(permissions.contains("issue")) result.put("issued",db.list(select("joker_ops_card_issue",
                "request_id","cards","balance_after","reason","operator_name","created_at")
                .where(field("uid").eq(uid)).and(field("kind").ne("stock")).and(field("balance_after").isNotNull()).orderBy(field("created_at").desc(),field("request_id").desc()).limit(RECENT)));
        if(permissions.contains("ledger")) {
            result.put("gifts",db.list(select("t_gift_room_card",
                    "id","user_id","to_user_id","type","roomcard_num","remark","create_time")
                    .where(field("user_id").eq(uid).or(field("to_user_id").eq(uid))).orderBy(field("id").desc()).limit(RECENT)));
            result.put("chips",db.list(select("joker_chip_purchase",
                    "request_id","wanted","accepted","money_after","chips_after","rebate_owner","rebate_gold")
                    .where(field("uid").eq(uid)).orderBy(field("activity").desc()).limit(RECENT)));
            result.put("chipRedemptions",db.list(select("joker_chip_redemption",
                    "request_id","wanted","redeemed_chips","gold_credited","accepted","chips_after","money_after","created_at")
                    .where(field("uid").eq(uid)).orderBy(field("created_at").desc()).limit(RECENT)));
            var vaultRows = db.list(select("repository_access_record",
                    "id","type","gold_count","create_time")
                    .where(field("player_id").eq(uid)).orderBy(field("id").desc()).limit(RECENT));
            for (var v : vaultRows) {
                v.put("type_label", vaultTypeLabel(v.get("type")));
            }
            result.put("vaultRecords", vaultRows);
        }
        if(permissions.contains("fulfill") || permissions.contains("content")) {
            result.put("redemptions",db.list(select("t_exchange_history",
                    "id","goods_name","exchange_code","status","fulfilled_by","time","fulfilled_at")
                    .where(field("user_id").eq(uid)).orderBy(field("id").desc()).limit(RECENT)));
        }
        if(permissions.contains("tickets")) result.put("tickets",db.list(select("joker_ops_case",
                "id","category","title","state","assignee","staff_unread","created_at","last_activity_at")
                .where(field("uid").eq(uid)).orderBy(field("id").desc()).limit(RECENT)));
        if(permissions.contains("clubs")) {
            var clubRows = db.list(select("t_player_group","t_player_group.group_id","t_group_player.group_name",
                    "t_group_player.show_group_id","t_player_group.player_type","t_player_group.create_time").leftJoin("t_group_player")
                    .on(field("t_group_player.group_id").eq(field("t_player_group.group_id")))
                    .where(field("player_id").eq(uid)).orderBy(field("t_player_group.id").desc()).limit(RECENT));
            for (var c : clubRows) {
                if (c.get("player_type") == null) c.put("player_type", 3);
            }
            result.put("clubs", clubRows);
        }
        if(permissions.contains("rooms")) {
            var until=LocalDateTime.now(ZoneOffset.UTC);
            result.put("rooms",uid>Integer.MAX_VALUE?List.of():rooms.supportRooms((int)uid,until.minusDays(30),until,0).stream().limit(RECENT).toList());
            result.put("douniuRounds", readDouniuRounds(uid));
            result.put("douniuSideBets", readDouniuSideBets(uid));
            result.put("hundredRecords", readHundredRecords(uid));
        }
        return result;
    }

    @Transactional(isolation=Isolation.READ_COMMITTED)
    @PostMapping(value="/orders/{order}/case",headers="X-Joker-Ops=1",consumes="application/json")
    public Map<String,Long> orderCase(HttpServletRequest req,@PathVariable long uid,@PathVariable int order) {
        access.permit(req,"players");
        access.permit(req,"orders");
        String who=access.permit(req,"tickets");
        // 锁住对应玩家的可见原单，再以来源唯一键复用工单。重复点击不会重复开单。
        var original=db.rows(WorkbenchReports.joinVisibleOrders(select("ims_tporders","order_no"))
                .and(field("orderid").eq(order)).and(field("player_id").eq(uid)).forUpdate());
        if(original.isEmpty()) throw new ResponseStatusException(NOT_FOUND,"没有查到该玩家的订单");
        var existing=db.rows(select("joker_ops_case","id").where(field("source_kind").eq("order")).and(field("source_id").eq(order)));
        if(!existing.isEmpty()) return Map.of("id",existing.getFirst().getLong("id"));
        String detail="核查订单 #"+order+"，商户单号 "+Objects.toString(original.getFirst().getString("order_no"),"未记录");
        LocalDateTime now = LocalDateTime.now(AgentDailyReports.BUSINESS_ZONE);
        var row=Row.ofKey(RowKey.AUTO).set("uid",uid).set("category","充值核查").set("description",detail)
                .set("opened_by",who).set("source_kind","order").set("source_id",order)
                .set("last_activity_at",now);
        db.insert("joker_ops_case",row);
        long id=row.getLong("id");
        SupportCases.event(db,id,"订单转工单",who,detail);
        access.audit(who,"订单转工单",String.valueOf(id),"订单 #"+order);
        return Map.of("id",id);
    }
}
