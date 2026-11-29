package com.j.joker.club;

import static com.j.joker.club.ClubRoster.require;

import com.j.joker.interceptor.PlayerSessionRequired;
import com.j.joker.utils.InfServerException;
import com.j.joker.vo.response.Response;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.Map;

import javax.sql.DataSource;

@RestController
@ConditionalOnProperty(name = "JOKER_PURE_JAVA", havingValue = "true")
@Transactional(rollbackFor = Exception.class)
@PlayerSessionRequired
public class ClubManagementController {
    private final JdbcTemplate db;
    private final ClubReports reports;
    private final ClubDistributions distributions;

    public ClubManagementController(@Qualifier("flexDataSource") DataSource source) {
        db = new JdbcTemplate(source);
        reports = new ClubReports(db);
        distributions = new ClubDistributions(db);
    }

    private Response ok(Object value) {
        var res = new Response();
        res.setData(value);
        return res;
    }

    @ExceptionHandler(InfServerException.class)
    public Response rejected(InfServerException e) {
        var res = new Response();
        res.setReturnCode("1");
        res.setError(e.getErrorMsg());
        return res;
    }

    @PostMapping("/selectMySonConfigDist")
    public Response shares(
            @RequestParam int XYUid, @RequestParam int groupId, @RequestParam int searchUid) {
        var roster = ClubRoster.load(db, groupId, XYUid, false);
        return ok(distributions.options(roster, searchUid));
    }

    @PostMapping("/selectMySonConfigDistSpe")
    public Response specialShares(
            @RequestParam int XYUid, @RequestParam int groupId, @RequestParam int searchUid) {
        var roster = ClubRoster.load(db, groupId, XYUid, false);
        return ok(
                Map.of(
                        "distMap",
                        distributions.options(roster, searchUid),
                        "roleType",
                        roster.member(XYUid).role()));
    }

    @PostMapping("/updateMySonConfigDist")
    public Response changeShares(
            @RequestParam int XYUid,
            @RequestParam int groupId,
            @RequestParam int searchUid,
            @RequestParam String distStr) {
        distributions.change(ClubRoster.load(db, groupId, XYUid, true), searchUid, distStr, false);
        return ok("保存成功");
    }

    @PostMapping("/updateMySonConfigDistSpe")
    public Response changeSpecialShares(
            @RequestParam int XYUid,
            @RequestParam int groupId,
            @RequestParam int searchUid,
            @RequestParam String distStr) {
        distributions.change(ClubRoster.load(db, groupId, XYUid, true), searchUid, distStr, true);
        return ok("保存成功");
    }

    @PostMapping("/removeGroupPlayer2NewUp")
    public Response reassign(
            @RequestParam int XYUid,
            @RequestParam int groupId,
            @RequestParam int playerId,
            @RequestParam int newUpUid) {
        var roster = ClubRoster.load(db, groupId, XYUid, true);
        require(XYUid == roster.owner() && playerId != roster.owner(), "仅盟主可调配其他成员");
        var member = roster.member(playerId);
        var parent = roster.member(newUpUid);
        require(parent.uid() == roster.owner() || parent.role() == 2, "上级必须为盟主或合伙人");
        require(
                !roster.inBranch(playerId, newUpUid) && roster.inBranch(roster.owner(), newUpUid),
                "上级关系无效或存在循环");
        if (member.parent() != newUpUid)
            require(
                    db.update(
                                    "UPDATE t_player_group SET up_player_id=? WHERE group_id=? AND"
                                        + " player_id=?",
                                    newUpUid,
                                    groupId,
                                    playerId)
                            == 1,
                    "成员关系已变更");
        return ok(Map.of("upUserId", parent.uid(), "upNickName", parent.nick()));
    }

