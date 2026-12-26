package com.j.joker.club;

import static com.j.joker.club.ClubRoster.require;
import static com.j.joker.datasource.FlexStore.field;
import static com.j.joker.datasource.FlexStore.select;

import com.j.joker.datasource.FlexStore;
import com.j.joker.interceptor.PlayerSessionRequired;
import com.j.joker.mapper.ClubManagementMapper;
import com.j.joker.utils.InfServerException;
import com.j.joker.vo.response.Response;
import com.mybatisflex.core.row.Row;
import java.time.LocalDate;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@ConditionalOnProperty(name = "JOKER_PURE_JAVA", havingValue = "true")
@Transactional(rollbackFor = Exception.class)
@PlayerSessionRequired
public class ClubManagementController {
    private final FlexStore db;
    private final ClubManagementMapper queries;
    private final ClubReports reports;
    private final ClubDistributions distributions;

    public ClubManagementController(FlexStore db, ClubManagementMapper queries) {
        this.db = db;
        this.queries = queries;
        reports = new ClubReports(queries);
        distributions = new ClubDistributions(db, queries);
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
    @Transactional(readOnly = true)
    public Response shares(
            @RequestParam int XYUid, @RequestParam int groupId, @RequestParam int searchUid) {
        var roster = ClubRoster.load(queries, groupId, XYUid, false);
        return ok(distributions.options(roster, searchUid));
    }

    @PostMapping("/selectMySonConfigDistSpe")
    @Transactional(readOnly = true)
    public Response specialShares(
            @RequestParam int XYUid, @RequestParam int groupId, @RequestParam int searchUid) {
        var roster = ClubRoster.load(queries, groupId, XYUid, false);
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
        distributions.change(ClubRoster.load(queries, groupId, XYUid, true), searchUid, distStr, false);
        return ok("保存成功");
    }

    @PostMapping("/updateMySonConfigDistSpe")
    public Response changeSpecialShares(
            @RequestParam int XYUid,
            @RequestParam int groupId,
            @RequestParam int searchUid,
            @RequestParam String distStr) {
        distributions.change(ClubRoster.load(queries, groupId, XYUid, true), searchUid, distStr, true);
        return ok("保存成功");
    }

    @PostMapping("/removeGroupPlayer2NewUp")
    public Response reassign(
            @RequestParam int XYUid,
            @RequestParam int groupId,
            @RequestParam int playerId,
            @RequestParam int newUpUid) {
        var roster = ClubRoster.load(queries, groupId, XYUid, true);
        require(XYUid == roster.owner() && playerId != roster.owner(), "仅盟主可调配其他成员");
        var member = roster.member(playerId);
        var parent = roster.member(newUpUid);
        require(parent.uid() == roster.owner() || parent.role() == 2, "上级必须为盟主或合伙人");
        require(
                !roster.inBranch(playerId, newUpUid) && roster.inBranch(roster.owner(), newUpUid),
                "上级关系无效或存在循环");
        if (member.parent() != newUpUid) {
            if (parent.uid() != roster.owner()) {
                var movedPartners = new java.util.LinkedHashSet<Integer>();
                for (var candidate : roster.members().values()) {
                    if (candidate.role() == 2 && roster.inBranch(playerId, candidate.uid())) {
                        require(candidate.percent() <= parent.percent(),
                                "待调配合伙人或其下级分成比例高于新上级，请先下调分成");
                        movedPartners.add(candidate.uid());
                    }
                }
                distributions.verifySubtreeCapsUnderParent(roster, parent.uid(), movedPartners);
            }
            require(
                    db.update("t_player_group", Row.of("up_player_id", newUpUid),
                                    field("group_id").eq(groupId).and(field("player_id").eq(playerId)))
                            == 1,
                    "成员关系已变更");
            Runnable evict = () -> {
                var cache = com.j.joker.cache.CacheManager.getCache();
                try {
                    if (cache != null) {
                        cache.hdel(com.j.joker.constants.ClubConstants.Club2InviteCode + playerId, Integer.toString(groupId));
                        cache.hdel(com.j.joker.constants.Constants.Group_Uid_Shangji_Id + groupId, Integer.toString(playerId));
                    }
                } finally {
                    com.j.joker.cache.CacheManager.releaseCache(cache);
                }
            };
            if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
                org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                        new org.springframework.transaction.support.TransactionSynchronization() {
                            @Override
                            public void afterCommit() {
                                evict.run();
                            }
                        });
            } else {
                evict.run();
            }
        }
        return ok(Map.of("upUserId", parent.uid(), "upNickName", parent.nick()));
    }

    @PostMapping("/cleanClubPlayerStorePoint")
    public Response cleanVault(
            @RequestParam int XYUid,
            @RequestParam int groupId,
            @RequestParam int opeCleanUid,
            @RequestParam int opeCount,
            @RequestParam String requestId) {
        var roster = ClubRoster.load(queries, groupId, XYUid, true);
        require(XYUid == roster.owner(), "仅盟主可清除保险柜积分");
        require(opeCount > 0 && requestId.matches("[a-zA-Z0-9_-]{8,64}"), "数量或请求编号无效");
        // 先确认请求号是否已经扣过，同号重发只展示原结果。
        var prior = db.rows(select("joker_club_vault_receipt", "target_uid", "amount")
                .where(field("club_id").eq(groupId)).and(field("operator_uid").eq(XYUid))
                .and(field("request_id").eq(requestId)));
        if (!prior.isEmpty()) {
            var row = prior.getFirst();
            require(
                    row.getInt("target_uid") == opeCleanUid
                            && row.getInt("amount") == opeCount,
                    "请求编号已用于其他操作");
            return ok("清除成功");
        }
        roster.member(opeCleanUid);
        if (opeCleanUid == roster.owner()) {
            // 旧版盟主保险柜余额在联盟总表，Java 结算还会更新成员的收入副本。
            require(queries.debitOwner(groupId, opeCount) == 1, "保险柜积分不足");
            queries.reduceOwnerCopy(groupId, opeCleanUid, opeCount);
        } else {
            require(queries.debitMember(groupId, opeCleanUid, opeCount) == 1, "保险柜积分不足");
        }
        queries.reduceTotal(groupId, opeCount);
        db.insert("joker_club_vault_receipt", Row.of("club_id", groupId).set("operator_uid", XYUid)
                .set("request_id", requestId).set("target_uid", opeCleanUid).set("amount", opeCount));
        queries.logVault(groupId, opeCleanUid, opeCount);
        return ok("清除成功");
    }

    @PostMapping("/selectJinYingZhuangkuang")
    @Transactional(readOnly = true)
    public Response operations(@RequestParam int XYUid, @RequestParam int groupId) {
        return ok(reports.operations(ClubRoster.load(queries, groupId, XYUid, false)));
    }

    @PostMapping("/selectClubPlayInfo")
    @Transactional(readOnly = true)
    public Response scores(
            @RequestParam int XYUid,
            @RequestParam int groupId,
            @RequestParam String startTime,
            @RequestParam String endTime,
            @RequestParam(defaultValue = "0") int isAllReuslt) {
        return ok(
                reports.scores(
                        ClubRoster.load(queries, groupId, XYUid, false),
                        ClubReports.hour(startTime),
                        ClubReports.hour(endTime),
                        isAllReuslt == 1));
    }

    @PostMapping("/selectGongXianByTime")
    @Transactional(readOnly = true)
    public Response contributions(
            @RequestParam int XYUid,
            @RequestParam int groupId,
            @RequestParam LocalDate resultDate) {
        return ok(reports.contributions(ClubRoster.load(queries, groupId, XYUid, false), resultDate));
    }

    @PostMapping("/selectMySonPlayInfo")
    @Transactional(readOnly = true)
    public Response team(
            @RequestParam int XYUid,
            @RequestParam int groupId,
            @RequestParam(required = false) Integer searchId,
            @RequestParam LocalDate resultDate) {
        var roster = ClubRoster.load(queries, groupId, XYUid, false);
        // 团队首页不带 searchId，下钻后才提交要查看的成员。
        int leader = searchId == null ? (roster.manager() ? roster.owner() : XYUid) : searchId;
        return ok(reports.team(roster, leader, resultDate));
    }
}
