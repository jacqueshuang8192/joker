package com.j.joker.club;

import static com.j.joker.club.ClubRoster.require;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.j.joker.mapper.ClubManagementMapper;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.*;

final class ClubReports {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final ClubManagementMapper queries;

    ClubReports(ClubManagementMapper queries) {
        this.queries = queries;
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

    private Totals calculate(
            ClubRoster roster, LocalDateTime start, LocalDateTime end, boolean completeOnly) {
        require(start.isBefore(end) && !end.isAfter(start.plusYears(1)), "日期范围无效，最多可查询一年");
        Map<Integer, Score> scores = new TreeMap<>();
        Map<LocalDate, Day> days = new TreeMap<>(Comparator.reverseOrder());
        // 旧战绩按整桌保存，同一成员使用最后一份，未开局即退房的占位行不计场次。
        queries.history(roster.club(), start, end, completeOnly, result -> {
            var row = result.getResultObject();
            int uid = row.uid();
            if (!roster.canRead(uid)) return;
            boolean wins = row.wins() > 0;
            scores.computeIfAbsent(uid, k -> new Score()).play(row.points(), wins);
            var day = days.computeIfAbsent(row.date(), k -> new Day());
            day.games.add("history:" + row.activity());
            if (wins) day.wins++;
        });
        queries.bullRounds(roster.club(), start, end, completeOnly, result -> {
            var row = result.getResultObject();
            JsonNode seats;
            try {
                JsonNode root = JSON.readTree(row.content());
                seats = root == null ? null : root.get("userinfos");
                if (seats == null || !seats.isArray()) return;
            } catch (Exception invalid) {
                org.slf4j.LoggerFactory.getLogger(ClubReports.class)
                        .warn("跳过损坏的俱乐部结算回执 {}: {}", row.roundId(), invalid.getMessage());
                return;
            }
            long high = 0;
            for (var seat : seats) {
                if (seat != null && seat.hasNonNull("score")) {
                    high = Math.max(high, seat.get("score").asLong(0L));
                }
            }
            for (var seat : seats) {
                if (seat == null || !seat.hasNonNull("uid") || !seat.hasNonNull("score")) continue;
                int uid = seat.get("uid").asInt(0);
                if (uid <= 0 || !roster.canRead(uid)) continue;
                long points = seat.get("score").asLong(0L);
                boolean win = points > 0 && points == high;
                scores.computeIfAbsent(uid, k -> new Score()).play(points, win);
                var day = days.computeIfAbsent(row.date(), k -> new Day());
                day.games.add(row.roundId());
                if (win) day.wins++;
            }
        });
        // 一份贡献可拆给多个合伙人。按实际入账的 profit 汇总，避免重复累计 profit_count。
        queries.profits(roster.club(), start, end, completeOnly, result -> {
            var row = result.getResultObject();
            int payer = row.payer(), receiver = row.receiver();
            if (roster.canRead(payer))
                scores.computeIfAbsent(payer, k -> new Score()).paid += row.amount();
            if (roster.canRead(receiver))
                scores.computeIfAbsent(receiver, k -> new Score()).income += row.amount();
        });
        long startSec = start.atZone(ZoneId.of("Asia/Shanghai")).toEpochSecond();
        long endSec = end.atZone(ZoneId.of("Asia/Shanghai")).toEpochSecond();
        queries.debits(roster.club(), startSec, endSec, completeOnly, result -> {
            var row = result.getResultObject();
            int uid = row.uid();
            if (roster.canRead(uid))
                scores.computeIfAbsent(uid, k -> new Score()).paidTimes = row.times();
        });
        queries.cards(roster.club(), start, end, result -> {
            var row = result.getResultObject();
            if (roster.canRead(row.uid()))
                days.computeIfAbsent(row.date(), k -> new Day()).cards +=
                        row.amount();
        });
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
        var today = queries.today();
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
