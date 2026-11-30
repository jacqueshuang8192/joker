package com.j.joker.game;

import com.j.joker.game.niuniu.domain.rules.ClubFee;

import com.mybatisflex.core.query.QueryColumn;
import com.mybatisflex.core.row.Row;
import java.sql.*;
import static com.j.joker.game.GameSql.field;
import static com.j.joker.game.GameSql.select;
import static com.mybatisflex.core.query.QueryMethods.addDate;
import static com.mybatisflex.core.query.QueryMethods.coalesce;
import static com.mybatisflex.core.query.QueryMethods.currentDate;
import static com.mybatisflex.core.query.QueryMethods.now;
import static com.mybatisflex.core.query.QueryMethods.number;
import java.util.*;

/** 在调用方的 SQL 事务内完成扣费回执、合伙人分成以及盟主收入。 */
final class ClubLedger {
    private ClubLedger() {}
    static int owner(Connection db, int club) throws SQLException {
        try (var q = GameSql.prepare(db, select("t_group_player", "ower_id").where(field("group_id").eq(club)).forUpdate())) {
            try (var rs = q.executeQuery()) {
                if (!rs.next() || rs.getInt(1) <= 0) throw new SQLException("缺少俱乐部收款账户");
                return rs.getInt(1);
            }
        }
    }
    private record Member(int parent, int role, int percent) {}
    private static Member member(Connection db, int club, int uid) throws SQLException {
        try (var q = GameSql.prepare(db, select("t_player_group", "up_player_id", "player_type", "bonus")
                .where(field("group_id").eq(club)).and(field("player_id").eq(uid)))) {
            try (var rs = q.executeQuery()) {
                if (!rs.next()) return new Member(0,0,0);
                return new Member(rs.getInt(1),rs.getInt(2),Math.clamp(rs.getInt(3),0,100));
            }
        }
    }
    private static QueryColumn increment(String column, long delta) {
        return coalesce(field(column), number(0)).add(delta);
    }

    private static void credit(Connection db, int club, int activity, int level, int uid, int recipient,
                               int contribution, int income) throws SQLException {
        if (income <= 0) return;
        var credit = Row.of("repository_point", increment("repository_point", income))
                .set("xiaohao_count", increment("xiaohao_count", income))
                .set("xiaohao_today", increment("xiaohao_today", income));
        if (GameSql.update(db, "t_player_group", credit,
                field("group_id").eq(club).and(field("player_id").eq(recipient))) != 1)
            throw new SQLException("俱乐部收款成员不唯一");
        GameSql.insert(db, "t_group_xiaohao_history", Row.of("group_id", club).set("hehuoren_id", recipient)
                .set("player_id", uid).set("profit", income).set("profit_time", now())
                .set("profit_count", contribution).set("game_level", level).set("activity_id", activity));
        // 以数据库当天的零点划分收益日，与写入明细的数据库时钟一致。
        var today = field("group_id").eq(club).and(field("hehuoren_id").eq(recipient))
                .and(field("day_time").ge(currentDate())).and(field("day_time").lt(addDate(currentDate(), number(1))));
        var totals = Row.of("profit", increment("profit", income)).set("dayingjia_count", increment("dayingjia_count", 1));
        if (GameSql.update(db, "t_group_xiaohao_day_history", totals, today) == 0) {
            GameSql.insert(db, "t_group_xiaohao_day_history", Row.of("group_id", club).set("hehuoren_id", recipient)
                    .set("profit", income).set("day_time", now()).set("dayingjia_count", 1).set("player_count", 0));
        }
    }
    static void post(Connection db, int club, int activity, int round, int level, ClubFee.Plan plan,
                     Map<Integer,Long> balancesAfter) throws SQLException {
        int owner = owner(db,club);
        long total = plan.total();
        GameSql.insert(db, "joker_douniu_club_bill", Row.of("activity_id", activity).set("round_index", round)
                .set("club_id", club).set("fee_total", total));
        long attributed = plan.attribution().values().stream().mapToLong(Integer::longValue).sum();
        if (attributed != plan.charges().values().stream().mapToLong(ClubFee.Charge::base).sum())
            throw new SQLException("俱乐部分成总额不符");
        for (var e : plan.charges().entrySet()) {
            int uid = e.getKey();
            var c = e.getValue();
            if (c.base() < 0 || c.additional() < 0 || !balancesAfter.containsKey(uid))
                throw new SQLException("费用明细无效");
            GameSql.insert(db, "joker_douniu_club_debit", Row.of("activity_id", activity).set("round_index", round)
                    .set("uid", uid).set("base_fee", c.base()).set("additional_fee", c.additional())
                    .set("after_chips", balancesAfter.get(uid)).set("projected", round == 0 ? 0 : 1));
        }
        distribute(db, club, activity, level, owner, plan, true);
    }

