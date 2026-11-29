package com.j.joker.club;

import static com.j.joker.club.ClubRoster.require;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.jdbc.core.JdbcTemplate;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

final class ClubReports {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final JdbcTemplate db;

    ClubReports(JdbcTemplate db) {
        this.db = db;
    }

    static LocalDateTime hour(String value) {
        try {
            var parts = value.trim().split("\\s+");
            int hour = Integer.parseInt(parts[1]);
            require(parts.length == 2 && hour >= 0 && hour <= 24, "查询时间无效");
            return LocalDate.parse(parts[0]).atStartOfDay().plusHours(hour);
        } catch (RuntimeException bad) {
            throw new com.j.joker.utils.InfServerException("1", "日期格式应为年-月-日 小时");
        }
    }

    private static final class Score {
        long points, games, wins, paid, paidTimes, income;

        void play(long score, boolean winner) {
            points += score;
            games++;
            if (winner) wins++;
        }
    }

    private static final class Day {
        final Set<String> games = new HashSet<>();
        long cards, wins;
    }

    private record Totals(Map<Integer, Score> players, Map<LocalDate, Day> days) {}

    // 玩家界面的“完成所有局”按房间约定局数判断，提前散桌的已结算回合仍能在普通查询中看到。
    private static String completed(String activityColumn, boolean enabled) {
        if (!enabled) return "";
        return """
AND EXISTS (SELECT 1 FROM t_activity a WHERE a.activity_id=%s
AND CAST(JSON_UNQUOTE(JSON_EXTRACT(IF(JSON_VALID(a.game_json),a.game_json,'{}'),'$.round')) AS UNSIGNED)
    BETWEEN 1 AND GREATEST(
        COALESCE((SELECT MAX(rr.round_index) FROM t_free_game_round rr WHERE rr.activity_id=a.activity_id),0),
        COALESCE((SELECT MAX(fr.round_index) FROM t_free_game_result fr WHERE fr.activity_id=a.activity_id),0)))
"""
                .formatted(activityColumn);
    }

