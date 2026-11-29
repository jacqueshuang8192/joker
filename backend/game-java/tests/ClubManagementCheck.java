import com.j.joker.game.niuniu.proto.BinaryWriter;
import com.j.joker.game.niuniu.util.Json;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.util.*;

/** 通过主版大厅的十个 HTTP 路径，并用 data 的真实结账入口核对固定分成和保险柜流水。 */
public class ClubManagementCheck {
    static long inserted(Connection db, String sql, Object... values) throws Exception {
        try (var s = db.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            for (int i = 0; i < values.length; i++) s.setObject(i + 1, values[i]);
            s.executeUpdate();
            try (var rows = s.getGeneratedKeys()) {
                if (!rows.next()) throw new AssertionError("missing key");
                return rows.getLong(1);
            }
        }
    }

    static int num(Object value) {
        return ((Number) value).intValue();
    }

    static Map<?, ?> row(Object rows, int uid) {
        return ((List<?>) rows)
                .stream()
                        .map(r -> (Map<?, ?>) r)
                        .filter(m -> num(m.get("uid")) == uid)
                        .findFirst()
                        .orElseThrow();
    }

    static void check(boolean value, String reason) {
        if (!value) throw new AssertionError(reason);
    }

    public static void main(String... args) throws Exception {
        var owner = HallRoomCheck.Client.register();
        var partner = HallRoomCheck.Client.register();
        var player = HallRoomCheck.Client.register();
        var outsider = HallRoomCheck.Client.register();
        int club = HallRoomCheck.clubFixture(owner, owner, partner, player);
        try (var db = VariantsWireCheck.db()) {
            HallOperationsCheck.sql(
                    db,
                    "UPDATE t_player_group SET player_type=2 WHERE group_id=? AND player_id=?",
                    club,
                    partner.uid());
            var rules =
                    Map.of(
                            "rateOrConstant",
                            2,
                            "profit",
                            3,
                            "additionalPoint",
                            40,
                            "profitLimit",
                            0,
                            "oneOrAll",
                            1);
            long config =
                    inserted(
                            db,
                            "INSERT INTO t_group_gameconfig(group_id,level,config,status)"
                                    + " VALUES(?,302,?,1)",
                            club,
                            Json.write(rules));
            long disabled =
                    inserted(
                            db,
                            "INSERT INTO t_group_gameconfig(group_id,level,config,status)"
                                    + " VALUES(?,302,'old unparsed template',0)",
                            club);
            var tierRules =
                    Map.of(
                            "rateOrConstant", Map.of("optionValue", "3"),
                            "secConstant", Map.of("optionValue", "0-999-25,1000-9999-75"));
            long tier =
                    inserted(
                            db,
                            "INSERT INTO t_group_gameconfig(group_id,level,game_type,config,status)"
                                    + " VALUES(?,302,1,?,1)",
                            club,
                            Json.write(tierRules));
            var selection = Map.of("groupId", club, "searchUid", partner.uid());
            var defaults = (Map<?, ?>) owner.request("/selectMySonConfigDist", selection);
            check(
                    !defaults.containsKey(Long.toString(disabled)),
                    "disabled legacy template excluded");
            check(
                    num(((Map<?, ?>) defaults.get(Long.toString(config))).get("myFixedMaxProfit"))
                            == 300,
                    "fixed cap uses hundredths");
            check(
                    num(((Map<?, ?>) defaults.get(Long.toString(tier))).get("myFixedMaxProfit"))
                            == 75,
                    "tier cap reads optionValue like the room service");
            owner.request(
                    "/updateMySonConfigDist",
                    Map.of(
                            "groupId",
                            club,
                            "searchUid",
                            partner.uid(),
                            "distStr",
                            config + "-120-0,"));
            var expected =
                    Map.of(
                            "groupId",
                            club,
                            "searchUid",
                            partner.uid(),
                            "distStr",
                            config + "-120-0-10,");
            owner.request("/updateMySonConfigDistSpe", expected);
            HallOperationsCheck.denied(outsider, "/updateMySonConfigDistSpe", expected);
            HallOperationsCheck.denied(
                    owner,
                    "/updateMySonConfigDistSpe",
                    Map.of(
                            "groupId",
                            club,
                            "searchUid",
                            partner.uid(),
                            "distStr",
                            config + "-12-0-15,0-10-0-1,"));
            var special = (Map<?, ?>) owner.request("/selectMySonConfigDistSpe", selection);
            var stored =
                    (Map<?, ?>) ((Map<?, ?>) special.get("distMap")).get(Long.toString(config));
            check(
                    num(stored.get("myFixedProfit")) == 120
                            && num(stored.get("superFixedProfit")) == 10,
                    "rollback incomplete batch");
            var transfer =
                    Map.of("groupId", club, "playerId", player.uid(), "newUpUid", partner.uid());
            HallOperationsCheck.denied(player, "/removeGroupPlayer2NewUp", transfer);
            check(
                    num(
                                    ((Map<?, ?>)
                                                    owner.request(
                                                            "/removeGroupPlayer2NewUp", transfer))
                                            .get("upUserId"))
                            == partner.uid(),
                    "reassign member");
            HallOperationsCheck.denied(
                    owner,
                    "/removeGroupPlayer2NewUp",
                    Map.of("groupId", club, "playerId", partner.uid(), "newUpUid", partner.uid()));
            int otherClub = HallRoomCheck.clubFixture(outsider, outsider);
            var foreignTemplate = Map.of("groupId", otherClub, "configId", tier, "name", "其他团队");
            HallOperationsCheck.denied(outsider, "/updateGameConfig", foreignTemplate);
            HallOperationsCheck.denied(outsider, "/delGameConfig", foreignTemplate);
            owner.request(
                    "/updateGameConfig", Map.of("groupId", club, "configId", tier, "name", "分档收费"));
            check(
                    HallOperationsCheck.value(
                                    db,
                                    "SELECT COUNT(*) FROM t_group_gameconfig WHERE id="
                                            + tier
                                            + " AND name='分档收费'")
                            == 1,
                    "owner updates scoped template");
            owner.request("/delGameConfig", Map.of("groupId", club, "configId", tier));
            check(
                    HallOperationsCheck.value(
                                    db, "SELECT COUNT(*) FROM t_group_gameconfig WHERE id=" + tier)
                            == 0,
                    "owner removes scoped template");
            HallOperationsCheck.denied(
                    owner,
                    "/removeGroupPlayer2NewUp",
                    Map.of("groupId", club, "playerId", player.uid(), "newUpUid", outsider.uid()));
            HallOperationsCheck.denied(
                    owner, "/selectJinYingZhuangkuang", Map.of("groupId", otherClub));
            LegacyFlowsCheck.fund(player.uid(), 0, 2000, db);
            LegacyFlowsCheck.fund(owner.uid(), 0, 2000, db);
            int activity =
                    Math.toIntExact(
                            inserted(
                                    db,
                                    "INSERT INTO"
                                        + " t_activity(group_id,owner_id,game_id,level,game_json)"
                                        + " VALUES(?,?,302,302,?)",
                                    club,
                                    owner.uid(),
                                    Json.write(Map.of("configId", config, "round", 1))));
            var round =
                    Map.of(
                            "activity",
                            activity,
                            "level",
                            302,
                            "club",
                            club,
                            "index",
                            1,
                            "userinfos",
                            List.of(
                                    Map.of("uid", owner.uid(), "score", -1000),
                                    Map.of("uid", player.uid(), "score", 1000)));
            HallOperationsCheck.sql(
                    db,
                    "INSERT INTO"
                        + " t_free_game_round(activity_id,level,group_id,round_index,content,end_time,douniu_round_id)"
                        + " VALUES(?,302,?,1,?,NOW(),?)",
                    activity,
                    club,
                    Json.write(round),
                    UUID.randomUUID().toString());
            var packet =
                    new BinaryWriter()
                            .i32(club)
                            .i32(activity)
                            .i32(302)
                            .i32(1)
                            .bytes(Json.write(rules).getBytes(StandardCharsets.UTF_8))
                            .toByteArray();
            for (int i = 0; i < 2; i++)
                check(
                        ByteBuffer.wrap(VariantsWireCheck.data(0x1017, packet)).getInt() == 0,
                        "settlement receipt");
            check(
                    HallOperationsCheck.value(
                                    db,
                                    "SELECT profit_club_count FROM t_group_player WHERE group_id="
                                            + club)
                            == 210,
                    "owner remainder");
            check(
                    HallOperationsCheck.value(
                                    db,
                                    "SELECT repository_point FROM t_player_group WHERE group_id="
                                            + club
                                            + " AND player_id="
                                            + partner.uid())
                            == 130,
                    "fixed and extra credited once");
            String date;
            try (var stmt = db.createStatement();
                    var r = stmt.executeQuery("SELECT CURRENT_DATE()")) {
                r.next();
                date = r.getString(1);
            }
            var range =
                    Map.of(
                            "groupId",
                            club,
                            "startTime",
                            date + " 00",
                            "endTime",
                            date + " 24",
                            "isAllReuslt",
                            1);
            var play = (Map<?, ?>) owner.request("/selectClubPlayInfo", range);
            var winner = row(play.get("ClubPlayInfoVo"), player.uid());
            check(
                    num(winner.get("changePoint")) == 1000
                            && num(winner.get("dyjCount")) == 1
                            && num(winner.get("pUid")) == partner.uid(),
                    "group scores and hierarchy");
            var contribution =
                    row(
                            owner.request(
                                    "/selectGongXianByTime",
                                    Map.of("groupId", club, "resultDate", date)),
                            player.uid());
            check(num(contribution.get("gongXianCount")) == 340, "contribution counted once");
            var team =
                    row(
                            owner.request(
                                    "/selectMySonPlayInfo",
                                    Map.of("groupId", club, "resultDate", date)),
                            partner.uid());
            check(
                    num(team.get("myAllProfit")) == 130 && num(team.get("myAllSonPlayCount")) == 1,
                    "team totals");
            HallOperationsCheck.denied(
                    player,
                    "/selectMySonPlayInfo",
                    Map.of("groupId", club, "resultDate", date, "searchId", owner.uid()));
            var days =
                    (List<?>) owner.request("/selectJinYingZhuangkuang", Map.of("groupId", club));
            check(
                    num(((Map<?, ?>) days.getFirst()).get("playCount")) == 1,
                    "one game for two seats");
            // 兼容同桌重复写入的旧战绩和提前散桌形成的零局记录，并将 Java 回执与旧表分开统计。
            int oldActivity =
                    Math.toIntExact(
                            inserted(
                                    db,
                                    "INSERT INTO t_activity(group_id,game_json) VALUES(?,'{}')",
                                    club));
            int emptyActivity =
                    Math.toIntExact(
                            inserted(
                                    db,
                                    "INSERT INTO t_activity(group_id,game_json) VALUES(?,'{}')",
                                    club));
            String scoreSql =
                    "INSERT INTO"
                        + " t_group_zhanji(group_id,activity_id,player_id,create_time,play_point_count,is_dayingjia,round)"
                        + " VALUES(?,?,?,NOW()-INTERVAL 18 DAY,?,?,?)";
            HallOperationsCheck.sql(db, scoreSql, club, oldActivity, player.uid(), 100, 0, 2);
            HallOperationsCheck.sql(db, scoreSql, club, oldActivity, player.uid(), 250, 1, 2);
            HallOperationsCheck.sql(db, scoreSql, club, emptyActivity, player.uid(), 0, 0, 0);
            HallOperationsCheck.sql(db, scoreSql, club, activity, player.uid(), 1000, 1, 1);
            var month =
                    Map.of(
                            "groupId",
                            club,
                            "startTime",
                            java.time.LocalDate.parse(date).minusDays(30) + " 00",
                            "endTime",
                            date + " 24");
            var historical =
                    row(
                            ((Map<?, ?>) owner.request("/selectClubPlayInfo", month))
                                    .get("ClubPlayInfoVo"),
                            player.uid());
            check(
                    num(historical.get("changePoint")) == 1250
                            && num(historical.get("playCount")) == 2,
                    "monthly history excludes duplicate and empty tables");
            String key = UUID.randomUUID().toString();
            var debit =
                    Map.of(
                            "groupId",
                            club,
                            "opeCleanUid",
                            partner.uid(),
                            "opeCount",
                            50,
                            "requestId",
                            key);
            HallOperationsCheck.denied(partner, "/cleanClubPlayerStorePoint", debit);
            owner.request("/cleanClubPlayerStorePoint", debit);
            owner.request("/cleanClubPlayerStorePoint", debit);
            HallOperationsCheck.denied(
                    owner,
                    "/cleanClubPlayerStorePoint",
                    Map.of(
                            "groupId",
                            club,
                            "opeCleanUid",
                            partner.uid(),
                            "opeCount",
                            30,
                            "requestId",
                            key));
            check(
                    HallOperationsCheck.value(
                                    db,
                                    "SELECT repository_point FROM t_player_group WHERE group_id="
                                            + club
                                            + " AND player_id="
                                            + partner.uid())
                            == 80,
                    "vault receipt");
        }
        System.out.println(
                "Verified ten club management routes, branch permissions, counted rounds, fixed and"
                        + " extra settlement shares, and vault retries.");
    }
}
