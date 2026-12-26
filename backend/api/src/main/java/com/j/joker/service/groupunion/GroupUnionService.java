package com.j.joker.service.groupunion;

import com.j.joker.cache.CacheManager;
import com.j.joker.cache.ICache;
import com.j.joker.cache.controller.GroupPlayerCacheController;
import com.j.joker.constants.Constants;
import com.j.joker.enums.PlayerTypeEnum;
import com.j.joker.mapper.groupunion.GroupUnionMapper;
import com.j.joker.mapper.groupunion.GroupUnionMemberMapper;
import com.j.joker.utils.InfServerException;
import com.j.joker.model.TGroupUnionMember;
import com.j.joker.model.TGroupUnion;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.Date;

/**
 * Create by Mars on 2019/5/27 15:40
 */
@Service
public class GroupUnionService {

    @Autowired
    private GroupUnionMapper groupUnionMapper;
    @Autowired
    private GroupUnionMemberMapper groupUnionMemberMapper;
    @Autowired
    private GroupPlayerCacheController groupPlayerCacheController;
    @Autowired
    private com.j.joker.mapper.TGroupPlayerMapper groupPlayerMapper;
    @Autowired
    private com.j.joker.mapper.TUserMapper userMapper;

    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public void createGroupUnion(String unionName, Integer playerId) throws Exception {
        String trimmed = unionName == null ? "" : unionName.trim();
        if (trimmed.isEmpty() || trimmed.length() > 64) {
            throw new InfServerException(Constants.RETURN_CODE_PARAM_ERROR, "联盟名称须为 1 至 64 个字符");
        }
        if (playerId == null || playerId <= 0 || userMapper.findById(playerId.longValue()) == null) {
            throw new InfServerException(Constants.RETURN_CODE_PARAM_ERROR, "创建人账号不存在");
        }
        // 创建联盟，返回联盟编号
        TGroupUnion TGroupUnion = new TGroupUnion(trimmed);
        groupUnionMapper.add(TGroupUnion);
        // 把创建人加入到成员表，成员类型是盟主
        TGroupUnionMember TGroupUnionMember = new TGroupUnionMember();
        TGroupUnionMember.setPlayerId(playerId);
        TGroupUnionMember.setInviterId(playerId);
        TGroupUnionMember.setUnionId(TGroupUnion.getId());
        TGroupUnionMember.setCreateTime(new Date());
        TGroupUnionMember.setPlayerType(PlayerTypeEnum.MASTER);
        TGroupUnionMember.setBonus(100.00);
        groupUnionMemberMapper.add(TGroupUnionMember);
    }

    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public void addMgr(Integer unionId, Integer playerId1, Integer playerId2) throws Exception {
        // 不能添加自己
        if (unionId == null || playerId1 == null || playerId2 == null || playerId2 <= 0) {
            throw new InfServerException(Constants.RETURN_CODE_PARAM_ERROR, "参数无效");
        }
        if (java.util.Objects.equals(playerId1, playerId2)) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "不能添加自己");
        }
        if (groupUnionMapper.lockById(unionId) == null) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "联盟不存在");
        }
        if (userMapper.findById(playerId2.longValue()) == null) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "目标玩家不存在");
        }
        // 盟主才能添加副盟主
        Integer playerType1 = groupUnionMemberMapper.getPlayerTypeByPlayerIdAndUnionId(playerId1, unionId);
        if (playerType1 == null || playerType1 != PlayerTypeEnum.MASTER) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "盟主才有权限添加副盟主");
        }
        Integer playerType2 = groupUnionMemberMapper.getPlayerTypeByPlayerIdAndUnionId(playerId2, unionId);
        if (playerType2 != null) {
            if (playerType2 == PlayerTypeEnum.MASTER) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "不能重复添加");
            }
            groupUnionMemberMapper.setPlayerType(unionId, playerId2, PlayerTypeEnum.MANAGER);
        } else {
            TGroupUnionMember TGroupUnionMember = new TGroupUnionMember();
            TGroupUnionMember.setPlayerId(playerId2);
            TGroupUnionMember.setInviterId(playerId1);
            TGroupUnionMember.setUnionId(unionId);
            TGroupUnionMember.setCreateTime(new Date());
            TGroupUnionMember.setPlayerType(PlayerTypeEnum.MANAGER);
            TGroupUnionMember.setBonus(0.00);
            groupUnionMemberMapper.add(TGroupUnionMember);
        }
    }

    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public void addGroup(Integer playerId, Integer unionId, Integer groupId, Double bonus) {
        if (bonus == null || !Double.isFinite(bonus) || bonus < 0 || bonus > 100) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "分红比例须在 0 至 100 之间");
        }
        if (unionId == null || groupUnionMapper.lockById(unionId) == null) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "联盟不存在");
        }
        // 判断邀请人是不是联盟盟主/管理员，并核验目标俱乐部确实归属当前操作玩家所有，防止越权将他人俱乐部拉入联盟
        Integer playerType = groupUnionMemberMapper.getPlayerTypeByPlayerIdAndUnionId(playerId, unionId);
        if(playerType == null){
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "操作错误：玩家没有权限添加联盟，请联系盟主申请!!");
        }else if(playerType != PlayerTypeEnum.MASTER && playerType != PlayerTypeEnum.MANAGER){
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "玩家没有权限添加联盟，请联系盟主申请!!");
        }
        com.j.joker.model.TGroupPlayer targetClub = groupId == null ? null : groupPlayerMapper.lockClub(groupId);
        if (targetClub == null || !java.util.Objects.equals(targetClub.getOwerId(), playerId)) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "仅可将本人名下的俱乐部加入联盟");
        }
        // 添加联盟成员到联盟（SQL 内 NOT EXISTS 去重避免重复插入盟主或成员）
        groupUnionMemberMapper.addUnoinMember4Group(unionId, playerId, groupId, bonus, new Date());
    }

    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public void setBonus(Integer playerId, Integer unionId, Integer groupId, Double bonus) {
        if (bonus == null || !Double.isFinite(bonus) || bonus < 0 || bonus > 100) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "分红比例须在 0 至 100 之间");
        }
        if (unionId == null || groupUnionMapper.lockById(unionId) == null) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "联盟不存在");
        }
        // 判断邀请人是不是联盟盟主，只有盟主、管理员才能设置群组成员分红
        Integer playerType = groupUnionMemberMapper.getPlayerTypeByPlayerIdAndUnionId(playerId, unionId);
        if(playerType == null){
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "操作错误：玩家没有权限设置联盟分红!!");
        }else if(playerType != PlayerTypeEnum.MASTER && playerType != PlayerTypeEnum.MANAGER){
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "玩家没有权限设置联盟分红!!");
        }
        // 给原群群主设置分红（对应 TGroupUnionMemberMapper.xml 中的 setBonus）
        groupUnionMemberMapper.setBonus(unionId, groupId, bonus, PlayerTypeEnum.OLD_MASTER);
    }

    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public void setCost(Integer unionId, Integer playerId, Integer costPattern, Double commission, Integer costUserType) {
        if (costPattern == null || (costPattern != 1 && costPattern != 2)) {
            throw new InfServerException(Constants.RETURN_CODE_PARAM_ERROR, "抽水模式无效（须为 1 固定或 2 比例）");
        }
        if (costUserType == null || (costUserType != 0 && costUserType != 1)) {
            throw new InfServerException(Constants.RETURN_CODE_PARAM_ERROR, "抽水对象参数无效");
        }
        if (commission == null || !Double.isFinite(commission) || commission < 0
                || (costPattern == 2 && commission > 100)) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL,
                    costPattern == 2 ? "抽水比例须在 0 至 100 之间" : "固定抽水金额不能为负数");
        }
        if (unionId == null || groupUnionMapper.lockById(unionId) == null) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "联盟不存在");
        }
        // 只有盟主或管理员才能设置抽水
        Integer playerType = groupUnionMemberMapper.getPlayerTypeByPlayerIdAndUnionId(playerId, unionId);
        if(playerType == null){
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "操作错误：玩家没有权限设置联盟抽水!!");
        }else if(playerType != PlayerTypeEnum.MASTER && playerType != PlayerTypeEnum.MANAGER){
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "玩家没有权限设置联盟抽水!!");
        }
        groupUnionMapper.setCost(unionId, costPattern, commission, costUserType);
    }
}