    private Totals calculate(
            ClubRoster roster, LocalDateTime start, LocalDateTime end, boolean completeOnly) {
        require(start.isBefore(end) && !end.isAfter(start.plusYears(1)), "日期范围无效，最多可查询一年");
        Map<Integer, Score> scores = new TreeMap<>();
        Map<LocalDate, Day> days = new TreeMap<>(Comparator.reverseOrder());
        // 旧战绩按整桌保存，同一成员使用最后一份，未开局即退房的占位行不计场次。
        db.query(
                """
SELECT r.activity_id,r.player_id,r.play_point_count,r.is_dayingjia,DATE(r.create_time)
FROM t_group_zhanji r WHERE r.group_id=? AND r.create_time>=? AND r.create_time<?
AND r.activity_id>0 AND (r.round>0 OR r.play_point_count<>0 OR r.is_dayingjia>0 OR EXISTS(
    SELECT 1 FROM t_free_game_result f WHERE f.activity_id=r.activity_id AND f.group_id=r.group_id AND f.round_index>0))
AND NOT EXISTS(SELECT 1 FROM t_group_zhanji newer WHERE newer.group_id=r.group_id AND newer.activity_id=r.activity_id
    AND newer.player_id=r.player_id AND newer.id>r.id)
AND NOT EXISTS(SELECT 1 FROM t_free_game_round j WHERE j.activity_id=r.activity_id AND j.group_id=r.group_id AND j.douniu_round_id IS NOT NULL)
"""
                        + completed("r.activity_id", completeOnly),
                rs -> {
                    int uid = rs.getInt(2);
                    if (!roster.canRead(uid)) return;
                    boolean wins = rs.getInt(4) > 0;
                    scores.computeIfAbsent(uid, k -> new Score()).play(rs.getLong(3), wins);
                    var day = days.computeIfAbsent(rs.getDate(5).toLocalDate(), k -> new Day());
                    day.games.add("history:" + rs.getLong(1));
                    if (wins) day.wins++;
                },
                roster.club(),
                start,
                end);
        db.query(
                """
                SELECT douniu_round_id,content,DATE(end_time) FROM t_free_game_round r
                WHERE group_id=? AND douniu_round_id IS NOT NULL AND end_time>=? AND end_time<?
                """
                        + completed("r.activity_id", completeOnly),
                rs -> {
                    JsonNode seats;
                    try {
                        seats = JSON.readTree(rs.getString(2)).required("userinfos");
                    } catch (Exception invalid) {
                        throw new java.sql.SQLException("俱乐部结算回执缺少玩家明细", invalid);
                    }
                    long high = 0;
                    for (var seat : seats)
                        high = Math.max(high, seat.required("score").longValue());
                    for (var seat : seats) {
                        int uid = seat.required("uid").intValue();
                        if (!roster.canRead(uid)) continue;
                        long points = seat.required("score").longValue();
                        boolean win = points > 0 && points == high;
                        scores.computeIfAbsent(uid, k -> new Score()).play(points, win);
                        var day = days.computeIfAbsent(rs.getDate(3).toLocalDate(), k -> new Day());
                        day.games.add(rs.getString(1));
                        if (win) day.wins++;
                    }
                },
                roster.club(),
                start,
                end);
        // 一份贡献可拆给多个合伙人。按实际入账的 profit 汇总，避免重复累计 profit_count。
        db.query(
                """
                SELECT player_id,hehuoren_id,SUM(profit) AS amount FROM t_group_xiaohao_history h
                WHERE group_id=? AND profit_time>=? AND profit_time<?
                """
                        + completed("h.activity_id", completeOnly)
                        + " GROUP BY player_id,hehuoren_id",
                rs -> {
                    int payer = rs.getInt(1), receiver = rs.getInt(2);
                    if (roster.canRead(payer))
                        scores.computeIfAbsent(payer, k -> new Score()).paid += rs.getLong(3);
                    if (roster.canRead(receiver))
                        scores.computeIfAbsent(receiver, k -> new Score()).income += rs.getLong(3);
                },
                roster.club(),
                start,
                end);
        db.query(
                """
                SELECT d.uid,COUNT(*) FROM joker_douniu_club_debit d JOIN joker_douniu_club_bill b
                ON b.activity_id=d.activity_id AND b.round_index=d.round_index
                WHERE b.club_id=? AND b.created_at>=? AND b.created_at<?
                """
                        + completed("b.activity_id", completeOnly)
                        + " GROUP BY d.uid",
                rs -> {
                    int uid = rs.getInt(1);
                    if (roster.canRead(uid))
                        scores.computeIfAbsent(uid, k -> new Score()).paidTimes = rs.getLong(2);
                },
                roster.club(),
                start,
                end);
        db.query(
                """
SELECT h.user_id,DATE(h.start_date),SUM(h.card_count) FROM t_activity_history h
JOIN t_activity a ON a.activity_id=h.activity_id
WHERE a.group_id=? AND h.start_date>=? AND h.start_date<? GROUP BY h.user_id,DATE(h.start_date)
""",
                rs -> {
                    if (roster.canRead(rs.getInt(1)))
                        days.computeIfAbsent(rs.getDate(2).toLocalDate(), k -> new Day()).cards +=
                                rs.getLong(3);
                },
                roster.club(),
                start,
                end);
        return new Totals(scores, days);
    }

    private Map<String, Object> profile(ClubRoster roster, int uid) {
        var m = roster.members().get(uid);
        return new LinkedHashMap<>(
                Map.of(
                        "uid",
                        uid,
                        "nickName",
                        m == null ? "" : m.nick(),
                        "smallIcon",
                        m == null ? "" : m.photo(),
                        "pUid",
                        m == null ? 0 : m.parent(),
                        "roleType",
                        m == null ? 3 : m.role()));
    }

