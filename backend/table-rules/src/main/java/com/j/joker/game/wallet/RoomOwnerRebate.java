package com.j.joker.game.wallet;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/** API 报价与 data 实际扣款共用同一套房主、席位和金币费率判定。 */
public final class RoomOwnerRebate {
    private RoomOwnerRebate() {}

    public record Quote(boolean enabled, int ratePercent, int feeGold, int rebateGold,
                        int rebateActivityId, int rebateOwnerId, String ownerName) {}
    public record Room(int rebateActivityId, int rebateOwnerId, String ownerName) {}
    // 已入账的整局结算回执是认证来源，只有同一局座位上的两个玩家才能建立归属。
    private static final String ELIGIBLE_SEATS = """
            FROM t_free_game_round r
            JOIN joker_douniu_settlement s ON s.round_id=r.douniu_round_id
            JOIN t_activity a ON a.activity_id=r.activity_id AND a.level=302
            JOIN t_user o ON o.userid=a.owner_id
            JOIN t_user p ON p.userid=?
            WHERE r.level=302 AND o.userid<>p.userid AND COALESCE(o.is_robot,0)=0 AND COALESCE(p.is_robot,0)=0
              AND JSON_CONTAINS(IF(JSON_VALID(r.content),r.content,'{}'), JSON_OBJECT('uid',CAST(p.userid AS UNSIGNED)),'$.userinfos')
              AND JSON_CONTAINS(IF(JSON_VALID(r.content),r.content,'{}'), JSON_OBJECT('uid',CAST(o.userid AS UNSIGNED)),'$.userinfos')
            """;

    public static List<Room> recentRooms(Connection db, int uid) throws SQLException {
        try (var q=db.prepareStatement("SELECT a.activity_id,a.owner_id,COALESCE(o.nick_name,'') " + ELIGIBLE_SEATS
                + " AND r.end_time >= NOW() - INTERVAL 7 DAY GROUP BY a.activity_id,a.owner_id,o.nick_name"
                + " ORDER BY MAX(r.end_time) DESC,a.activity_id DESC LIMIT 3")) {
            q.setInt(1,uid);
            var rooms=new ArrayList<Room>();
            try(var r=q.executeQuery()) {
                while(r.next()) rooms.add(new Room(r.getInt(1),r.getInt(2),r.getString(3)));
            }
            return rooms;
        }
    }

    public record Selection(int activity, int owner, int gold) {
        public static final Selection NONE = new Selection(0, 0, 0);
        public boolean valid() {
            return equals(NONE) || (activity > 0 && owner > 0 && gold > 0);
        }
        public boolean matches(Quote q) {
            return q != null && activity == q.rebateActivityId()
                    && owner == q.rebateOwnerId() && gold == q.rebateGold() && gold > 0;
        }
    }

    public static long purchaseCost(int chips) { return chips * 1200L / 1000; }

    public static Quote quote(Connection db, int uid, int chips, int activity, boolean settle) throws SQLException {
        int rate;
        try (var q = db.prepareStatement("SELECT rate_percent FROM joker_room_owner_rebate_policy WHERE id=1"
                + (settle ? " LOCK IN SHARE MODE" : "")); var r = q.executeQuery()) {
            if (!r.next() || (rate = r.getInt(1)) > 100) throw new SQLException("房主收益费率无效");
        }
        int fee = Math.toIntExact(purchaseCost(chips) - chips);
        if (activity == 0) return new Quote(rate != 0, rate, fee, 0, 0, 0, "");
        if (rate == 0) return null;

        // 两个真人必须出现在同一个已经结算的回合，旁观、仅入房和自己开的房均不产生资格。
        try (var q = db.prepareStatement("SELECT a.owner_id,COALESCE(o.nick_name,'') " + ELIGIBLE_SEATS
                + " AND r.activity_id=? LIMIT 1")) {
            q.setInt(1, uid);
            q.setInt(2, activity);
            try (var r = q.executeQuery()) {
                if (!r.next()) return null;
                return new Quote(true, rate, fee, (int) ((long) fee * rate / 100),
                        activity, r.getInt(1), r.getString(2));
            }
        }
    }

    public static boolean credit(Connection db, Quote quote) throws SQLException {
        try (var q = db.prepareStatement("""
                UPDATE t_user SET gift_gold=COALESCE(gift_gold,0)+?, gift_gold_count=COALESCE(gift_gold_count,0)+?
                WHERE userid=? AND COALESCE(gift_gold,0) BETWEEN 0 AND ?
                  AND COALESCE(gift_gold_count,0) BETWEEN 0 AND ?
                """)) {
            q.setInt(1,quote.rebateGold()); q.setInt(2,quote.rebateGold()); q.setInt(3,quote.rebateOwnerId());
            int cap = Integer.MAX_VALUE - quote.rebateGold();
            q.setInt(4,cap); q.setInt(5,cap);
            return q.executeUpdate() == 1;
        }
    }
}