    static void distribute(
            Connection db, int club, int activity, int level, int owner, ClubFee.Plan plan)
            throws SQLException {
        // 台费和上下庄费沿用原有百分比分配。固定分成只用于玩法模板中的赢家收费。
        distribute(db, club, activity, level, owner, plan, false);
    }

    private record Share(int base, int extra) {}

    private record Partner(int uid, int percent) {}

    private static Map<Integer, Share> overrides(Connection db, int club, int activity)
            throws SQLException {
        var result = new HashMap<Integer, Share>();
        try (var q = GameSql.mapped(db, "com.j.joker.game.ClubLedger.templateShares",
                Map.of("activity", activity, "club", club))) {
            try (var rows = q.executeQuery()) {
                while (rows.next())
                    result.put(rows.getInt(1), new Share(rows.getInt(2), rows.getInt(3)));
            }
        }
        return result;
    }

    private static List<Partner> partners(Connection db, int club, int uid, int owner)
            throws SQLException {
        var chain = new ArrayList<Partner>();
        var seen = new HashSet<Integer>();
        var first = member(db, club, uid);
        int current = first.role() == 2 ? uid : first.parent();
        while (current > 0 && current != owner && seen.add(current)) {
            var m = member(db, club, current);
            if (m.role() != 2) break;
            chain.add(new Partner(current, m.percent()));
            current = m.parent();
        }
        return chain;
    }

    private static int distributePortion(
            Connection db,
            int club,
            int activity,
            int level,
            int uid,
            int owner,
            Map<Integer, Share> overrides,
            List<Partner> chain,
            int amount,
            boolean extra)
            throws SQLException {
        if (amount == 0) return 0;
        if (amount < 0) throw new SQLException("贡献额无效");
        boolean hasFixed = chain.stream().anyMatch(p -> overrides.containsKey(p.uid()));
        int left = amount;
        if (hasFixed) {
            // 从上至下确定每个团队可分的累计上限，再从下至上发放差额，始终以实际收取的金额封顶。
            int[] caps = new int[chain.size()];
            int ceiling = amount;
            for (int i = chain.size() - 1; i >= 0; i--) {
                var partner = chain.get(i);
                var share = overrides.get(partner.uid());
                int allocation =
                        share == null
                                ? (extra ? 0 : (int) ((long) amount * partner.percent() / 100))
                                : (extra ? share.extra() : share.base());
                ceiling = Math.min(ceiling, allocation);
                caps[i] = ceiling;
            }
            int allocated = 0;
            for (int i = 0; i < chain.size(); i++) {
                int income = caps[i] - allocated;
                credit(db, club, activity, level, uid, chain.get(i).uid(), amount, income);
                left -= income;
                allocated = caps[i];
            }
        } else if (!extra) {
            // 历史模板按相邻百分比差逐级向下取整，多出的最小积分归盟主。
            int previous = 0;
            for (var partner : chain) {
                int percent = Math.max(previous, partner.percent());
                int income = (int) ((long) amount * (percent - previous) / 100);
                credit(db, club, activity, level, uid, partner.uid(), amount, income);
                left -= income;
                previous = percent;
            }
        }
        credit(db, club, activity, level, uid, owner, amount, left);
        return left;
    }

    private static void distribute(
            Connection db,
            int club,
            int activity,
            int level,
            int owner,
            ClubFee.Plan plan,
            boolean applyTemplate)
            throws SQLException {
        var overrides = applyTemplate ? overrides(db, club, activity) : Map.<Integer, Share>of();
        long total = plan.total(), ownerIncome = 0;
        var users = new TreeSet<>(plan.attribution().keySet());
        users.addAll(plan.charges().keySet());
        for (int uid : users) {
            var chain = partners(db, club, uid, owner);
            var charge = plan.charges().get(uid);
            if (charge != null)
                ownerIncome +=
                        distributePortion(
                                db,
                                club,
                                activity,
                                level,
                                uid,
                                owner,
                                overrides,
                                chain,
                                charge.additional(),
                                true);
            ownerIncome +=
                    distributePortion(
                            db,
                            club,
                            activity,
                            level,
                            uid,
                            owner,
                            overrides,
                            chain,
                            plan.attribution().getOrDefault(uid, 0),
                            false);
        }
        var settlement = Row.of("choushui_count", increment("choushui_count", total))
                .set("profit_count", increment("profit_count", total))
                .set("profit_club_count", increment("profit_club_count", ownerIncome))
                .set("point_pool", coalesce(field("point_pool"), number(0)).subtract(total));
        GameSql.update(db, "t_group_player", settlement, field("group_id").eq(club));
    }
}
