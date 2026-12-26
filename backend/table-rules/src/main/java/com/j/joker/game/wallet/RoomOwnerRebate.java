package com.j.joker.game.wallet;

import com.j.joker.game.GameSql;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** API 报价与 data 实际扣款共用同一套房主、席位和金币费率判定。 */
public final class RoomOwnerRebate {
    private RoomOwnerRebate() {}

    public record Quote(boolean enabled, int ratePercent, int feeGold, int rebateGold,
                        int rebateActivityId, int rebateOwnerId, String ownerName) {}
    public record Room(int rebateActivityId, int rebateOwnerId, String ownerName) {}
    private static final String MAPPER = "shared.wallet.RoomOwnerRebate.";

    public static List<Room> recentRooms(Connection db, int uid) throws SQLException {
        try (var q = GameSql.mapped(db, MAPPER + "recentRooms", Map.of("uid", uid))) {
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

    /** 按千分之 1200 计算购买筹码所需金币（向上取整，防止小额拆单零手续费套利）。 */
    public static long purchaseCost(int chips) {
        if (chips <= 0) throw new IllegalArgumentException("购买筹码必须为正数");
        return (Math.multiplyExact((long) chips, 1200L) + 999L) / 1000L;
    }

    public static Quote quote(Connection db, int uid, int chips, int activity, boolean settle) throws SQLException {
        int rate;
        try (var q = GameSql.mapped(db, MAPPER + "rate", Map.of("settle", settle)); var r = q.executeQuery()) {
            if (!r.next() || (rate = r.getInt(1)) < 0 || rate > 100) throw new SQLException("房主收益费率无效");
        }
        int fee = Math.toIntExact(purchaseCost(chips) - chips);
        if (activity == 0) return new Quote(rate != 0, rate, fee, 0, 0, 0, "");
        if (rate == 0) return null;

        // 两个真人必须出现在同一个已经结算的回合，旁观、仅入房和自己开的房均不产生资格。
        try (var q = GameSql.mapped(db, MAPPER + "eligibleOwner", Map.of("uid", uid, "activity", activity))) {
            try (var r = q.executeQuery()) {
                if (!r.next()) return null;
                return new Quote(true, rate, fee, (int) ((long) fee * rate / 100),
                        activity, r.getInt(1), r.getString(2));
            }
        }
    }

    public static boolean credit(Connection db, Quote quote) throws SQLException {
        if (quote == null || quote.rebateGold() <= 0 || quote.rebateOwnerId() <= 0) return false;
        var parameters = Map.of("gold", quote.rebateGold(), "owner", quote.rebateOwnerId(),
                "cap", Integer.MAX_VALUE - quote.rebateGold());
        try (var q = GameSql.mapped(db, MAPPER + "credit", parameters)) {
            return q.executeUpdate() == 1;
        }
    }
}
