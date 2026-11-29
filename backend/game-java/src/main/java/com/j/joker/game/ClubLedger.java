package com.j.joker.game;

import com.j.joker.game.niuniu.domain.rules.ClubFee;

import java.sql.*;
import java.util.*;

/** 在调用方的 SQL 事务内完成扣费回执、合伙人分成以及盟主收入。 */
final class ClubLedger {
    private ClubLedger() {}
    static int update(Connection db, String sql, Object... args) throws SQLException {
        try (var stmt = db.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) stmt.setObject(i+1,args[i]);
            return stmt.executeUpdate();
        }
    }
    static int owner(Connection db, int club) throws SQLException {
        try (var q =
                db.prepareStatement(
                        "SELECT ower_id FROM t_group_player WHERE group_id=? FOR UPDATE")) {
            q.setInt(1,club);
            try (var rs = q.executeQuery()) {
                if (!rs.next() || rs.getInt(1) <= 0) throw new SQLException("缺少俱乐部收款账户");
                return rs.getInt(1);
            }
        }
    }
    private record Member(int parent, int role, int percent) {}
    private static Member member(Connection db, int club, int uid) throws SQLException {
        try (var q =
                db.prepareStatement(
                        "SELECT up_player_id,player_type,bonus FROM t_player_group WHERE group_id=?"
                            + " AND player_id=?")) {
            q.setInt(1,club);
            q.setInt(2,uid);
            try (var rs = q.executeQuery()) {
                if (!rs.next()) return new Member(0,0,0);
                return new Member(rs.getInt(1),rs.getInt(2),Math.clamp(rs.getInt(3),0,100));
            }
        }
    }
    private static void credit(Connection db, int club, int activity, int level, int uid, int recipient,
                               int contribution, int income) throws SQLException {
        if (income <= 0) return;
        if (update(
                        db,
                        """
UPDATE t_player_group SET repository_point=COALESCE(repository_point,0)+?,
xiaohao_count=COALESCE(xiaohao_count,0)+?,xiaohao_today=COALESCE(xiaohao_today,0)+?
WHERE group_id=? AND player_id=?""",
                        income,
                        income,
                        income,
                        club,
                        recipient)
                != 1) throw new SQLException("俱乐部收款成员不唯一");
        update(
                db,
                """
INSERT INTO t_group_xiaohao_history(group_id,hehuoren_id,player_id,profit,profit_time,profit_count,game_level,activity_id)
VALUES(?,?,?,?,NOW(),?,?,?)""",
                club,
                recipient,
                uid,
                income,
                contribution,
                level,
                activity);
        if (update(
                        db,
                        """
UPDATE t_group_xiaohao_day_history SET profit=COALESCE(profit,0)+?,dayingjia_count=COALESCE(dayingjia_count,0)+1
WHERE group_id=? AND hehuoren_id=? AND day_time>=CURRENT_DATE AND day_time<CURRENT_DATE+INTERVAL 1 DAY""",
                        income,
                        club,
                        recipient)
                == 0)
            update(
                    db,
                    "INSERT INTO"
                        + " t_group_xiaohao_day_history(group_id,hehuoren_id,profit,day_time,dayingjia_count,player_count)"
                        + " VALUES(?,?,?,NOW(),1,0)",
                    club,
                    recipient,
                    income);
    }
    static void post(Connection db, int club, int activity, int round, int level, ClubFee.Plan plan,
                     Map<Integer,Long> balancesAfter) throws SQLException {
        int owner = owner(db,club);
        long total = plan.total();
        update(
                db,
                "INSERT INTO joker_douniu_club_bill(activity_id,round_index,club_id,fee_total)"
                    + " VALUES(?,?,?,?)",
                activity,
                round,
                club,
                total);
        long attributed = plan.attribution().values().stream().mapToLong(Integer::longValue).sum();
        if (attributed != plan.charges().values().stream().mapToLong(ClubFee.Charge::base).sum())
            throw new SQLException("俱乐部分成总额不符");
        for (var e : plan.charges().entrySet()) {
            int uid = e.getKey();
            var c = e.getValue();
            if (c.base() < 0 || c.additional() < 0 || !balancesAfter.containsKey(uid))
                throw new SQLException("费用明细无效");
            update(
                    db,
                    "INSERT INTO joker_douniu_club_debit VALUES(?,?,?,?,?,?,?)",
                    activity,
                    round,
                    uid,
                    c.base(),
                    c.additional(),
                    balancesAfter.get(uid),
                    round == 0 ? 0 : 1);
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
        try (var q =
                db.prepareStatement(
                        """
SELECT s.uid,s.fixed_share,s.extra_share FROM t_activity a
JOIN joker_club_distribution s ON s.club_id=a.group_id
  AND s.config_id=CAST(JSON_UNQUOTE(JSON_EXTRACT(IF(JSON_VALID(a.game_json),a.game_json,'{}'),'$.configId')) AS UNSIGNED)
WHERE a.activity_id=? AND a.group_id=?""")) {
            q.setInt(1, activity);
            q.setInt(2, club);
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
        update(
                db,
                """
UPDATE t_group_player SET choushui_count=COALESCE(choushui_count,0)+?,profit_count=COALESCE(profit_count,0)+?,
profit_club_count=COALESCE(profit_club_count,0)+?,point_pool=COALESCE(point_pool,0)-? WHERE group_id=?""",
                total,
                total,
                ownerIncome,
                total,
                club);
    }
}