    Object operations(ClubRoster roster) {
        var today = db.queryForObject("SELECT CURRENT_DATE()", java.sql.Date.class).toLocalDate();
        var totals =
                calculate(
                        roster,
                        today.minusDays(29).atStartOfDay(),
                        today.plusDays(1).atStartOfDay(),
                        false);
        return totals.days().entrySet().stream()
                .map(
                        e ->
                                Map.of(
                                        "date",
                                        e.getKey().toString(),
                                        "playCount",
                                        e.getValue().games.size(),
                                        "useCards",
                                        e.getValue().cards,
                                        "dyjCount",
                                        e.getValue().wins))
                .toList();
    }

    Object scores(ClubRoster roster, LocalDateTime start, LocalDateTime end, boolean all) {
        var scores = calculate(roster, start, end, all).players();
        var entries = new ArrayList<Map<String, Object>>();
        var agents = new ArrayList<Map<String, Object>>();
        var ids = new TreeSet<>(scores.keySet());

        for (int uid : ids) {
            if (!roster.canRead(uid)) continue;
            var s = scores.getOrDefault(uid, new Score());
            var row = profile(roster, uid);
            row.putAll(
                    Map.of(
                            "changePoint",
                            s.points,
                            "playCount",
                            s.games,
                            "dyjCount",
                            s.wins,
                            "profitCount",
                            s.paid,
                            "profitTimes",
                            s.paidTimes));
            entries.add(row);
        }
        entries.sort(Comparator.comparingLong(m -> -(long) m.get("changePoint")));
        for (int i = 0; i < entries.size(); i++) entries.get(i).put("rankIndex", i + 1);
        for (var m : roster.members().values())
            if ((m.role() == 0 || m.role() == 2) && roster.canRead(m.uid()))
                agents.add(profile(roster, m.uid()));
        return Map.of("ClubPlayInfoVo", entries, "myAgentList", agents);
    }

    Object contributions(ClubRoster roster, LocalDate date) {
        var scores =
                calculate(roster, date.atStartOfDay(), date.plusDays(1).atStartOfDay(), false)
                        .players();
        var rows = new ArrayList<Map<String, Object>>();
        for (var e : scores.entrySet()) {
            if (e.getValue().paid <= 0) continue;
            var row = profile(roster, e.getKey());
            row.put("gongXianCount", e.getValue().paid);
            rows.add(row);
        }
        rows.sort(Comparator.comparingLong(m -> -(long) m.get("gongXianCount")));
        return rows;
    }

    Object team(ClubRoster roster, int leader, LocalDate date) {
        roster.member(leader);
        require(roster.canRead(leader), "无权查看其他团队");
        var scores =
                calculate(roster, date.atStartOfDay(), date.plusDays(1).atStartOfDay(), false)
                        .players();
        var rows = new ArrayList<Map<String, Object>>();
        // 将每人的局数归入其直属团队，只走一次上级链，避免为每个下级重复扫描全联盟。
        var teams = new HashMap<Integer, Score>();
        for (var e : scores.entrySet()) {
            int current = e.getKey();
            var seen = new HashSet<Integer>();
            while (current != leader
                    && roster.members().containsKey(current)
                    && roster.member(current).parent() != leader
                    && seen.add(current)) {
                current = roster.member(current).parent();
            }
            if (current != leader
                    && (!roster.members().containsKey(current)
                            || roster.member(current).parent() != leader)) continue;
            var subtotal = teams.computeIfAbsent(current, k -> new Score());
            subtotal.games += e.getValue().games;
            subtotal.wins += e.getValue().wins;
        }
        for (var m : roster.members().values()) {
            if (!roster.canRead(m.uid()) || (m.uid() != leader && m.parent() != leader)) continue;
            var row = profile(roster, m.uid());
            var counts = teams.getOrDefault(m.uid(), new Score());
            row.putAll(
                    Map.of(
                            "myAllProfit",
                            scores.getOrDefault(m.uid(), new Score()).income,
                            "myAllSonDYJCount",
                            counts.wins,
                            "myAllSonPlayCount",
                            counts.games));
            rows.add(row);
        }
        return rows;
    }
}