    @PostMapping("/cleanClubPlayerStorePoint")
    public Response cleanVault(
            @RequestParam int XYUid,
            @RequestParam int groupId,
            @RequestParam int opeCleanUid,
            @RequestParam int opeCount,
            @RequestParam String requestId) {
        var roster = ClubRoster.load(db, groupId, XYUid, true);
        require(XYUid == roster.owner(), "仅盟主可清除保险柜积分");
        require(opeCount > 0 && requestId.matches("[a-zA-Z0-9_-]{8,64}"), "数量或请求编号无效");
        // 先确认请求号是否已经扣过，同号重发只展示原结果。
        var prior =
                db.queryForList(
                        "SELECT target_uid,amount FROM joker_club_vault_receipt WHERE club_id=? AND"
                            + " operator_uid=? AND request_id=?",
                        groupId,
                        XYUid,
                        requestId);
        if (!prior.isEmpty()) {
            var row = prior.getFirst();
            require(
                    ((Number) row.get("target_uid")).intValue() == opeCleanUid
                            && ((Number) row.get("amount")).intValue() == opeCount,
                    "请求编号已用于其他操作");
            return ok("清除成功");
        }
        roster.member(opeCleanUid);
        if (opeCleanUid == roster.owner()) {
            // 旧版盟主保险柜余额在联盟总表，Java 结算还会更新成员的收入副本。
            require(
                    db.update(
                                    "UPDATE t_group_player SET"
                                        + " profit_club_count=profit_club_count-? WHERE group_id=?"
                                        + " AND profit_club_count>=?",
                                    opeCount,
                                    groupId,
                                    opeCount)
                            == 1,
                    "保险柜积分不足");
            db.update(
                    "UPDATE t_player_group SET"
                        + " repository_point=GREATEST(COALESCE(repository_point,0)-?,0) WHERE"
                        + " group_id=? AND player_id=?",
                    opeCount,
                    groupId,
                    opeCleanUid);
        } else
            require(
                    db.update(
                                    "UPDATE t_player_group SET repository_point=repository_point-?"
                                        + " WHERE group_id=? AND player_id=? AND"
                                        + " repository_point>=?",
                                    opeCount,
                                    groupId,
                                    opeCleanUid,
                                    opeCount)
                            == 1,
                    "保险柜积分不足");
        db.update(
                "UPDATE t_group_player SET profit_count=GREATEST(COALESCE(profit_count,0)-?,0)"
                    + " WHERE group_id=?",
                opeCount,
                groupId);
        db.update(
                "INSERT INTO"
                    + " joker_club_vault_receipt(club_id,operator_uid,request_id,target_uid,amount)"
                    + " VALUES(?,?,?,?,?)",
                groupId,
                XYUid,
                requestId,
                opeCleanUid,
                opeCount);
        db.update(
                "INSERT INTO"
                    + " t_clu_repository_handle_history(player_id,group_id,type,point,create_time)"
                    + " VALUES(?,?,3,?,NOW())",
                opeCleanUid,
                groupId,
                opeCount);
        return ok("清除成功");
    }

    @PostMapping("/selectJinYingZhuangkuang")
    public Response operations(@RequestParam int XYUid, @RequestParam int groupId) {
        return ok(reports.operations(ClubRoster.load(db, groupId, XYUid, false)));
    }

    @PostMapping("/selectClubPlayInfo")
    public Response scores(
            @RequestParam int XYUid,
            @RequestParam int groupId,
            @RequestParam String startTime,
            @RequestParam String endTime,
            @RequestParam(defaultValue = "0") int isAllReuslt) {
        return ok(
                reports.scores(
                        ClubRoster.load(db, groupId, XYUid, false),
                        ClubReports.hour(startTime),
                        ClubReports.hour(endTime),
                        isAllReuslt == 1));
    }

    @PostMapping("/selectGongXianByTime")
    public Response contributions(
            @RequestParam int XYUid,
            @RequestParam int groupId,
            @RequestParam LocalDate resultDate) {
        return ok(reports.contributions(ClubRoster.load(db, groupId, XYUid, false), resultDate));
    }

    @PostMapping("/selectMySonPlayInfo")
    public Response team(
            @RequestParam int XYUid,
            @RequestParam int groupId,
            @RequestParam(required = false) Integer searchId,
            @RequestParam LocalDate resultDate) {
        var roster = ClubRoster.load(db, groupId, XYUid, false);
        // 团队首页不带 searchId，下钻后才提交要查看的成员。
        int leader = searchId == null ? (roster.manager() ? roster.owner() : XYUid) : searchId;
        return ok(reports.team(roster, leader, resultDate));
    }
}
