package com.j.joker.service.playerGroup;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.j.joker.core.rfUtil.Md5;
import com.j.joker.core.util.DateUtils;
import com.j.joker.core.util.RedisUtil;
import com.j.joker.core.util.RedisUtil3;
import com.j.joker.core.util.StringUtil;
import com.j.joker.cache.CacheManager;
import com.j.joker.cache.ICache;
import com.j.joker.cache.controller.BaseCacheController;
import com.j.joker.cache.controller.GroupPlayerCacheController;
import com.j.joker.cache.controller.PlayerCacheController;
import com.j.joker.constants.ClubConstants;
import com.j.joker.constants.Constants;
import com.j.joker.controller.playerGroup.ClubConstant;
import com.j.joker.enums.PlayerTypeEnum;
import com.j.joker.mapper.*;
import com.j.joker.model.*;
import com.j.joker.service.roomcard.RoomCardService;
import com.j.joker.service.schedule.ScheduleConstants;
import com.j.joker.utils.GameServerUtil;
import com.j.joker.utils.InfServerException;
import com.j.joker.vo.request.common.MapVo;
import org.apache.log4j.Logger;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.*;

/**
 * Created by muzi on 2017/12/7.
 */
@Service
public class TGroupPlayerService {
    private static Logger log = Logger.getLogger(TGroupPlayerService.class);

    /** 按联盟编号隔离积分、保险箱与解散操作的细粒度互斥锁，消除跨操作并发竞态及跨联盟伪竞争。 */
    private final java.util.concurrent.ConcurrentHashMap<Integer, Object> clubPointLocks = new java.util.concurrent.ConcurrentHashMap<>();

    private Object clubPointLock(Integer groupId) {
        return clubPointLocks.computeIfAbsent(groupId == null ? 0 : groupId, k -> new Object());
    }

    private static final String CLUB_NEED_GAME_LIST_ = "CLUB_NEED_GAME_LIST_";

    @Autowired
    private TGroupPlayerMapper groupPlayerMapper;
    @Autowired
    private TPlayerGroupMapper playerGroupMapper;
    @Autowired
    private GroupPlayerCacheController groupPlayerCacheController;
    @Autowired
    private TMsgPlayerGroupMapper msgPlayerGroupMapper;
    @Autowired
    private TUserMapper userMapper;
    @Autowired
    private TGroupZhanjiMapper groupZhanjiMapper;
    @Autowired
    private RoomCardService roomCardService;
    @Autowired
    private BaseCacheController baseCacheController;
    @Autowired
    private TClucoinsHandleHistoryMapper clucoinsHandleHistoryMapper;
    @Autowired
    private TCluRepositoryHandleHistoryService cluRepositoryHandleHistoryService;
    @Autowired
    private PlayerCacheController playerCacheController;
    @Autowired
    private TPointChangeRecordService pointChangeRecordService;
    @Autowired
    private TGroupXiaoHaoHistoryService xiaoHaoHistoryService;
    @Autowired
    private TPlayerGroupService playerGroupService;
    @Autowired
    private TGroupNoticeService groupNoticeService;

    private TPlayerGroup requireClubMember(Integer groupId, Integer actorUid) {
        if (groupId == null || actorUid == null) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "您不是该联盟成员");
        }
        TPlayerGroup member = playerGroupMapper.selectByPlayerIdAndGroupId(actorUid, groupId);
        if (member == null) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "您不是该联盟成员");
        }
        return member;
    }

    private void requireCanInspectMemberTree(ICache cache, Integer groupId, Integer actorUid, Integer targetUid) {
        TPlayerGroup caller = requireClubMember(groupId, actorUid);
        if (targetUid == null || actorUid.equals(targetUid)) {
            return;
        }
        if (caller.getPlayerType() == PlayerTypeEnum.MASTER
                || (cache != null && groupPlayerCacheController.isManager(cache, groupId, actorUid))) {
            return;
        }
        TPlayerGroup cursor = playerGroupMapper.selectByPlayerIdAndGroupId(targetUid, groupId);
        Set<Integer> visited = new HashSet<>();
        int hops = 0;
        while (cursor != null && cursor.getUpPlayerId() != null && visited.add(cursor.getPlayerId()) && hops++ < 16) {
            if (actorUid.equals(cursor.getUpPlayerId())) {
                return;
            }
            if (cursor.getPlayerId().equals(cursor.getUpPlayerId())) {
                break;
            }
            cursor = playerGroupMapper.selectByPlayerIdAndGroupId(cursor.getUpPlayerId(), groupId);
        }
        throw new InfServerException(Constants.RETURN_CODE_FAIL, "无权查看非名下团队数据");
    }

    /** 读取或从数据库回填 GROUP_PLAYER 缓存对象，彻底消除 Redis 缓存未命中时的空指针异常。 */
    private JSONObject ensureGroupCacheJson(ICache cache, Integer groupId) throws Exception {
        String raw = cache == null ? null : cache.hget(Constants.GROUP_PLAYER, groupId.toString());
        if (StringUtil.isEmpty(raw) && cache != null) {
            raw = initHGetGroupPlayer(cache, groupId, "", null, null, null);
        }
        JSONObject group = StringUtil.isEmpty(raw) ? null : JSONObject.parseObject(raw);
        if (group == null) {
            TGroupPlayer tgp = groupPlayerMapper.findById(groupId);
            if (tgp == null) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "联盟不存在");
            }
            group = new JSONObject();
            group.put("owerId", tgp.getOwerId());
            group.put("groupName", tgp.getGroupName());
            group.put("config", tgp.getConfig());
            group.put("players", new JSONArray());
            group.put("playerCount", 0);
        }
        if (group.getJSONArray("players") == null) {
            group.put("players", new JSONArray());
        }
        return group;
    }

    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public JSONObject insertGroupPlayer(Integer playerId, String groupName, String configArrays) throws Exception {
        ICache cache = null;

        try {
            if (playerId == null || playerId <= 0) {
                throw new InfServerException(Constants.RETURN_CODE_PARAM_ERROR, "玩家编号无效");
            }
            String cleanName = groupName == null ? "" : groupName.trim();
            if (cleanName.isEmpty() || cleanName.length() > 32 || cleanName.chars().anyMatch(ch -> ch < 32 || ch == 127)) {
                throw new InfServerException(Constants.RETURN_CODE_PARAM_ERROR, "联盟名称须为 1 至 32 个有效字符");
            }
            groupName = cleanName;
            cache = CacheManager.getCache();

            String leasthCard2CreateClu = baseCacheController.queryConfig("leasthCard2CreateClu", cache);
            if (!StringUtil.isEmpty(leasthCard2CreateClu) && Integer.parseInt(leasthCard2CreateClu) > 0) {
                Integer integer = roomCardService.queryRoomCardCount(Long.parseLong(String.valueOf (playerId)));
                if (Integer.parseInt(leasthCard2CreateClu) > integer) {
                    throw new InfServerException(Constants.RETURN_CODE_FAIL, "须有" + leasthCard2CreateClu + "张房卡才能创建联盟，请充值房卡");
                }
            }

            TUser tUser = userMapper.findById(Long.parseLong(String.valueOf (playerId)));
            if (StringUtil.isEmpty(tUser) || !Integer.valueOf(1).equals(tUser.getClubLimit())) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "您未获得创建联盟权限!");
            }

            final String inviteCode = groupPlayerCacheController.getClubInviteCode(cache);
            final String config = groupPlayerCacheController.getDefaultClubConfig();

            TGroupPlayer tgp = new TGroupPlayer();
            tgp.setOwerId(playerId);
            tgp.setGroupName(groupName);
            tgp.setConfig(config);
            groupPlayerMapper.insertGroup(tgp);
            final Integer groupId = tgp.getGroupId();

            TPlayerGroup tpg1 = new TPlayerGroup();
            tpg1.setPlayerId(playerId);
            tpg1.setGroupId(groupId);
            tpg1.setUpPlayerId(playerId);
            tpg1.setCreateTime(new Date());
            tpg1.setPlayerType(PlayerTypeEnum.MASTER);
            tpg1.setInviteCode(inviteCode);
            tpg1.setBonus(100d);
            tpg1.setIsRobot(0);
            playerGroupMapper.add(tpg1);

            // 初始化俱乐部奖池（DB 与 Redis 原子性分离：DB 事务提交后再落 Redis 与大厅广播）
            groupPlayerMapper.updateCluPointPool(groupId, 9999);

            final String finalGroupName = groupName;
            com.j.joker.utils.TxSync.afterCommit(() -> {
                ICache postCache = null;
                try {
                    postCache = CacheManager.getCache();
                    groupPlayerCacheController.insertGroupByOwerId(playerId, groupId, config, postCache, finalGroupName);
                    postCache.hset(ClubConstants.Club2InviteCode + playerId, String.valueOf(groupId), inviteCode);
                    groupPlayerCacheController.insertPlayerGroup(playerId, groupId, finalGroupName, config, postCache);
                    groupPlayerCacheController.updateClubPoint(groupId, playerId, 9999);
                    GameServerUtil.notice2HallAboutClu(Constants.CLU_CREATE, groupId, playerId);
                } catch (Exception ignored) {
                } finally {
                    if (postCache != null) CacheManager.releaseCache(postCache);
                }
            });

            JSONObject result = new JSONObject();
            result.put("groupName", groupName);
            result.put("groupId", groupId);
            result.put("owerId", playerId);
            result.put("clubCode", inviteCode);
            result.put("roleType", PlayerTypeEnum.MASTER);
            result.put("owerUrl", tUser.getSmallIcon());

            return result;


        } catch (Exception e) {
            log.error("创建联盟异常:" + e.getMessage());
            throw e;

        } finally {
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }
    }

    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public void transferClubOwner(Integer ownerId, Integer groupId, Integer assignor) throws Exception {
        try {
            if (groupId == null || groupPlayerMapper.lockClub(groupId) == null) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "联盟不存在...");
            }
            TPlayerGroup ownerTPG = playerGroupMapper.selectByPlayerIdAndGroupId(ownerId, groupId);
            if (StringUtil.isEmpty(ownerTPG) || !Integer.valueOf(PlayerTypeEnum.MASTER).equals(ownerTPG.getPlayerType())) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "您无权操作这个联盟...");
            }

            TPlayerGroup assignorTPG = playerGroupMapper.selectByPlayerIdAndGroupId(assignor, groupId);
            if (StringUtil.isEmpty(assignorTPG)) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "被转让人不存在...");
            }
            TUser sssignorInfo = userMapper.findById(Long.parseLong(String.valueOf(assignor)));
            if (StringUtil.isEmpty(sssignorInfo)) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "被转让人不存在...");
            }

            if (ownerId.equals(assignor)) return;
            if (Integer.valueOf(1).equals(assignorTPG.getIsRobot())) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "不能将盟主转让给机器人账号");
            }
            if (assignorTPG.getRepositoryPoint() != null && assignorTPG.getRepositoryPoint() != 0) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "请先提醒被转让人提取清空保险箱积分后再转让盟主");
            }
            if (groupPlayerMapper.updateClubOwnerId(groupId, ownerId, assignor) != 1) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "盟主已变更，请刷新联盟信息");
            }

            // 修改自身与被转让人角色，并清理新盟主原有的合伙人固定分成记录
            playerGroupMapper.updateRepositoryPoint(groupId, ownerId, 0);
            playerGroupMapper.setPlayerType(groupId, ownerId, PlayerTypeEnum.MEMBER, 0d, null);
            playerGroupMapper.setPlayerType(groupId, assignor, PlayerTypeEnum.MASTER, ownerTPG.getBonus(), ownerTPG.getInviteCode());
            groupPlayerMapper.deleteClubDistributions(groupId, assignor);

            // 修改旧盟主的绑定全部都到新盟主身上
            List<TPlayerGroup> ownerSonList = playerGroupMapper.selectMySonList(groupId, ownerId, null, null, null);
            List<TPlayerGroup> assignorSonList = playerGroupMapper.selectMySonList(groupId, assignor, null, null, null);
            List<Integer> ownerSonIds = new ArrayList<>();
            if (ownerSonList != null) {
                for (TPlayerGroup son : ownerSonList) {
                    if (son != null && son.getPlayerId() != null) ownerSonIds.add(son.getPlayerId());
                }
            }
            List<Integer> assignorSonIds = new ArrayList<>();
            if (assignorSonList != null) {
                for (TPlayerGroup son : assignorSonList) {
                    if (son != null && son.getPlayerId() != null) assignorSonIds.add(son.getPlayerId());
                }
            }
            playerGroupMapper.updateUpPlayerId(groupId, ownerId, assignor);
            playerGroupMapper.updateMyUpPlayerId(groupId, assignor, assignor);
            playerGroupMapper.updateMyUpPlayerId(groupId, ownerId, assignor);

            final String assignorIcon = sssignorInfo.getSmallIcon();
            com.j.joker.utils.TxSync.afterCommit(() -> {
                ICache postCache = null;
                try {
                    postCache = CacheManager.getCache();
                    for (Integer sonUid : ownerSonIds) {
                        postCache.hdel(ClubConstants.Club2InviteCode + sonUid, groupId.toString());
                        postCache.hdel(Constants.Group_Uid_Shangji_Id + groupId, String.valueOf(sonUid));
                    }
                    for (Integer sonUid : assignorSonIds) {
                        postCache.hdel(ClubConstants.Club2InviteCode + sonUid, groupId.toString());
                        postCache.hdel(Constants.Group_Uid_Shangji_Id + groupId, String.valueOf(sonUid));
                    }
                    postCache.hdel(ClubConstants.Club2InviteCode + ownerId, groupId.toString());
                    postCache.hdel(ClubConstants.Club2InviteCode + assignor, groupId.toString());
                    postCache.hdel(Constants.Group_Uid_Shangji_Id + groupId, String.valueOf(assignor));
                    postCache.hdel(Constants.Group_Uid_Shangji_Id + groupId, String.valueOf(ownerId));
                    postCache.hdel(Constants.Group_Hehuoren_Commission + groupId, String.valueOf(assignor));
                    postCache.hdel(Constants.Group_Hehuoren_Commission + groupId, String.valueOf(ownerId));
                    groupPlayerCacheController.removeRoleType(postCache, groupId, ownerId);
                    groupPlayerCacheController.removeRoleType(postCache, groupId, assignor);
                    groupPlayerCacheController.removeManager(postCache, groupId, ownerId);
                    groupPlayerCacheController.removeManager(postCache, groupId, assignor);

                    String grouInfoStr = postCache.hget(Constants.GROUP_PLAYER, String.valueOf(groupId));
                    JSONObject groupInfoJson = JSONObject.parseObject(grouInfoStr);
                    if (!StringUtil.isEmpty(groupInfoJson)) {
                        groupInfoJson.put("owerId", assignor);
                        postCache.hset(Constants.GROUP_PLAYER, String.valueOf(groupId), groupInfoJson.toJSONString());
                        JSONArray players = groupInfoJson.getJSONArray("players");
                        for (int i = 0; players != null && i < players.size(); i++) {
                            JSONObject player = players.getJSONObject(i);
                            if (!StringUtil.isEmpty(player)) {
                                Integer uid = player.getInteger("userId");
                                String playerInfoStr = postCache.hget(Constants.PLAYER_GROUP_ + uid, String.valueOf(groupId));
                                JSONObject playerInfoJson = JSONObject.parseObject(playerInfoStr);
                                if (!StringUtil.isEmpty(playerInfoJson)) {
                                    playerInfoJson.put("owerUrl", assignorIcon);
                                    playerInfoJson.put("owerId", assignor);
                                    postCache.hset(Constants.PLAYER_GROUP_ + uid, String.valueOf(groupId), playerInfoJson.toJSONString());
                                }
                            }
                        }
                    }

                    JSONObject jsonObject = new JSONObject();
                    jsonObject.put("groupId", groupId);
                    jsonObject.put("type", "transferClubOwner");
                    GameServerUtil.notice2HallPublice(Long.parseLong(String.valueOf(assignor)), jsonObject);
                } catch (Exception ignored) {
                } finally {
                    if (postCache != null) CacheManager.releaseCache(postCache);
                }
            });
        } catch (Exception e) {
            log.error("转让群主:" + e.getMessage());
            throw e;
        }
    }

    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public String applyForJoinPlayerGroup(Integer playerId, Integer groupId, Integer playerIdInvite, String inviteCode) throws Exception {
        ICache cache = null;

        try {
            //申请加入群
            cache = CacheManager.getCache();

            TPlayerGroup invitePlayer = groupPlayerMapper.selectByInviteCode(inviteCode);
            if (StringUtil.isEmpty(invitePlayer)) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "无效的邀请码");
            }
            groupId = invitePlayer.getGroupId();

            // 加俱乐部行锁串行化并发入盟，杜绝 t_player_group 插入重复成员行导致整个俱乐部 ClubRoster 瘫痪
            TGroupPlayer groupPlayer = groupPlayerMapper.lockClub(groupId);
            if (groupPlayer == null) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "抱歉,这个群不存在!!");
            }
            TPlayerGroup playerGroup = playerGroupMapper.selectByPlayerIdAndGroupId(playerId, groupId);
            if (playerGroup != null) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "您已经在这个群里面了!!");
            }
            JSONObject clubConfig = StringUtil.isEmpty(groupPlayer.getConfig()) ? new JSONObject() : JSONObject.parseObject(groupPlayer.getConfig());
            if (clubConfig == null) clubConfig = new JSONObject();
            String isAgree = clubConfig.getString(ClubConstant.is_agree);
            if (StringUtil.isEmpty(isAgree) || "0".equals(isAgree)) {
                //直接加入
                addOne2Club(cache, playerId, invitePlayer, groupPlayer, false);
            } else {
                Integer count = msgPlayerGroupMapper.selectMsg(playerId, groupId, groupPlayer.getOwerId(), 0);
                if (count <= 0) {
                    TMsgPlayerGroup msg = new TMsgPlayerGroup();
                    msg.setPlayerId(playerId);
                    msg.setGroupId(groupId);
                    msg.setOwerId(groupPlayer.getOwerId());
                    msg.setStatus(Constants.HAS_NOT_READ);
                    msg.setInviterUid(invitePlayer.getPlayerId());
                    msgPlayerGroupMapper.insert(msg);
                }
                final Integer targetGroupId = groupId;
                final Integer targetOwnerId = groupPlayer.getOwerId();
                final Integer inviterId = invitePlayer.getPlayerId();
                com.j.joker.utils.TxSync.afterCommit(() -> {
                    ICache postCache = null;
                    try {
                        postCache = CacheManager.getCache();
                        JSONObject jsonObject = new JSONObject();
                        jsonObject.put("groupId", targetGroupId);
                        jsonObject.put("type", "apply4JoinClub");
                        jsonObject.put("joinPlayer", groupPlayerCacheController.getMessageForNameAndHeadUrlAndUid(playerId, postCache));
                        jsonObject.put("upPlayer", groupPlayerCacheController.getMessageForNameAndHeadUrlAndUid(inviterId, postCache));
                        GameServerUtil.notice2HallPublice(Long.parseLong(String.valueOf(targetOwnerId)), jsonObject);
                    } catch (Exception ignored) {
                    } finally {
                        if (postCache != null) CacheManager.releaseCache(postCache);
                    }
                });
            }

            return isAgree;
            //申请直接加入联盟
//            String myInviteCode = groupPlayerCacheController.getClubInviteCode(cache);
//            TPlayerGroup newPlayer = new TPlayerGroup();
//            newPlayer.setPlayerId(playerId);
//            newPlayer.setGroupId(groupId);
//            newPlayer.setUpPlayerId(invitePlayer.getPlayerId());
//            newPlayer.setCreateTime(new Date());
//            newPlayer.setPlayerType(PlayerTypeEnum.MEMBER);
//            newPlayer.setBonus(0d);
////            newPlayer.setInviteCode(myInviteCode);
//            playerGroupMapper.add(newPlayer);
//            cache.hset(ClubConstants.Club2InviteCode + playerId,String.valueOf (groupId),myInviteCode);
//
//            //玩家(redis) 添加 群
//            groupPlayerCacheController.insertPlayerGroup(playerId,groupId,groupPlayer.getGroupName(),groupPlayer.getConfig(),cache);
//
//            //往群->玩家追加数据(redis)
//            groupPlayerCacheController.addGroupPlayer(playerId,groupId,cache);
//
//            //通知玩家已经入群
//            //通知游戏服,固定格式
//            JSONObject jo = new JSONObject();
//            jo.put("groupId",groupId);
//            jo.put("type","sure2group");
//            JSONObject data = groupPlayerCacheController.getMessageForNameAndHeadUrlAndUid(groupPlayer.getOwerId(),cache);
//            data.put("groupId",groupId);
//            jo.put("data",data);
//            GameServerUtil.notice2HallPublice(Long.parseLong(String.valueOf (playerId)),jo);
//
//            GameServerUtil.notice2HallAboutClu(Constants.CLU_MEMBER_JOIN,groupId,playerId);

//            Integer owerId = groupPlayer.getOwerId();
//            //留下记录,如果玩家不在线则调用接口通知
//            Integer count = msgPlayerGroupMapper.selectMsg(playerId,groupId,owerId,0);
//            if (count <= 0) {
//                TMsgPlayerGroup msg = new TMsgPlayerGroup();
//                msg.setPlayerId(playerId);
//                msg.setGroupId(groupId);
//                msg.setOwerId(owerId);
//                msg.setStatus(Constants.HAS_NOT_READ);
//                msg.setInviteCode(inviteCode);
//                msgPlayerGroupMapper.insert(msg);
//            }
//
//
//            //通知游戏服,固定格式
//            JSONObject jsonObject = new JSONObject();
//            jsonObject.put("groupId",groupId);
//            jsonObject.put("invitePlayer",playerIdInvite);
//            jsonObject.put("type","joinPlayerGroup");
//            JSONObject data = groupPlayerCacheController.getMessageForNameAndHeadUrlAndUid(playerId,cache);
//            data.put("groupId",groupId);
//            jsonObject.put("data",data);
//
//            //通知游戏服
//            GameServerUtil.notice2HallPublice(Long.parseLong(owerId.toString()),jsonObject);

        } catch (Exception e) {
            log.error("申请加入一个联盟:" + e.getMessage());
            throw e;
        } finally {
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }
    }

    private void addOne2Club(ICache cache, Integer playerId, TPlayerGroup invitePlayer, TGroupPlayer tpg, boolean sendMsg) throws IOException {
        TPlayerGroup newPlayer = new TPlayerGroup();
        newPlayer.setPlayerId(playerId);
        newPlayer.setGroupId(invitePlayer.getGroupId());
        newPlayer.setUpPlayerId(invitePlayer.getPlayerId());
        newPlayer.setCreateTime(new Date());
        newPlayer.setPlayerType(PlayerTypeEnum.MEMBER);
        newPlayer.setBonus(0d);
        newPlayer.setIsRobot(0);
        playerGroupMapper.add(newPlayer);

        final Integer targetGroupId = invitePlayer.getGroupId();
        final String clubName = tpg.getGroupName();
        final String clubConfig = tpg.getConfig();
        final Integer clubOwnerId = tpg.getOwerId();
        com.j.joker.utils.TxSync.afterCommit(() -> {
            ICache postCache = null;
            try {
                postCache = CacheManager.getCache();
                groupPlayerCacheController.insertPlayerGroup(playerId, targetGroupId, clubName, clubConfig, postCache);
                groupPlayerCacheController.addGroupPlayer(playerId, targetGroupId, postCache);
                // 初始化俱乐部积分（新成员从 0 开始，杜绝退群重进无限刷 9999 分）
                groupPlayerCacheController.updateClubPoint(targetGroupId, playerId, 0);
                if (sendMsg) {
                    JSONObject jo = new JSONObject();
                    jo.put("groupId", targetGroupId);
                    jo.put("type", "sure2group");
                    JSONObject data = groupPlayerCacheController.getMessageForNameAndHeadUrlAndUid(clubOwnerId, postCache);
                    data.put("groupId", targetGroupId);
                    jo.put("data", data);
                    GameServerUtil.notice2HallPublice(Long.parseLong(String.valueOf(playerId)), jo);
                }
                GameServerUtil.notice2HallAboutClu(Constants.CLU_MEMBER_JOIN, targetGroupId, playerId);
            } catch (Exception ignored) {
            } finally {
                if (postCache != null) CacheManager.releaseCache(postCache);
            }
        });
    }

    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public void inviteForJoinPlayerGroup(Integer playerId1, Integer playerId2, Integer groupId, Integer isTest) throws Exception {
        ICache cache = null;

        try {
            //申请加入群
            cache = CacheManager.getCache();

            TUser tUser = userMapper.findById(Long.parseLong(String.valueOf (playerId2)));
            if (StringUtil.isEmpty(tUser)) {
                throw new InfServerException(Constants.RETURN_CODE_PARAM_ERROR, "该玩家不存在！！");
            }

            // 加俱乐部行锁串行化并发邀请入盟，杜绝重复插入 t_player_group 成员行
            TGroupPlayer groupPlayer = groupPlayerMapper.lockClub(groupId);
            if (StringUtil.isEmpty(groupPlayer)) {
                throw new InfServerException(Constants.RETURN_CODE_PARAM_ERROR, "联盟数据异常！！");
            }

            TPlayerGroup newPlayer = playerGroupMapper.selectByPlayerIdAndGroupId(playerId2, groupId);
            if (newPlayer != null) {
                throw new InfServerException(Constants.RETURN_CODE_PARAM_ERROR, "此玩家已经在这个群里面了!!");
            }
            TPlayerGroup invitePlayer = playerGroupMapper.selectByPlayerIdAndGroupId(playerId1, groupId);
            if (StringUtil.isEmpty(invitePlayer)) {
                throw new InfServerException(Constants.RETURN_CODE_PARAM_ERROR, "玩家数据异常!!");
            }
            boolean callerIsOwner = Objects.equals(groupPlayer.getOwerId(), playerId1)
                    || Objects.equals(invitePlayer.getPlayerType(), PlayerTypeEnum.MASTER);
            boolean callerIsManager = cache != null && groupPlayerCacheController.isManager(cache, groupId, playerId1);
            boolean callerIsPartner = Objects.equals(invitePlayer.getPlayerType(), PlayerTypeEnum.PARTNER);
            JSONObject cfgJson = StringUtil.isEmpty(groupPlayer.getConfig()) ? new JSONObject() : JSONObject.parseObject(groupPlayer.getConfig());
            if (cfgJson == null) cfgJson = new JSONObject();
            if (!callerIsOwner && !callerIsManager) {
                Integer isInvitation = cfgJson.getInteger("is_invitation");
                if (isInvitation != null && isInvitation == 0) {
                    throw new InfServerException(Constants.RETURN_CODE_PARAM_ERROR, "盟主不允许成员直接邀请其他玩家，请联系盟主申请!!");
                }
                Integer isAgree = cfgJson.getInteger("is_agree");
                if (!callerIsPartner && isAgree != null && isAgree == 1) {
                    throw new InfServerException(Constants.RETURN_CODE_PARAM_ERROR, "本联盟已开启入盟审核，请通过联盟邀请码申请加入!!");
                }
            }

            newPlayer = new TPlayerGroup();
            newPlayer.setPlayerId(playerId2);
            newPlayer.setGroupId(groupId);

            int upPlayerId = groupPlayer.getOwerId();
            if (invitePlayer.getPlayerType () == null ? PlayerTypeEnum.MEMBER != null : ! invitePlayer.getPlayerType ().equals (PlayerTypeEnum.MEMBER)) {
                upPlayerId = playerId1;
            } else {

                TPlayerGroup upPG = playerGroupMapper.selectByPlayerIdAndGroupId(invitePlayer.getUpPlayerId(), groupId);
                if (!StringUtil.isEmpty(upPG) && (upPG.getPlayerType () == null ? PlayerTypeEnum.MEMBER != null : ! upPG.getPlayerType ().equals (PlayerTypeEnum.MEMBER))) {
                    upPlayerId = upPG.getPlayerId();
                }
            }
            newPlayer.setUpPlayerId(upPlayerId);
            newPlayer.setCreateTime(new Date());
            newPlayer.setPlayerType(PlayerTypeEnum.MEMBER);
            newPlayer.setBonus(0d);
            if (!StringUtil.isEmpty(isTest) && isTest > 0) {
                newPlayer.setIsRobot(1);
            } else {
                newPlayer.setIsRobot(0);
            }

            playerGroupMapper.add(newPlayer);

            final String clubName = groupPlayer.getGroupName();
            final String clubCfg = groupPlayer.getConfig();
            final Integer clubOwnerId = groupPlayer.getOwerId();
            com.j.joker.utils.TxSync.afterCommit(() -> {
                ICache postCache = null;
                try {
                    postCache = CacheManager.getCache();
                    groupPlayerCacheController.insertPlayerGroup(playerId2, groupId, clubName, clubCfg, postCache);
                    groupPlayerCacheController.addGroupPlayer(playerId2, groupId, postCache);
                    // 邀请入盟初始积分为 0（与扫码申请入盟保持一致，杜绝退盟重邀凭空刷 9999 积分）
                    groupPlayerCacheController.updateClubPoint(groupId, playerId2, 0);
                    JSONObject jo = new JSONObject();
                    jo.put("groupId", groupId);
                    jo.put("type", "sure2group");
                    JSONObject data = groupPlayerCacheController.getMessageForNameAndHeadUrlAndUid(clubOwnerId, postCache);
                    data.put("groupId", groupId);
                    jo.put("data", data);
                    GameServerUtil.notice2HallPublice(Long.parseLong(String.valueOf(playerId2)), jo);
                    GameServerUtil.notice2HallAboutClu(Constants.CLU_MEMBER_JOIN, groupId, playerId2);
                } catch (Exception ignored) {
                } finally {
                    if (postCache != null) CacheManager.releaseCache(postCache);
                }
            });

//            Integer owerId = groupPlayer.getOwerId();
//            Integer is_invitation = JSONObject.parseObject(groupPlayer.getConfig()).getInteger("is_invitation");
//            if  (is_invitation == 0 && !owerId.equals(playerId1) ) {
//                throw new InfServerException(Constants.RETURN_CODE_PARAM_ERROR,"部长不允许成员邀请其他玩家,请联系部长申请!!");
//            }
//
//            TPlayerGroup playerGroup = playerGroupMapper.selectByPlayerIdAndGroupId(playerId2, groupId);
//            if (playerGroup != null) {
//                throw new InfServerException(Constants.RETURN_CODE_PARAM_ERROR,"此玩家已经在这个群里面了!!");
//            }
//            //留下记录,如果玩家不在线则调用接口通知
//
//            Integer count = msgPlayerGroupMapper.selectMsg(playerId2,groupId,playerId1,Constants.INVITE_PLAYER);
//            if (count <= 0) {
//                TMsgPlayerGroup msg = new TMsgPlayerGroup();
//                msg.setPlayerId(playerId1);
//                msg.setGroupId(groupId);
//                msg.setOwerId(playerId2);
//                msg.setStatus(Constants.INVITE_PLAYER);
//                msgPlayerGroupMapper.insert(msg);
//            }
//
//
//            //通知游戏服,固定格式
//            JSONObject jsonObject = new JSONObject();
//            jsonObject.put("groupId",groupId);
//            jsonObject.put("type","invitePlayerGroup");
//            JSONObject data = groupPlayerCacheController.getMessageForNameAndHeadUrlAndUid(playerId2,cache);
//            data.put("groupId",groupId);
//            jsonObject.put("data",data);
//
//            //通知游戏服
//            GameServerUtil.notice2HallPublice(Long.parseLong(String.valueOf (playerId2)),jsonObject);

        } catch (Exception e) {
            log.error("邀请加入一个联盟:" + e.getMessage());
            throw e;
        } finally {
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }
    }

    public Map<String, String> selectPlayerGroup(Integer playerId) {
        ICache cache = null;

        try {
            cache = CacheManager.getCache();

            Map<String, String> result = cache.hgetAll(Constants.PLAYER_GROUP_ + playerId);
            if (org.springframework.util.CollectionUtils.isEmpty(result)) {
                List<TPlayerGroup> lists = playerGroupMapper.selectByPlayerId(playerId);
//              循环插入联盟和玩家
                if (lists != null && !lists.isEmpty()) {
                    for (TPlayerGroup playerGroup : lists) {
                        String hget = cache.hget(Constants.PLAYER_GROUP_ + playerGroup.getPlayerId(), String.valueOf (playerGroup.getGroupId ()));
                        if (StringUtil.isEmpty(hget)) {
//                        如果为空,表示没有,则往redis中存
                            JSONObject groupInfoByGroupId = groupPlayerCacheController.getGroupInfoByGroupId(cache, playerGroup.getGroupId());
                            if (groupInfoByGroupId == null || groupInfoByGroupId.getInteger("owerId") == null) continue;
                            JSONObject playerinfo = new JSONObject();
                            playerinfo.put("config", groupInfoByGroupId.getString("config"));
                            playerinfo.put("groupName", groupInfoByGroupId.getString("groupName"));
                            playerinfo.put("owerId", groupInfoByGroupId.getInteger("owerId"));
                            playerinfo.put("playerCount", groupInfoByGroupId.getInteger("playerCount"));
                            TUser tUser = userMapper.findById((long) groupInfoByGroupId.getInteger("owerId"));
                            if (StringUtil.isNotEmpty(tUser)) {
                                playerinfo.put("owerUrl", tUser.getSmallIcon());
                            }
                            cache.hset(Constants.PLAYER_GROUP_ + playerGroup.getPlayerId(), String.valueOf (playerGroup.getGroupId ()), playerinfo.toJSONString());
                        }
                    }
                }
                result = cache.hgetAll(Constants.PLAYER_GROUP_ + playerId);

                GameServerUtil.notice2HallAboutClu(Constants.CLU_REFLESH, 0, 0);

            }

            //获取各个渠道的人数
            if (!StringUtil.isEmpty(result)) {
                List<String> keys = new ArrayList<>(result.keySet());
                for (String key : keys) {
                    JSONObject jsonObject = JSONObject.parseObject(result.get(key));
                    String hget = cache.hget(Constants.GROUP_PLAYER, key);
                    if (StringUtil.isEmpty(hget)) {
                        hget = initHGetGroupPlayer(cache, Integer.valueOf(key), "", null, null, null);
                    }
                    JSONObject groupJson = StringUtil.isEmpty(hget) ? null : JSONObject.parseObject(hget);
                    if (jsonObject == null || groupJson == null) {
                        // 清理已解散/失效俱乐部的脏缓存条目，防止单条脏数据阻断整个联盟列表
                        cache.hdel(Constants.PLAYER_GROUP_ + playerId, key);
                        result.remove(key);
                        continue;
                    }
                    Integer playerCount = groupJson.getInteger("playerCount");
                    if (StringUtil.isEmpty(playerCount)) {
                        playerCount = 0;
                    }
                    jsonObject.put("playerCount", playerCount);
                    jsonObject.put("jifenCount", groupPlayerCacheController.queryClubPoint(Integer.parseInt(key), Integer.parseInt(String.valueOf (playerId)), null));
                    jsonObject.put("clubCode", groupPlayerCacheController.queryClubCode(cache, Integer.parseInt(key), playerId));
                    jsonObject.put("roleType", groupPlayerCacheController.queryRoleType(cache, Integer.parseInt(key), playerId));
                    jsonObject.put("isManager", groupPlayerCacheController.isManager(cache, Integer.parseInt(key), playerId) ? 1 : 0);
                    result.put(key, jsonObject.toJSONString());
                }
            }

            return result;
        } catch (Exception e) {
            log.error("获取群列表:" + e.getMessage());
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "处理异常,请和管理员联系!!");
        } finally {
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }
    }

    public Object selectGroupPlayerBydayingjia(Integer groupId, Integer playerIdP, String startTime, String endTime, Integer currentPage, Integer pageSize, Integer searchUid) throws Exception {
        ICache cache = null;

        try {
            cache = CacheManager.getCache();
            requireClubMember(groupId, playerIdP);

            Integer upPlayerId = null;
            Integer playerType = playerGroupMapper.getPlayTypeByGroupIdAndPlayerId(groupId, playerIdP);

            if (cache != null && groupPlayerCacheController.isManager (cache, groupId, playerIdP)) {
                //如果是管理员,则查出所有的玩家
                playerType = PlayerTypeEnum.MANAGER;
            }

            List<TPlayerGroup> list = new ArrayList<TPlayerGroup>();
            if (playerType == null ? PlayerTypeEnum.MEMBER == null : playerType.equals (PlayerTypeEnum.MEMBER)) {
                list.add(playerGroupMapper.selectByPlayerIdAndGroupId(playerIdP, groupId));
            } else {
                if (playerType == null ? PlayerTypeEnum.PARTNER == null : playerType.equals (PlayerTypeEnum.PARTNER)) {
                    upPlayerId = playerIdP;
                }
                TPlayerGroup ttt = playerGroupMapper.selectByPlayerIdAndGroupId(playerIdP, groupId);
                if (playerType == null ? PlayerTypeEnum.MASTER != null : ! playerType.equals (PlayerTypeEnum.MASTER)) {
                    list.add(ttt);
                }
                List<TPlayerGroup> sonList = playerGroupMapper.selectByGroupId(groupId, startTime, endTime, null, upPlayerId);
                for (TPlayerGroup tpg : sonList) {
                    if (!ttt.getPlayerId().equals(tpg.getPlayerId())) {
                        list.add(tpg);
                    }
                }
            }

            TGroupPlayer tgp = null;
            //处理获取的数据,处理往前端功提供的格式
            if (list.size() > 0) {
                tgp = groupPlayerMapper.findById(groupId);
                //    if (tgp != null) {
                //        JSONObject jsonObject = new JSONObject();
                //        jsonObject.put("owerId",tgp.getOwerId());
                //        cache.hset(Constants.GROUP_PLAYER,groupId.toString(),jsonObject.toJSONString());
                //    }
            }
            JSONArray resut = new JSONArray();

            //如果搜索到人则直接清空数据
            if (!StringUtil.isEmpty(searchUid)) {
                TPlayerGroup seatchTPG = null;
                for (TPlayerGroup tpg : list) {
                    if ((String.valueOf (searchUid)).equals(String.valueOf (tpg.getPlayerId ()))) {
                        seatchTPG = tpg;
                        break;
                    }
                }
                list.clear();
                if (!StringUtil.isEmpty(seatchTPG)) {
                    list.add(seatchTPG);
                }
            }

            Integer startIndex = 0;
            int safeSize = pageSize == null || pageSize < 1 ? 30 : Math.min(pageSize, 100);
            if (!StringUtil.isEmpty(currentPage)) {
                int safePage = Math.max(1, Math.min(currentPage, 100_000));
                startIndex = (safePage - 1) * safeSize;
                pageSize = safeSize;
            }
            int i = 0;
            for (TPlayerGroup tpg : list) {

                if (tgp != null) {

                    if (!StringUtil.isEmpty(currentPage)) {
                        if (startIndex <= i) {
                            Integer playerId = tpg.getPlayerId();
                            JSONObject jsonObject = new JSONObject();
                            String userId = cache.hget(Constants.PLAYER_ + playerId, "userId");
                            if (StringUtil.isEmpty(userId)) {
                                playerCacheController.queryPlayerDetail(Long.parseLong(String.valueOf (playerId)), cache, false, false);
                            }
                            jsonObject.put("userId", cache.hget(Constants.PLAYER_ + playerId, "userId"));
                            jsonObject.put("nickName", cache.hget(Constants.PLAYER_ + playerId, "nickName"));
                            jsonObject.put("photoUrl", cache.hget(Constants.PLAYER_ + playerId, "photoUrl"));

                            jsonObject.put("changciCount", tpg.getChangciCount());
//                            jsonObject.put("pointCount",tpg.getPointCount());
                            jsonObject.put("pointCount", groupPlayerCacheController.queryClubPoint(groupId, playerId, tpg.getPointCount()));
                            jsonObject.put("useClubStatus", groupPlayerCacheController.queryUserClubStatus(groupId, playerId));
                            jsonObject.put("isManager", groupPlayerCacheController.isManager(cache, groupId, playerId) ? 1 : 0);
                            jsonObject.put("roleType", groupPlayerCacheController.queryRoleType(cache, groupId, playerId));
                            jsonObject.put("dayingjiaCount", tpg.getDayingjiaCount());
                            jsonObject.put("dayingjiaPointCount", tpg.getDayingjiaPointCount());
                            jsonObject.put("upUserId", tpg.getUpPlayerId());

                            String upUid = cache.hget(Constants.PLAYER_ + tpg.getUpPlayerId(), "nickName");
                            if (StringUtil.isEmpty(upUid) && tpg.getUpPlayerId() != null) {
                                playerCacheController.queryPlayerDetail(tpg.getUpPlayerId().longValue(), cache, false, false);
                            }
                            jsonObject.put("upNickName", cache.hget(Constants.PLAYER_ + tpg.getUpPlayerId(), "nickName"));

                            if (playerId.equals(tgp.getOwerId()) ) {
                                jsonObject.put("repositoryPoint", tgp.getProfitClubCount());
                            }else {
                                jsonObject.put("repositoryPoint", tpg.getRepositoryPoint());
                            }
                            resut.add(jsonObject);
                        }
                        i++;
                        if (i >= startIndex + pageSize) {
                            break;
                        }
                    } else {
                        if (resut.size() >= 500) {
                            break;
                        }
                        Integer playerId = tpg.getPlayerId();
                        JSONObject jsonObject = new JSONObject();
                        String userId = cache.hget(Constants.PLAYER_ + playerId, "userId");
                        if (StringUtil.isEmpty(userId)) {
                            playerCacheController.queryPlayerDetail(Long.parseLong(String.valueOf (playerId)), cache, false, false);
                        }
                        jsonObject.put("userId", cache.hget(Constants.PLAYER_ + playerId, "userId"));
                        jsonObject.put("nickName", cache.hget(Constants.PLAYER_ + playerId, "nickName"));
                        jsonObject.put("photoUrl", cache.hget(Constants.PLAYER_ + playerId, "photoUrl"));

                        jsonObject.put("changciCount", tpg.getChangciCount());
                        jsonObject.put("pointCount", groupPlayerCacheController.queryClubPoint(groupId, playerId, tpg.getPointCount()));
                        jsonObject.put("useClubStatus", groupPlayerCacheController.queryUserClubStatus(groupId, playerId));
                        jsonObject.put("isManager", groupPlayerCacheController.isManager(cache, groupId, playerId) ? 1 : 0);
                        jsonObject.put("roleType", groupPlayerCacheController.queryRoleType(cache, groupId, playerId));
                        jsonObject.put("dayingjiaCount", tpg.getDayingjiaCount());
                        jsonObject.put("dayingjiaPointCount", tpg.getDayingjiaPointCount());
                        jsonObject.put("upUserId", tpg.getUpPlayerId());

                        String upUid = cache.hget(Constants.PLAYER_ + tpg.getUpPlayerId(), "nickName");
                        if (StringUtil.isEmpty(upUid) && tpg.getUpPlayerId() != null) {
                            playerCacheController.queryPlayerDetail(tpg.getUpPlayerId().longValue(), cache, false, false);
                        }
                        jsonObject.put("upNickName", cache.hget(Constants.PLAYER_ + tpg.getUpPlayerId(), "nickName"));

                        if (playerId.equals(tgp.getOwerId()) ) {
                            jsonObject.put("repositoryPoint", tgp.getProfitClubCount());
                        }else {
                            jsonObject.put("repositoryPoint", tpg.getRepositoryPoint());
                        }
                        resut.add(jsonObject);
                    }
                }
            }
            if (!StringUtil.isEmpty(currentPage)) {
                JSONObject currResult = new JSONObject();
                currResult.put("list", resut);
                if (!StringUtil.isEmpty(list)) {
                    currResult.put("count", list.size());
                } else {
                    currResult.put("count", 0);
                }
                return currResult;
            }
            return resut;
        } catch (Exception e) {
            log.error("获取群列表:" + e.getMessage());
            throw e;
        } finally {
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }
    }

    public Map<String, Object> selectMemberListBydayingjia(Integer groupId, Integer playerId, Integer pageSize, Integer currentPage) throws Exception {
        return selectMemberListBydayingjia(groupId, playerId, playerId, pageSize, currentPage);
    }

    public Map<String, Object> selectMemberListBydayingjia(Integer groupId, Integer actorUid, Integer playerId, Integer pageSize, Integer currentPage) throws Exception {
        ICache cache = null;
        try {
            cache = CacheManager.getCache();
            if (playerId == null) playerId = actorUid;
            requireCanInspectMemberTree(cache, groupId, actorUid, playerId);
            RedisUtil3 ru = RedisUtil3.getRu();
            TPlayerGroup tpg = playerGroupMapper.selectByPlayerIdAndGroupId(playerId, groupId);
            if (StringUtil.isEmpty(tpg)) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "会员数据异常");
            }
            int safePage = currentPage == null || currentPage < 1 ? 1 : Math.min(currentPage, 100_000);
            int safeSize = pageSize == null || pageSize < 1 ? 30 : Math.min(pageSize, 100);
            int startIndex = (safePage - 1) * safeSize;
            pageSize = safeSize;
            Integer roleType = PlayerTypeEnum.MEMBER;
            if (tpg.getPlayerType() == PlayerTypeEnum.MASTER) {
                playerId = null;
                roleType = null;
            }

            List<TPlayerGroup> list = playerGroupMapper.selectMySonList(groupId, playerId, roleType, startIndex, pageSize);
            Integer listCount = playerGroupMapper.selectMySonListCount(groupId, playerId, roleType, null);

            if (tpg.getPlayerType() == PlayerTypeEnum.PARTNER) {
                if (StringUtil.isEmpty(list)) {
                    list = new ArrayList<TPlayerGroup>();
                }
                list.add(0, tpg);
            }

            for (TPlayerGroup tpgs : list) {
                tpgs.setNickName(baseCacheController.queryUserNickName(cache, tpgs.getPlayerId()));
                tpgs.setPhoto(baseCacheController.queryUserPhoto(cache, tpgs.getPlayerId()));

                String countTeamYesterdayStr = ru.hget(ScheduleConstants.STT_CLUB_TEAM_GAME_COUNT_YESTERDAY_ + tpgs.getGroupId(), String.valueOf (tpgs.getPlayerId ()));
                String countPlayerYesterdayStr = ru.hget(ScheduleConstants.STT_CLUB_PLAYER_GAME_COUNT_YESTERDAY_ + tpgs.getGroupId(), String.valueOf (tpgs.getPlayerId ()));
                String countPlayerTodayStr = ru.hget(ScheduleConstants.STT_CLUB_PLAYER_GAME_COUNT_TODAY_ + tpgs.getGroupId(), String.valueOf (tpgs.getPlayerId ()));
                String countTeamTodayStr = ru.hget(ScheduleConstants.STT_CLUB_TEAM_GAME_COUNT_TODAY_ + tpgs.getGroupId(), String.valueOf (tpgs.getPlayerId ()));
                String pointChangeYesterdayStr = ru.hget(ScheduleConstants.STT_CLUB_PLAYER_POINT_CHANGE_YESTERDAY_ + tpgs.getGroupId(), String.valueOf (tpgs.getPlayerId ()));
                String pointChangeTodayStr = ru.hget(ScheduleConstants.STT_CLUB_PLAYER_POINT_CHANGE_TODAY_ + tpgs.getGroupId(), String.valueOf (tpgs.getPlayerId ()));
                String contriYesterdayStr = ru.hget(ScheduleConstants.STT_CLUB_PLAYER_CONTRI_YESTERDAY_ + tpgs.getGroupId(), String.valueOf (tpgs.getPlayerId ()));
                String contriTodayStr = ru.hget(ScheduleConstants.STT_CLUB_PLAYER_CONTRI_TODAY_ + tpgs.getGroupId(), String.valueOf (tpgs.getPlayerId ()));

                Integer countTeamYesterday = countTeamYesterdayStr == null ? 0 : Integer.parseInt(countTeamYesterdayStr);
                Integer countPlayerYesterday = countPlayerYesterdayStr == null ? 0 : Integer.parseInt(countPlayerYesterdayStr);
                Integer pointChangeYesterday = pointChangeYesterdayStr == null ? 0 : Integer.parseInt(pointChangeYesterdayStr);
                Integer pointChangeToday = pointChangeTodayStr == null ? 0 : Integer.parseInt(pointChangeTodayStr);
                Integer contriYesterday = contriYesterdayStr == null ? 0 : Integer.parseInt(contriYesterdayStr);
                Integer contriToday = contriTodayStr == null ? 0 : Integer.parseInt(contriTodayStr);
                Integer countPlayerToday = countPlayerTodayStr == null ? 0 : Integer.parseInt(countPlayerTodayStr);
                Integer countTeamToday = countTeamTodayStr == null ? 0 : Integer.parseInt(countTeamTodayStr);

                tpgs.setTeamPlayCountYesterday(countTeamYesterday);
                tpgs.setPlayCountYesterday(countPlayerYesterday);
                tpgs.setXiaohaoYesterday(pointChangeYesterday);
                tpgs.setXiaohaoToday(pointChangeToday);
                tpgs.setGongxianYesterday(contriYesterday);
                tpgs.setGongxianToday(contriToday);
                tpgs.setPlayCountToday(countPlayerToday);
                tpgs.setTeamPlayCountToday(countTeamToday);

                //如果是合伙人自己,则显示自己给自己的贡献
                if (tpg.getPlayerType() == PlayerTypeEnum.PARTNER && playerId.equals(tpgs.getPlayerId())) {
                    String contriMyselfYesterdayStr = ru.hget(ScheduleConstants.STT_CLUB_MYSELF_CONTRI_YESTERDAY_ + tpgs.getGroupId(), String.valueOf (tpgs.getPlayerId ()));
                    String contriMyselfTodayStr = ru.hget(ScheduleConstants.STT_CLUB_MYSELF_CONTRI_TODAY_ + tpgs.getGroupId(), String.valueOf (tpgs.getPlayerId ()));
                    Integer contriMyselfYesterday = contriMyselfYesterdayStr == null ? 0 : Integer.parseInt(contriMyselfYesterdayStr);
                    Integer contriMyselfToday = contriMyselfTodayStr == null ? 0 : Integer.parseInt(contriMyselfTodayStr);
                    tpgs.setGongxianYesterday(contriMyselfYesterday);
                    tpgs.setGongxianToday(contriMyselfToday);
                }

                tpgs.setPointCount(groupPlayerCacheController.queryClubPoint(groupId, tpgs.getPlayerId(), null));
            }

            Map<String, Object> result = new HashMap<String, Object>();
            result.put("list", list);
            result.put("listCount", listCount);

            return result;
        } catch (Exception e) {
            throw e;
        } finally {
            CacheManager.releaseCache(cache);
        }
    }

    public Map<String, Object> selectHhrListBydayingjia(Integer groupId, String startTime, String endTime, Integer playerId, Integer pageSize, Integer currentPage, Integer searchId) throws Exception {
        return selectHhrListBydayingjia(groupId, playerId, startTime, endTime, playerId, pageSize, currentPage, searchId);
    }

    public Map<String, Object> selectHhrListBydayingjia(Integer groupId, Integer actorUid, String startTime, String endTime, Integer playerId, Integer pageSize, Integer currentPage, Integer searchId) throws Exception {
        ICache cache = null;
        try {
            cache = CacheManager.getCache();
            if (playerId == null) playerId = actorUid;
            requireCanInspectMemberTree(cache, groupId, actorUid, playerId);
            RedisUtil ru = RedisUtil.getRu();
            RedisUtil3 ru3 = RedisUtil3.getRu();
            Map<String, Object> result = new HashMap<String, Object>();
            TPlayerGroup tpg = playerGroupMapper.selectByPlayerIdAndGroupId(playerId, groupId);
            TGroupPlayer tgp = groupPlayerMapper.findById(groupId);

            if (StringUtil.isEmpty(tpg)) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "成员数据异常");
            }

            int safePage = currentPage == null || currentPage < 1 ? 1 : Math.min(currentPage, 100_000);
            int safeSize = pageSize == null || pageSize < 1 ? 30 : Math.min(pageSize, 100);
            int startIndex = (safePage - 1) * safeSize;
            pageSize = safeSize;
            List<TPlayerGroup> list = playerGroupMapper.selectMySonListByOne(groupId, playerId, PlayerTypeEnum.PARTNER, startIndex, pageSize, searchId);
            Integer listCount = playerGroupMapper.selectMySonListCount(groupId, playerId, PlayerTypeEnum.PARTNER, searchId);
            List<TPlayerGroup> allList = playerGroupMapper.selctAllList(groupId);
            Map<Integer, Integer> uid2UpIdMap = new HashMap<Integer, Integer>();
            Map<Integer, Integer> uid2RepPointMap = new HashMap<Integer, Integer>();
            for (TPlayerGroup li : allList) {
                uid2UpIdMap.put(li.getPlayerId(), li.getUpPlayerId());
            }
            Map<String, String> usersChipMap = ru.hgetall("GROUP_USER_CHIPS_" + groupId);

            List<TPlayerGroup> repositoryList = playerGroupMapper.selectClubRepositoryPoint(groupId);
            for (TPlayerGroup repTpg : repositoryList) {
                uid2RepPointMap.put(repTpg.getPlayerId(), repTpg.getRepositoryPoint());
            }

            for (TPlayerGroup tpgs : list) {
                tpgs.setNickName(baseCacheController.queryUserNickName(cache, tpgs.getPlayerId()));
                tpgs.setPhoto(baseCacheController.queryUserPhoto(cache, tpgs.getPlayerId()));
                tpgs.setSonPool(groupPlayerCacheController.queryMySonPool(tpgs.getPlayerId(), usersChipMap, uid2UpIdMap, uid2RepPointMap));

                String countTeamYesterdayStr = ru3.hget(ScheduleConstants.STT_CLUB_TEAM_GAME_COUNT_YESTERDAY_ + tpgs.getGroupId(), String.valueOf (tpgs.getPlayerId ()));
                String countPlayerYesterdayStr = ru3.hget(ScheduleConstants.STT_CLUB_PLAYER_GAME_COUNT_YESTERDAY_ + tpgs.getGroupId(), String.valueOf (tpgs.getPlayerId ()));
                String pointChangeYesterdayStr = ru3.hget(ScheduleConstants.STT_CLUB_PLAYER_POINT_CHANGE_YESTERDAY_ + tpgs.getGroupId(), String.valueOf (tpgs.getPlayerId ()));
                String pointChangeTodayStr = ru3.hget(ScheduleConstants.STT_CLUB_PLAYER_POINT_CHANGE_TODAY_ + tpgs.getGroupId(), String.valueOf (tpgs.getPlayerId ()));
                String contriYesterdayStr = ru3.hget(ScheduleConstants.STT_CLUB_PLAYER_CONTRI_YESTERDAY_ + tpgs.getGroupId(), String.valueOf (tpgs.getPlayerId ()));
                String contriTodayStr = ru3.hget(ScheduleConstants.STT_CLUB_PLAYER_CONTRI_TODAY_ + tpgs.getGroupId(), String.valueOf (tpgs.getPlayerId ()));
                String countPlayerTodayStr = ru3.hget(ScheduleConstants.STT_CLUB_PLAYER_GAME_COUNT_TODAY_ + tpgs.getGroupId(), String.valueOf (tpgs.getPlayerId ()));
                String countTeamTodayStr = ru3.hget(ScheduleConstants.STT_CLUB_TEAM_GAME_COUNT_TODAY_ + tpgs.getGroupId(), String.valueOf (tpgs.getPlayerId ()));


                Integer countTeamYesterday = countTeamYesterdayStr == null ? 0 : Integer.parseInt(countTeamYesterdayStr);
                Integer countPlayerYesterday = countPlayerYesterdayStr == null ? 0 : Integer.parseInt(countPlayerYesterdayStr);
                Integer pointChangeYesterday = pointChangeYesterdayStr == null ? 0 : Integer.parseInt(pointChangeYesterdayStr);
                Integer pointChangeToday = pointChangeTodayStr == null ? 0 : Integer.parseInt(pointChangeTodayStr);
                Integer contriYesterday = contriYesterdayStr == null ? 0 : Integer.parseInt(contriYesterdayStr);
                Integer contriToday = contriTodayStr == null ? 0 : Integer.parseInt(contriTodayStr);
                Integer countPlayerToday = countPlayerTodayStr == null ? 0 : Integer.parseInt(countPlayerTodayStr);
                Integer countTeamToday = countTeamTodayStr == null ? 0 : Integer.parseInt(countTeamTodayStr);

                tpgs.setTeamPlayCountYesterday(countTeamYesterday);
                tpgs.setPlayCountYesterday(countPlayerYesterday);
                tpgs.setXiaohaoYesterday(pointChangeYesterday);
                tpgs.setXiaohaoToday(pointChangeToday);
                tpgs.setGongxianYesterday(contriYesterday);
                tpgs.setGongxianToday(contriToday);
                tpgs.setPlayCountToday(countPlayerToday);
                tpgs.setTeamPlayCountToday(countTeamToday);

                //合伙人的阀值
                String thresholdValueStr = ru3.hget(ClubConstant.CLUB_PARTNER_THRESHOLD_VALUE_ + groupId, tpgs.getPlayerId()+"");
                Integer thresholdValue = thresholdValueStr == null ? 0 : Integer.parseInt(thresholdValueStr);
                tpgs.setThresholdValue(thresholdValue);
            }

            result.put("list", list);
            result.put("listCount", listCount);
            result.put("sonPlayerCount", tpg.getTeamPlayCountYesterday());

            Integer myAllSonCount = playerGroupMapper.selectMySonListCount(groupId, playerId, null, null);
            result.put("myAllSonCount", myAllSonCount);

            Long mySonAllPoint = groupPlayerCacheController.queryMySonPool(playerId, usersChipMap, uid2UpIdMap, uid2RepPointMap);
            if (playerId.equals(tgp.getOwerId()) ) {
                result.put("mySonAllPoint", tgp.getPointPool() );

                String cardCountTeamTodayStr = ru3.hget(ScheduleConstants.STT_CLUB_CARD_COUNT_TODAY , String.valueOf (groupId));
                String cardCountTeamYesterdayStr = ru3.hget(ScheduleConstants.STT_CLUB_CARD_COUNT_YESTERDAY , String.valueOf (groupId));
                Integer cardCountTeamToday = cardCountTeamTodayStr == null ? 0 : Integer.parseInt(cardCountTeamTodayStr);
                Integer cardCountTeamYesterday = cardCountTeamYesterdayStr == null ? 0 : Integer.parseInt(cardCountTeamYesterdayStr);
                result.put("cardCountTeamToday", cardCountTeamToday );
                result.put("cardCountTeamYesterday", cardCountTeamYesterday );
            }else {
                result.put("mySonAllPoint", mySonAllPoint);
            }

            String countTeamYesterdayStr = ru3.hget(ScheduleConstants.STT_CLUB_TEAM_GAME_COUNT_YESTERDAY_ + groupId, String.valueOf (playerId));
            String countTeamTodayStr = ru3.hget(ScheduleConstants.STT_CLUB_TEAM_GAME_COUNT_TODAY_ + groupId, String.valueOf (playerId));
            String countTeamBeforeYesterdayStr = ru3.hget(ScheduleConstants.STT_CLUB_TEAM_GAME_COUNT_BEFORE_YESTERDAY_ + groupId, String.valueOf (playerId));
            Integer countTeamYesterday = countTeamYesterdayStr == null ? 0 : Integer.parseInt(countTeamYesterdayStr);
            Integer countTeamToday = countTeamTodayStr == null ? 0 : Integer.parseInt(countTeamTodayStr);
            Integer countTeamBeforeYesterday = countTeamBeforeYesterdayStr == null ? 0 : Integer.parseInt(countTeamBeforeYesterdayStr);
            result.put("teamPlayCountYesterday", countTeamYesterday);
            result.put("teamPlayCountToday", countTeamToday);
            result.put("teamPlayCountBeforeYesterday", countTeamBeforeYesterday);
            result.put("myBonus", tpg.getBonus());

            return result;
        } catch (Exception e) {
            throw e;
        } finally {
            CacheManager.releaseCache(cache);
        }

//        ICache cache = null;
//        try {
//            cache = CacheManager.getCache();
//
//            List<TPlayerGroup> list = playerGroupMapper.selectByGroupId(groupId, startTime, endTime, PlayerTypeEnum.PARTNER, null);
//            TGroupPlayer tgp = null;
//            //处理获取的数据,处理往前端功提供的格式
//            if (list != null && list.size() > 0 ) {
//                tgp = groupPlayerMapper.findById(groupId);
//                //    if (tgp != null) {
//                //        JSONObject jsonObject = new JSONObject();
//                //        jsonObject.put("owerId",tgp.getOwerId());
//                //        cache.hset(Constants.GROUP_PLAYER,groupId.toString(),jsonObject.toJSONString());
//                //    }
//            }
//            JSONArray resut = new JSONArray();
//            if (!StringUtil.isEmpty(startTime) || !StringUtil.isEmpty(endTime)) {
//                List<TGroupZhanji> zhanjiList = groupZhanjiMapper.selectByTime(groupId,startTime,endTime);
//
//                for (TPlayerGroup tpg : list) {
//                    int playerId = tpg.getPlayerId();
//                    JSONObject jsonObject = new JSONObject();
//                    jsonObject.put("userId",cache.hget(Constants.PLAYER_+playerId,"userId"));
//                    jsonObject.put("nickName",cache.hget(Constants.PLAYER_+playerId,"nickName"));
//                    jsonObject.put("photoUrl",cache.hget(Constants.PLAYER_+playerId,"photoUrl"));
//                    jsonObject.put("bonus", tpg.getBonus());
//                    jsonObject.put("createTime", tpg.getCreateTime());
//
//                    int changciCount = 0;
//                    int pointCount = 0;
//                    int dayingjiaCount = 0;
//                    int dayingjiaPointCount = 0;
//                    for (TGroupZhanji zj : zhanjiList) {
//                        changciCount++;
//                        pointCount += zj.getPlayPointCount();
//                        if (1 == zj.getIsDayingjia()) {
//                            dayingjiaCount++;
//                            dayingjiaPointCount += zj.getPlayPointCount();
//                        }
//                    }
//
//                    jsonObject.put("changciCount",changciCount);
//                    jsonObject.put("pointCount",pointCount);
//                    jsonObject.put("dayingjiaCount",dayingjiaCount);
//                    jsonObject.put("dayingjiaPointCount",dayingjiaPointCount);
//                    resut.add(jsonObject);
//                }
//                return resut;
//            }
//
//            for (TPlayerGroup tpg : list) {
//                if (tgp != null) {
//                    int playerId = tpg.getPlayerId();
//                    JSONObject jsonObject = new JSONObject();
//                    jsonObject.put("userId",cache.hget(Constants.PLAYER_+playerId,"userId"));
//                    jsonObject.put("nickName",cache.hget(Constants.PLAYER_+playerId,"nickName"));
//                    jsonObject.put("photoUrl",cache.hget(Constants.PLAYER_+playerId,"photoUrl"));
//
//                    jsonObject.put("changciCount",tpg.getChangciCount());
//                    jsonObject.put("pointCount",tpg.getPointCount());
//                    jsonObject.put("dayingjiaCount",tpg.getDayingjiaCount());
//                    jsonObject.put("dayingjiaPointCount",tpg.getDayingjiaPointCount());
//                    resut.add(jsonObject);
//                }
//            }
//            return resut;
//        } catch (Exception e) {
//            log.error("获取群列表:" + e.getMessage());
//            throw e;
//
//
//        }finally {
//            if (cache != null) {
//                CacheManager.releaseCache(cache);
//            }
//        }
    }


    public JSONObject selectGroupPlayer(Integer groupId, Integer byDate) throws Exception {
        return selectGroupPlayer(groupId, null, byDate);
    }

    public JSONObject selectGroupPlayer(Integer groupId, Integer actorUid, Integer byDate) throws Exception {
        ICache cache = null;

        try {
            cache = CacheManager.getCache();
            if (actorUid != null) {
                requireClubMember(groupId, actorUid);
            }
//            String dateStr = null;
//            String post_key = "_MEMBER_ALL";
//            if(byDate != null && (byDate == 0 || byDate == 1)) {
//                Date date = DateUtil.changeDate(new Date(), 5, -(byDate + 1));
//                dateStr = DateUtil.parse(date, "yyyy-MM-dd");
//                post_key = "_MEMBER_" + dateStr;
//            }
            JSONObject result = JSON.parseObject(initHGetGroupPlayer(cache, groupId, "", null, null, null));
            return result;
        } catch (Exception e) {
            log.error("获取群列表:" + e.getMessage());
            throw e;


        } finally {
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }
    }
//    public JSONObject getHhrList(Integer groupId, Integer byDate) throws Exception {
//        ICache cache = null;
//
//        try {
//            cache = CacheManager.getCache();
//            String dateStr = null;
//            String post_key = "_PARTNER_ALL";
//            if(byDate != null && (byDate == 0 || byDate == 1)) {
//                Date date = DateUtil.changeDate(new Date(), 5, -(byDate + 1));
//                dateStr = DateUtil.parse(date, "yyyy-MM-dd");
//                post_key = "_PARTNER_" + dateStr;
//            }
//            return JSON.parseObject(initHGetGroupPlayer(cache, groupId, post_key, dateStr, PlayerTypeEnum.PARTNER));
//        } catch (Exception e) {
//            log.error("获取群列表:" + e.getMessage());
//            throw e;
//
//
//        }finally {
//            if (cache != null) {
//                CacheManager.releaseCache(cache);
//            }
//        }
//    }

    private String initHGetGroupPlayer(ICache cache, Integer groupId, String post_key, String startTime, String endTime, Integer playerType) throws Exception {
        String hget = cache.hget(Constants.GROUP_PLAYER + post_key, groupId.toString());
        List<TPlayerGroup> list = playerGroupMapper.selectByGroupId(groupId, startTime, endTime, playerType, null);
        if (!StringUtil.isEmpty(hget)) {
            JSONObject cObject = JSONObject.parseObject(hget);
            if (cObject.get("playerCount") != null && !cObject.get("playerCount").toString().equals(String.valueOf (list.size ()))) {
                hget = null;
            }
        }
        //如果数据是空,则从数据库获取数据
        if (StringUtil.isEmpty(hget)) {
            TGroupPlayer tgp = null;
            //处理获取的数据,处理往前端功提供的格式
            if (list != null && list.size() > 0) {
                tgp = groupPlayerMapper.findById(groupId);
                if (tgp != null) {
                    JSONObject jsonObject = new JSONObject();
                    jsonObject.put("owerId", tgp.getOwerId());
                    jsonObject.put("groupName", tgp.getGroupName());
                    jsonObject.put("config", tgp.getConfig());
                    jsonObject.put("groupName", tgp.getGroupName());
                    jsonObject.put("playerCount", list.size());
                    cache.hset(Constants.GROUP_PLAYER + post_key, groupId.toString(), jsonObject.toJSONString());
                }
            }
            for (TPlayerGroup tpg : list) {
                if (tgp != null) {
                    groupPlayerCacheController.insertGroup(post_key, tpg.getPlayerId(), groupId, cache);
                }
            }
            hget = cache.hget(Constants.GROUP_PLAYER + post_key, groupId.toString());
        }
        return hget;
    }

    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public void updateApplyForStatus(Integer playerId, Integer msgId, Integer status) throws Exception {

        ICache cache = null;

        try {
            cache = CacheManager.getCache();

            TMsgPlayerGroup msg = msgId == null ? null : msgPlayerGroupMapper.lockById(msgId);
            if (StringUtil.isEmpty(msg)) {
                return;
            }
            TGroupPlayer groupPlayer = groupPlayerMapper.lockClub(msg.getGroupId());
            if (groupPlayer == null) {
                return;
            }
            boolean isOwner = String.valueOf(playerId).equals(String.valueOf(groupPlayer.getOwerId()));
            boolean isApplicant = String.valueOf(playerId).equals(String.valueOf(msg.getPlayerId()));
            if (!isOwner && !(isApplicant && (status == 4 || status == 6 || status == 7))) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "您无权处理该信息...");
            }

            // 仅待处理申请（status=0）允许审批通过或驳回，防止重放审批导致状态错乱
            if ((status == 1 || status == 3) && !Integer.valueOf(Constants.HAS_NOT_READ).equals(msg.getStatus())) {
                return;
            }

            //status=1 通过加入
            if (status == 1) {
                if (!isOwner) {
                    throw new InfServerException(Constants.RETURN_CODE_FAIL, "您无权处理该信息...");
                }
                TPlayerGroup invitePlayer = playerGroupMapper.selectByPlayerIdAndGroupId(msg.getInviterUid(), msg.getGroupId());
                if (StringUtil.isEmpty(invitePlayer)) {
                    return;
                }
                Integer groupId = invitePlayer.getGroupId();
                TPlayerGroup playerGroup = playerGroupMapper.selectByPlayerIdAndGroupId(msg.getPlayerId(), groupId);
                if (playerGroup == null) {
                    addOne2Club(cache, msg.getPlayerId(), invitePlayer, groupPlayer, true);
                }
            }
            msgPlayerGroupMapper.updateStatusById(msgId, status);

        } catch (Exception e) {
            log.error("处理联盟申请失败:" + e.getMessage());
            throw e;
        } finally {
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }
    }

    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public void updateApplyForStatusByInvite(Integer playerId, Integer owerId, Integer groupId, Integer status, Integer playerId1, String invitePlayerCode) throws Exception {

        ICache cache = null;

        try {
            if (playerId == null || groupId == null || status == null
                    || (status != Constants.INVITE_PLAYER_SURE && status != Constants.INVITE_PLAYER_NO_SURE)) {
                throw new InfServerException(Constants.RETURN_CODE_PARAM_ERROR, "邀请确认参数无效");
            }
            cache = CacheManager.getCache();

            // 必须锁定并核验真实存在的待处理联盟邀请记录（status=5），杜绝伪造 playerId1 强行入盟越权
            TMsgPlayerGroup pending = msgPlayerGroupMapper.findPendingInvite(playerId, groupId, Constants.INVITE_PLAYER);
            if (pending == null) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "未找到待确认的联盟邀请或邀请已失效");
            }
            TGroupPlayer tGroupPlayer = groupPlayerMapper.lockClub(groupId);
            if (null == tGroupPlayer) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "联盟不存在!!");
            }
            Integer owerId1 = tGroupPlayer.getOwerId();
            Integer realInviterUid = pending.getInviterUid() != null
                    ? pending.getInviterUid()
                    : (!Objects.equals(pending.getPlayerId(), playerId) ? pending.getPlayerId() : pending.getOwerId());
            if (realInviterUid == null) {
                realInviterUid = owerId1;
            }
            TPlayerGroup inviterMember = playerGroupMapper.selectByPlayerIdAndGroupId(realInviterUid, groupId);
            if (inviterMember == null) {
                msgPlayerGroupMapper.updateStatusById(pending.getId(), Constants.INVITE_PLAYER_NO_SURE);
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "邀请人已不在该联盟中");
            }

            msgPlayerGroupMapper.updateStatusById(pending.getId(), status);

            if (status == Constants.INVITE_PLAYER_SURE) {
                if (playerId.equals(owerId1)) {
                    throw new InfServerException(Constants.RETURN_CODE_FAIL, "您是房主,您已经在房间里面了");
                }
                if (playerGroupMapper.selectByPlayerIdAndGroupId(playerId, groupId) != null) {
                    throw new InfServerException(Constants.RETURN_CODE_FAIL, "这个玩家已经在群里面了!!");
                }
                JSONObject jsonConfig = StringUtil.isEmpty(tGroupPlayer.getConfig())
                        ? new JSONObject()
                        : JSONObject.parseObject(tGroupPlayer.getConfig());
                if (jsonConfig == null) jsonConfig = new JSONObject();
                boolean inviterPrivileged = Objects.equals(realInviterUid, owerId1)
                        || groupPlayerCacheController.isManager(cache, groupId, realInviterUid);
                boolean directJoinAllowed = inviterPrivileged || Integer.valueOf(0).equals(jsonConfig.getInteger("is_agree"));
                if (directJoinAllowed) {
                    ensureGroupCacheJson(cache, groupId);
                    // 上级必须严格绑定数据库已锁定的真实邀请人，禁止被邀请人篡改请求 inviteCode 劫持抽水归属
                    TPlayerGroup uplineMember = inviterMember;
                    if (Objects.equals(uplineMember.getPlayerType(), PlayerTypeEnum.MEMBER) && uplineMember.getUpPlayerId() != null) {
                        TPlayerGroup parent = playerGroupMapper.selectByPlayerIdAndGroupId(uplineMember.getUpPlayerId(), groupId);
                        if (parent != null && !Objects.equals(parent.getPlayerType(), PlayerTypeEnum.MEMBER)) {
                            uplineMember = parent;
                        } else {
                            TPlayerGroup ownerMember = playerGroupMapper.selectByPlayerIdAndGroupId(owerId1, groupId);
                            if (ownerMember != null) uplineMember = ownerMember;
                        }
                    }
                    addOne2Club(cache, playerId, uplineMember, tGroupPlayer, true);
                } else {
                    Integer count = msgPlayerGroupMapper.selectMsg(playerId, groupId, owerId1, 0);
                    if (count == null || count <= 0) {
                        TMsgPlayerGroup applyMsg = new TMsgPlayerGroup();
                        applyMsg.setPlayerId(playerId);
                        applyMsg.setGroupId(groupId);
                        applyMsg.setOwerId(owerId1);
                        applyMsg.setStatus(Constants.HAS_NOT_READ);
                        applyMsg.setInviterUid(realInviterUid);
                        msgPlayerGroupMapper.insert(applyMsg);
                    }
                    final Integer notifyOwnerId = owerId1;
                    final Integer notifyInviterId = realInviterUid;
                    com.j.joker.utils.TxSync.afterCommit(() -> {
                        ICache postCache = null;
                        try {
                            postCache = CacheManager.getCache();
                            JSONObject jsonObject = new JSONObject();
                            jsonObject.put("groupId", groupId);
                            jsonObject.put("type", "apply4JoinClub");
                            jsonObject.put("joinPlayer", groupPlayerCacheController.getMessageForNameAndHeadUrlAndUid(playerId, postCache));
                            jsonObject.put("upPlayer", groupPlayerCacheController.getMessageForNameAndHeadUrlAndUid(notifyInviterId, postCache));
                            GameServerUtil.notice2HallPublice(Long.parseLong(String.valueOf(notifyOwnerId)), jsonObject);
                        } catch (Exception ignored) {
                        } finally {
                            if (postCache != null) CacheManager.releaseCache(postCache);
                        }
                    });
                }
            } else if (status == Constants.INVITE_PLAYER_NO_SURE) {
                try {
                    JSONObject jo = new JSONObject();
                    jo.put("groupId", groupId);
                    jo.put("type", "notsure2invitegroup");
                    JSONObject data = groupPlayerCacheController.getMessageForNameAndHeadUrlAndUid(owerId1, cache);
                    data.put("groupId", groupId);
                    jo.put("data", data);
                    GameServerUtil.notice2HallPublice(playerId.longValue(), jo);
                } catch (Exception ignored) {
                }
            }

        } catch (Exception e) {
            log.error("处理联盟邀请确认异常:" + e.getMessage());
            throw e;
        } finally {
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }
    }

    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public void deletePlayer4GroupByOwerId(Integer playerId, Integer owerId, Integer groupId) throws Exception {
        ICache cache = null;

        try {
            if (groupId == null || playerId == null || owerId == null) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "参数错误");
            }
            // 使用 DB 俱乐部行锁与转账/保险箱/解散等资金写操作严格串行化，防止并发吞积分
            TGroupPlayer lockedClub = groupPlayerMapper.lockClub(groupId);
            if (lockedClub == null) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "联盟不存在");
            }
            Integer owerId1 = lockedClub.getOwerId();
            if (!Objects.equals(owerId, owerId1)) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "您不是群主,不允许删除这个人!!");
            }
            if (Objects.equals(playerId, owerId1)) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "您是群主,不能删除自己,如果有需要,可以解散该群!!");
            }
            cache = CacheManager.getCache();
            if (baseCacheController.isInGame(playerId, cache)) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "该成员正在牌局中，请待牌局结束后再移除");
            }
            TPlayerGroup tPlayerGroup = playerGroupMapper.selectByPlayerIdAndGroupId(playerId, groupId);
            if (StringUtil.isEmpty(tPlayerGroup)) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "该成员不在当前联盟中");
            }
            Double playerPointObj = groupPlayerCacheController.queryClubPoint(groupId, playerId, null);
            double playerPoint = playerPointObj == null ? 0d : playerPointObj;
            if (playerPoint < 0 || playerPoint >= 100) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "该玩家还有未结清积分,不允许删除");
            }
            int repoPts = tPlayerGroup.getRepositoryPoint() == null ? 0 : tPlayerGroup.getRepositoryPoint();
            if (repoPts < 0 || repoPts >= 100) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "该玩家仓库还有积分,不允许删除");
            }
            if (Integer.valueOf(1).equals(tPlayerGroup.getIsRobot())) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "删除用户异常,错误码10000");
            }

            // 清除 DB 成员关系及固定分成规则
            groupPlayerMapper.deleteClubDistributions(groupId, playerId);
            groupPlayerCacheController.deleteRedisGroupPlayer(playerId, groupId, cache);

            com.j.joker.utils.TxSync.afterCommit(() -> {
                ICache postCache = null;
                try {
                    postCache = CacheManager.getCache();
                    JSONObject group = ensureGroupCacheJson(postCache, groupId);
                    if (group != null) {
                        JSONArray players = group.getJSONArray("players");
                        List<JSONObject> list = new ArrayList<>();
                        for (int i = 0; players != null && i < players.size(); i++) {
                            JSONObject jsonObject = players.getJSONObject(i);
                            if (jsonObject != null && !playerId.equals(jsonObject.getInteger("userId"))) {
                                list.add(jsonObject);
                            }
                        }
                        group.put("players", new JSONArray((List) list));
                        Integer playerCount = group.getInteger("playerCount");
                        playerCount = StringUtil.isNotEmpty(playerCount) ? Math.max(1, playerCount - 1) : Math.max(1, list.size());
                        group.put("playerCount", playerCount);
                        postCache.hset(Constants.GROUP_PLAYER, groupId.toString(), group.toJSONString());
                    }
                    groupPlayerCacheController.removeRoleType(postCache, groupId, playerId);
                    postCache.hdel(Constants.PLAYER_GROUP_ + playerId, groupId.toString());

                    JSONObject jo = new JSONObject();
                    jo.put("groupId", groupId);
                    jo.put("type", "delPlayer4Group");
                    JSONObject data = groupPlayerCacheController.getMessageForNameAndHeadUrlAndUid(owerId, postCache);
                    data.put("groupId", groupId);
                    jo.put("data", data);
                    GameServerUtil.notice2HallPublice(Long.parseLong(String.valueOf(playerId)), jo);
                    GameServerUtil.notice2HallAboutClu(Constants.CLU_MEMBER_LEVEL, groupId, playerId);
                } catch (Exception ignored) {
                } finally {
                    if (postCache != null) CacheManager.releaseCache(postCache);
                }
            });

        } catch (Exception e) {
            log.error("群主删除群里面的某个玩家:" + e.getMessage());
            throw e;

        } finally {
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }
    }

    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public void playerExitGroupByGroupId(Integer playerId, Integer groupId) throws Exception {
        ICache cache = null;

        try {
            if (groupId == null || playerId == null) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "参数错误");
            }
            TGroupPlayer clubInfo = groupPlayerMapper.lockClub(groupId);
            if (clubInfo == null) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "联盟不存在");
            }
            if (!StringUtil.isEmpty(clubInfo.getConfig())) {
                JSONObject clubCfg = JSONObject.parseObject(clubInfo.getConfig());
                if (clubCfg != null && Integer.valueOf(0).equals(clubCfg.getInteger(ClubConstant.auto_exit_club))) {
                    throw new InfServerException(Constants.RETURN_CODE_FAIL, "当前联盟已关闭自助退盟，请联系盟主处理");
                }
            }
            cache = CacheManager.getCache();
            if (baseCacheController.isInGame(playerId, cache)) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "您正在牌局中，请退出牌局后再操作");
            }

            TPlayerGroup playerGroup = playerGroupMapper.selectByPlayerIdAndGroupId(playerId, groupId);
            if (StringUtil.isEmpty(playerGroup)) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "联盟用户异常");
            }
            if (Integer.valueOf(PlayerTypeEnum.MASTER).equals(playerGroup.getPlayerType())) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "您是群主,请不要自己退出群!!");
            }
            Double playerPointObj = groupPlayerCacheController.queryClubPoint(groupId, playerId, null);
            double playerPoint = playerPointObj == null ? 0d : playerPointObj;
            if (playerPoint < 0 || playerPoint >= 100) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "您还有未结清积分,不允许退出联盟");
            }
            int repoPts = playerGroup.getRepositoryPoint() == null ? 0 : playerGroup.getRepositoryPoint();
            if (repoPts < 0 || repoPts >= 100) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "该玩家仓库还有积分,不允许删除");
            }

            // 清除 DB 成员关系及固定分成规则
            groupPlayerMapper.deleteClubDistributions(groupId, playerId);
            groupPlayerCacheController.deleteRedisGroupPlayer(playerId, groupId, cache);

            com.j.joker.utils.TxSync.afterCommit(() -> {
                ICache postCache = null;
                try {
                    postCache = CacheManager.getCache();
                    JSONObject group = ensureGroupCacheJson(postCache, groupId);
                    if (group != null) {
                        JSONArray players = group.getJSONArray("players");
                        List<JSONObject> list = new ArrayList<>();
                        for (int i = 0; players != null && i < players.size(); i++) {
                            JSONObject jsonObject = players.getJSONObject(i);
                            if (jsonObject != null && !(String.valueOf(playerId)).equals(jsonObject.getString("userId"))) {
                                list.add(jsonObject);
                            }
                        }
                        group.put("players", new JSONArray((List) list));
                        Integer playerCount = group.getInteger("playerCount");
                        playerCount = StringUtil.isNotEmpty(playerCount) ? Math.max(1, playerCount - 1) : Math.max(1, list.size());
                        group.put("playerCount", playerCount);
                        postCache.hset(Constants.GROUP_PLAYER, groupId.toString(), group.toJSONString());
                    }
                    groupPlayerCacheController.removeRoleType(postCache, groupId, playerId);
                    postCache.hdel(Constants.PLAYER_GROUP_ + playerId, groupId.toString());
                    GameServerUtil.notice2HallAboutClu(Constants.CLU_MEMBER_LEVEL, groupId, playerId);
                } catch (Exception ignored) {
                } finally {
                    if (postCache != null) CacheManager.releaseCache(postCache);
                }
            });

        } catch (Exception e) {
            log.error("玩家退群:" + e.getMessage());
            throw e;
        } finally {
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }
    }

    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public void deleteGroupByOwerId(Integer owerId, Integer groupId) throws Exception {

        ICache cache = null;

        try {
            cache = CacheManager.getCache();

            TGroupPlayer lockedClub = groupPlayerMapper.lockClub(groupId);
            if (lockedClub == null) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "联盟不存在!!");
            }
            if (!Objects.equals(owerId, lockedClub.getOwerId())) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "您不是群主,不允许解散此群!!");
            }
            if (groupPlayerMapper.countActiveClubActivities(groupId) > 0) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "联盟尚有未结束的牌局，请待所有牌桌结束后再解散联盟!!");
            }

            JSONObject group = ensureGroupCacheJson(cache, groupId);
            List<TPlayerGroup> allMembers = playerGroupMapper.selectByGroupId(groupId, null, null, null, null);
            if (allMembers != null) {
                for (TPlayerGroup member : allMembers) {
                    if (member == null || member.getPlayerId() == null) {
                        continue;
                    }
                    if (baseCacheController.isInGame(member.getPlayerId(), cache)) {
                        throw new InfServerException(Constants.RETURN_CODE_FAIL, "尚有成员正在对局中，请待牌局结束后再解散联盟!!");
                    }
                    if (owerId.equals(member.getPlayerId())) {
                        continue;
                    }
                    Double livePoint = groupPlayerCacheController.queryClubPoint(groupId, member.getPlayerId(), member.getPointCount());
                    long pts = livePoint == null ? 0L : Math.round(livePoint);
                    int repoPts = member.getRepositoryPoint() == null ? 0 : member.getRepositoryPoint();
                    if (pts < 0L || pts >= 100L || repoPts < 0 || repoPts >= 100) {
                        throw new InfServerException(Constants.RETURN_CODE_FAIL, "尚有成员持有未结清的积分或保险箱余额，请先清零后再解散联盟!!");
                    }
                }
            }

            Set<Integer> memberIds = new HashSet<>();
            JSONArray playersSnapshot = group.getJSONArray("players");
            for (int i = 0; playersSnapshot != null && i < playersSnapshot.size(); i++) {
                Integer userId = playersSnapshot.getJSONObject(i).getInteger("userId");
                if (userId != null) memberIds.add(userId);
            }
            if (allMembers != null) {
                for (TPlayerGroup member : allMembers) {
                    if (member != null && member.getPlayerId() != null) memberIds.add(member.getPlayerId());
                }
            }

            // 删除联盟 DB 数据（含分成规则与玩法房间模板）
            groupPlayerMapper.deleteClubDistributions(groupId, null);
            groupPlayerMapper.deleteClubGameConfigs(groupId);
            playerGroupMapper.deleteByGroupId(groupId);
            groupPlayerMapper.removeById(groupId);

            final JSONArray notifyPlayers = playersSnapshot;
            com.j.joker.utils.TxSync.afterCommit(() -> {
                ICache postCache = null;
                try {
                    postCache = CacheManager.getCache();
                    if (notifyPlayers != null && !notifyPlayers.isEmpty()) {
                        try {
                            JSONObject jo = new JSONObject();
                            jo.put("type", "jiesanRoom");
                            jo.put("groupId", groupId);
                            jo.put("data", groupPlayerCacheController.getMessageForNameAndHeadUrlAndUid(owerId, postCache));
                            GameServerUtil.notice2HallAllPublice(owerId, notifyPlayers, jo.toJSONString());
                        } catch (Exception ignored) {
                        }
                    }
                    for (Integer userId : memberIds) {
                        postCache.hdel(Constants.PLAYER_GROUP_ + userId, groupId.toString());
                        postCache.hdel(ClubConstants.Club2InviteCode + userId, groupId.toString());
                    }
                    postCache.hdel(Constants.GROUP_PLAYER, groupId.toString());
                    postCache.del("GROUP_USER_CHIPS_" + groupId);
                    postCache.del(ClubConstants.Club2UserIsManagerSet + groupId);
                    postCache.del(Constants.Group_Hehuoren_Commission + groupId);
                    postCache.del(Constants.Group_Uid_Shangji_Id + groupId);
                    try {
                        RedisUtil.getRu().del("GROUP_USER_CHIPS_" + groupId);
                    } catch (Exception ignored) {
                    }
                    try {
                        GameServerUtil.notice2HallAboutClu(Constants.CLU_CLOSE, groupId, owerId);
                    } catch (Exception ignored) {
                    }
                } catch (Exception ignored) {
                } finally {
                    if (postCache != null) CacheManager.releaseCache(postCache);
                }
            });

        } catch (Exception e) {
            log.error("群主删除群:" + e.getMessage());
            throw e;

        } finally {
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }
    }

    public void updateGroupNameByOwerId(Integer owerId, Integer groupId, String groupName) throws Exception {
        ICache cache = null;

        try {
            String trimmedName = groupName == null ? "" : groupName.trim();
            if (trimmedName.isEmpty() || trimmedName.length() > 32) {
                throw new InfServerException(Constants.RETURN_CODE_PARAM_ERROR, "联盟名称须为 1 至 32 个字符!!");
            }
            cache = CacheManager.getCache();

            JSONObject group = ensureGroupCacheJson(cache, groupId);
            Integer owerId1 = group.getInteger("owerId");
            if (!owerId.equals(owerId1)) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "您不是群主,不允更新名字!!");
            }

            TGroupPlayer groupPlayer = groupPlayerMapper.findById(groupId);
            if (groupPlayer == null) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "联盟不存在!!");
            }
            groupPlayer.setGroupName(trimmedName);
            groupPlayerMapper.update(groupPlayer, false);

            // 同步更新 GROUP_PLAYER 缓存与各成员 PLAYER_GROUP_ 缓存中的名称
            group.put("groupName", trimmedName);
            cache.hset(Constants.GROUP_PLAYER, String.valueOf(groupId), group.toJSONString());
            JSONArray players = group.getJSONArray("players");
            for (int i = 0; players != null && i < players.size(); i++) {
                Integer userId = players.getJSONObject(i).getInteger("userId");
                String config = groupPlayer.getConfig();
                groupPlayerCacheController.insertPlayerGroup(userId, groupId, trimmedName, config, cache);
            }

        } catch (Exception e) {
            log.error("群主更改群名字:" + e.getMessage());
            throw e;

        } finally {
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }
    }

    public Long queryGroupOwerId(Integer groupId, ICache cache) throws Exception {
        try {
            String hget = cache.hget(Constants.GROUP_PLAYER, String.valueOf (groupId));
            if (StringUtil.isEmpty(hget)) {
                Long groupOwerId = groupPlayerMapper.queryGroupOwerId(groupId);
                return groupOwerId;
            }
            JSONObject jsonObject = JSONObject.parseObject(hget);
            return jsonObject.getLong("owerId");
        } catch (Exception e) {
            log.error("查询群主的ID" + e.getMessage());
            throw e;
        } finally {

        }
    }

    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public void updateGroupConfig(Integer groupId, Integer playerId, Integer is_config, Integer is_invitation, Integer is_agree, String SelectGameConfig, Integer SelectGameConfigIndex,
                                  Integer show_ranking, Integer show_member, Integer show_record, Integer is_chat, Integer exchange_status, Integer club_status, Integer show_table,
                                  Integer auto_exit_club) throws Exception {
        try {
            if (groupId == null) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "联盟不存在!!");
            }
            TGroupPlayer tGroupPlayer = groupPlayerMapper.lockClub(groupId);
            if (tGroupPlayer == null) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "联盟不存在!!");
            }
            if (!Objects.equals(tGroupPlayer.getOwerId(), playerId)) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "您不是盟主,无权更改配置!!");
            }
            JSONObject jsonObject = StringUtil.isEmpty(tGroupPlayer.getConfig()) ? new JSONObject() : JSONObject.parseObject(tGroupPlayer.getConfig());
            if (jsonObject == null) jsonObject = new JSONObject();
            if (StringUtil.isNotEmpty(is_config)) {
                jsonObject.put(ClubConstant.is_config, is_config);
            }
            if (StringUtil.isNotEmpty(is_invitation)) {
                jsonObject.put(ClubConstant.is_invitation, is_invitation);
            }
            if (StringUtil.isNotEmpty(is_agree)) {
                jsonObject.put(ClubConstant.is_agree, is_agree);
            }
            if (StringUtil.isNotEmpty(show_ranking)) {
                jsonObject.put(ClubConstant.show_ranking, show_ranking);
            }
            if (StringUtil.isNotEmpty(show_member)) {
                jsonObject.put(ClubConstant.show_member, show_member);
            }
            if (StringUtil.isNotEmpty(show_record)) {
                jsonObject.put(ClubConstant.show_record, show_record);
            }
            if (StringUtil.isNotEmpty(is_chat)) {
                jsonObject.put(ClubConstant.is_chat, is_chat);
            }
            if (StringUtil.isNotEmpty(exchange_status)) {
                jsonObject.put(ClubConstant.exchange_status, exchange_status);
            }
            if (StringUtil.isNotEmpty(club_status)) {
                jsonObject.put(ClubConstant.club_status, club_status);
            }

            if (StringUtil.isNotEmpty(show_table)) {
                jsonObject.put(ClubConstant.show_table, show_table);
            }

            if (StringUtil.isNotEmpty(auto_exit_club) ) {
                jsonObject.put(ClubConstant.auto_exit_club, auto_exit_club);
            }

            if (StringUtil.isNotEmpty(SelectGameConfig)) {
                if (SelectGameConfigIndex == null) {
                    // 老游戏写法，不传index就按老写法来
                    jsonObject.put("SelectGameConfig", SelectGameConfig);
                } else {
                    Object object = jsonObject.get("SelectGameConfig");
                    String str = object == null ? "[]" : object.toString();
                    JSONArray jsonArray = JSONArray.parseArray(str);
                    if (jsonArray == null) jsonArray = new JSONArray();
                    JSONObject newJsonObject = JSONObject.parseObject(SelectGameConfig);
                    if (newJsonObject == null) {
                        throw new InfServerException(Constants.RETURN_CODE_PARAM_ERROR, "玩法配置格式无效!!");
                    }
                    if (SelectGameConfigIndex == -1) {
                        if (jsonArray.size() >= 16) {
                            throw new InfServerException(Constants.RETURN_CODE_PARAM_ERROR, "最多配置 16 个玩法!!");
                        }
                        // 添加玩法
                        jsonArray.add(newJsonObject);
                    } else if (SelectGameConfigIndex >= 0 && SelectGameConfigIndex < jsonArray.size()) {
                        // 修改玩法
                        jsonArray.set(SelectGameConfigIndex, newJsonObject);
                    } else {
                        throw new InfServerException(Constants.RETURN_CODE_PARAM_ERROR, "玩法索引越界!!");
                    }
                    jsonObject.put("SelectGameConfig", jsonArray);
                }
            }
            String serializedConfig = jsonObject.toJSONString();
            if (serializedConfig.length() > 2000) {
                throw new InfServerException(Constants.RETURN_CODE_PARAM_ERROR, "联盟配置超长，请精简玩法配置!!");
            }
            tGroupPlayer.setConfig(serializedConfig);
            groupPlayerMapper.update(tGroupPlayer, false);

            com.j.joker.utils.TxSync.afterCommit(() -> {
                ICache postCache = null;
                try {
                    postCache = CacheManager.getCache();
                    JSONObject jsonConfig = ensureGroupCacheJson(postCache, groupId);
                    if (jsonConfig == null) return;
                    jsonConfig.put("config", serializedConfig);
                    postCache.hset(Constants.GROUP_PLAYER, groupId.toString(), jsonConfig.toJSONString());

                    JSONObject jo = new JSONObject();
                    jo.put("groupId", groupId);
                    jo.put("type", "updateClubConfig");
                    jo.put("data", serializedConfig);

                    JSONArray players = jsonConfig.getJSONArray("players");
                    for (int i = 0; players != null && i < players.size(); i++) {
                        JSONObject memberObj = players.getJSONObject(i);
                        Integer memberUid = memberObj == null ? null : memberObj.getInteger("userId");
                        if (memberUid == null) continue;
                        String hget1 = postCache.hget(Constants.PLAYER_GROUP_ + memberUid, groupId.toString());
                        if (StringUtil.isNotEmpty(hget1)) {
                            JSONObject js = JSONObject.parseObject(hget1);
                            if (js != null) {
                                js.put("config", serializedConfig);
                                postCache.hset(Constants.PLAYER_GROUP_ + memberUid, groupId.toString(), js.toJSONString());
                            }
                            try {
                                GameServerUtil.notice2HallPublice(memberUid.longValue(), jo);
                            } catch (Exception ignored) {
                            }
                        }
                    }
                } catch (Exception ex) {
                    log.warn("更新联盟配置提交后刷新缓存失败 club=" + groupId, ex);
                } finally {
                    if (postCache != null) CacheManager.releaseCache(postCache);
                }
            });
        } catch (InfServerException e) {
            throw e;
        } catch (Exception e) {
            log.error("更新游戏配置" + e.getMessage());
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "网络异常,请稍后再试!!");
        }

    }


    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public void deleteGroupConfig(Integer groupId, Integer playerId, Integer SelectGameConfigIndex) {
        try {
            if (groupId == null) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "联盟不存在!!");
            }
            TGroupPlayer tGroupPlayer = groupPlayerMapper.lockClub(groupId);
            if (tGroupPlayer == null) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "联盟不存在!!");
            }
            if (!Objects.equals(tGroupPlayer.getOwerId(), playerId)) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "您不是部长,无权更改配置!!");
            }

            JSONObject jsonObject = StringUtil.isEmpty(tGroupPlayer.getConfig()) ? new JSONObject() : JSONObject.parseObject(tGroupPlayer.getConfig());
            if (jsonObject == null) jsonObject = new JSONObject();
            Object object = jsonObject.get("SelectGameConfig");
            String str = object == null ? "[]" : object.toString();
            JSONArray jsonArray = JSONArray.parseArray(str);
            if (jsonArray == null || SelectGameConfigIndex == null || SelectGameConfigIndex < 0 || SelectGameConfigIndex >= jsonArray.size()) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "[非法操作]无法删除一个不存在的玩法!!");
            }
            jsonArray.remove((int) SelectGameConfigIndex);
            jsonObject.put("SelectGameConfig", jsonArray);

            String serializedConfig = jsonObject.toJSONString();
            tGroupPlayer.setConfig(serializedConfig);
            groupPlayerMapper.update(tGroupPlayer, false);

            com.j.joker.utils.TxSync.afterCommit(() -> {
                ICache postCache = null;
                try {
                    postCache = CacheManager.getCache();
                    JSONObject jsonConfig = ensureGroupCacheJson(postCache, groupId);
                    if (jsonConfig == null) return;
                    jsonConfig.put("config", serializedConfig);
                    postCache.hset(Constants.GROUP_PLAYER, groupId.toString(), jsonConfig.toJSONString());
                    JSONArray players = jsonConfig.getJSONArray("players");
                    for (int i = 0; players != null && i < players.size(); i++) {
                        JSONObject memberObj = players.getJSONObject(i);
                        Integer memberUid = memberObj == null ? null : memberObj.getInteger("userId");
                        if (memberUid == null) continue;
                        String hget1 = postCache.hget(Constants.PLAYER_GROUP_ + memberUid, groupId.toString());
                        if (StringUtil.isNotEmpty(hget1)) {
                            JSONObject js = JSONObject.parseObject(hget1);
                            if (js != null) {
                                js.put("config", serializedConfig);
                                postCache.hset(Constants.PLAYER_GROUP_ + memberUid, groupId.toString(), js.toJSONString());
                            }
                        }
                    }
                } catch (Exception ex) {
                    log.warn("删除联盟配置提交后刷新缓存失败 club=" + groupId, ex);
                } finally {
                    if (postCache != null) CacheManager.releaseCache(postCache);
                }
            });
        } catch (InfServerException e) {
            throw e;
        } catch (Exception e) {
            log.error("删除游戏配置" + e.getMessage());
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "网络异常,请稍后再试!!");
        }
    }

    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public int cluCoinsHandle(Integer groupId, Integer ownerId, Integer playerId, Integer type, Integer coins, String sign, Integer useType) {

        ICache cache = null;

        try {
            if (groupId == null || ownerId == null || playerId == null || type == null
                    || (type != Constants.Coins_add && type != Constants.Coins_sub)
                    || coins == null || coins <= 0 || Objects.equals(ownerId, playerId)) {
                return Constants.Limit_Err;
            }
            cache = CacheManager.getCache();

            TUser tUser = userMapper.findById(Long.parseLong(String.valueOf(playerId)));
            if (StringUtil.isEmpty(tUser)) {
                return Constants.TUSER_Err;
            }

            String md5 = Md5.getMd5ofStr("addCoins" + groupId + "_" + ownerId + "&" + playerId + "type" + type + coins);
            if (!com.j.joker.utils.TxSync.constantTimeEqualsIgnoreCase(md5, sign)) {
                return Constants.Encrypt_Err;
            }

            // 加数据库行锁跨多 API 实例及游戏服串行化俱乐部奖池与积分操作，杜绝锁先于事务提交释放导致超发
            TGroupPlayer clubInfo = groupPlayerMapper.lockClub(groupId);
            if (StringUtil.isEmpty(clubInfo)) {
                return Constants.Limit_Err;
            }

            TPlayerGroup ownerInfo = playerGroupMapper.selectByPlayerIdAndGroupId(ownerId, groupId);
            TPlayerGroup playerInfo = playerGroupMapper.selectByPlayerIdAndGroupId(playerId, groupId);
            if (StringUtil.isEmpty(ownerInfo) || StringUtil.isEmpty(playerInfo)) {
                return Constants.TUSER_No_Exist;
            }

            String config = clubInfo.getConfig();
            JSONObject clubConfig = StringUtil.isEmpty(config) ? new JSONObject() : JSONObject.parseObject(config);
            if (clubConfig == null) clubConfig = new JSONObject();
            String exchangeStatus = clubConfig.getString(ClubConstant.exchange_status);
            boolean isOwner = Integer.valueOf(PlayerTypeEnum.MASTER).equals(ownerInfo.getPlayerType());
            boolean isManager = groupPlayerCacheController.isManager(cache, groupId, ownerId);

            // 管理员禁止对盟主执行下分，且管理员上下分统一走联盟奖池，禁止把成员积分转入管理员个人账户
            if (isManager && !isOwner && type == Constants.Coins_sub && Integer.valueOf(PlayerTypeEnum.MASTER).equals(playerInfo.getPlayerType())) {
                return Constants.Limit_Err;
            }
            boolean useClubPool = isOwner || isManager;

            boolean inGameOwner = baseCacheController.isInGame(ownerId, cache);
            boolean inGamePlayer = baseCacheController.isInGame(playerId, cache);
            // 任何扣减个人余额的操作（下分被扣方、非奖池上分/转赠的转出方）均严禁在牌局中执行，杜绝局中转空积分逃单
            if ((type == Constants.Coins_sub && (inGameOwner || inGamePlayer))
                    || (type == Constants.Coins_add && !useClubPool && inGameOwner)) {
                return Constants.TUSER_IS_INGAME;
            }

            // 管理员可以直接上下分；合伙人未开启自由互赠时仅可对直属下级上下分
            if (!isManager) {
                if (Integer.valueOf(1).equals(useType)) {
                    if (!Integer.valueOf(PlayerTypeEnum.MASTER).equals(ownerInfo.getPlayerType())
                            && !Integer.valueOf(PlayerTypeEnum.PARTNER).equals(ownerInfo.getPlayerType())) {
                        return Constants.Limit_Err;
                    }
                    if (!isOwner && !ownerId.equals(playerInfo.getUpPlayerId())
                            && (type == Constants.Coins_sub || !"1".equals(exchangeStatus))) {
                        return Constants.TUSER_IS_NO_MYSon;
                    }
                } else {
                    if (!"1".equals(exchangeStatus) || type == Constants.Coins_sub) {
                        return Constants.Forbid_Exchange_Point;
                    }
                }
            } else {
                useType = 1;
            }

            Integer changeType = Integer.valueOf(1).equals(useType) ? ClubConstants.PointChange_add : ClubConstants.PointChange_Give;

            TClucoinsHandleHistory tClucoinsHandleHistory = new TClucoinsHandleHistory();
            tClucoinsHandleHistory.setCoins(coins);
            tClucoinsHandleHistory.setGroupId(groupId);
            tClucoinsHandleHistory.setOwnerId(ownerId);
            tClucoinsHandleHistory.setType(type);
            tClucoinsHandleHistory.setPlayerId(Long.parseLong(String.valueOf(playerId)));
            tClucoinsHandleHistory.setCreateTime(new Date());
            tClucoinsHandleHistory.setNickName(tUser.getNickName());
            tClucoinsHandleHistory.setUseType(useType);

            if (type == Constants.Coins_add) {
                if (useClubPool) {
                    long maxPoint = clubInfo.getMaxPoint() == null ? 0L : clubInfo.getMaxPoint().longValue();
                    long pointPool = clubInfo.getPointPool() == null ? 0L : clubInfo.getPointPool().longValue();
                    long profitCount = clubInfo.getProfitCount() == null ? 0L : clubInfo.getProfitCount().longValue();
                    if ((long) coins > (maxPoint - pointPool - profitCount)) {
                        return Constants.MareThat_maxpoint;
                    }
                    Double aPoint = groupPlayerCacheController.queryClubPoint(groupId, playerId, null);
                    long currentPlayerPts = aPoint == null ? 0L : aPoint.longValue();
                    if (currentPlayerPts + coins > Integer.MAX_VALUE) {
                        return Constants.MareThat_maxpoint;
                    }
                    Integer updatePoolCount = groupPlayerMapper.updateCluPointPool(groupId, coins);
                    if (updatePoolCount == null || updatePoolCount <= 0) {
                        return Constants.MareThat_maxpoint;
                    }
                    clucoinsHandleHistoryMapper.insert(tClucoinsHandleHistory);
                    pointChangeRecordService.addOne(groupId, playerId, changeType, (int) currentPlayerPts, coins, (int) (currentPlayerPts + coins), ownerId, null, null, null, DateUtils.getTodayDate());
                    com.j.joker.utils.TxSync.afterCommit(() -> groupPlayerCacheController.updateClubPoint(groupId, playerId, coins));
                } else {
                    Double ownerPoint = groupPlayerCacheController.queryClubPoint(groupId, ownerId, null);
                    long currentOwnerPts = ownerPoint == null ? 0L : ownerPoint.longValue();
                    if (currentOwnerPts < coins) {
                        return Constants.Point_Nont_Enough;
                    }
                    Double playerPoint = groupPlayerCacheController.queryClubPoint(groupId, playerId, null);
                    long currentPlayerPts = playerPoint == null ? 0L : playerPoint.longValue();
                    if (currentPlayerPts + coins > Integer.MAX_VALUE) {
                        return Constants.MareThat_maxpoint;
                    }
                    clucoinsHandleHistoryMapper.insert(tClucoinsHandleHistory);
                    pointChangeRecordService.addOne(groupId, ownerId, changeType, (int) currentOwnerPts, -coins, (int) (currentOwnerPts - coins), playerId, null, null, null, DateUtils.getTodayDate());
                    pointChangeRecordService.addOne(groupId, playerId, changeType, (int) currentPlayerPts, coins, (int) (currentPlayerPts + coins), ownerId, null, null, null, DateUtils.getTodayDate());
                    if (!groupPlayerCacheController.debitClubPointAtomic(groupId, ownerId, coins)) {
                        throw new InfServerException(Constants.RETURN_CODE_FAIL, "积分不足");
                    }
                    com.j.joker.utils.TxSync.afterRollback(() -> groupPlayerCacheController.updateClubPoint(groupId, ownerId, coins));
                    com.j.joker.utils.TxSync.afterCommit(() -> groupPlayerCacheController.updateClubPoint(groupId, playerId, coins));
                }
                if (Integer.valueOf(1).equals(playerInfo.getIsRobot())) {
                    final Integer robotUid = playerInfo.getPlayerId();
                    com.j.joker.utils.TxSync.afterCommit(() -> {
                        try {
                            GameServerUtil.I2AReleaseRobot(groupId, 0, robotUid, 1);
                        } catch (Exception ignored) {
                        }
                    });
                }
            } else {
                if (useClubPool) {
                    Double playerPoint = groupPlayerCacheController.queryClubPoint(groupId, playerId, null);
                    long currentPlayerPts = playerPoint == null ? 0L : playerPoint.longValue();
                    if (currentPlayerPts < coins) {
                        return Constants.Point_Nont_Enough;
                    }
                    clucoinsHandleHistoryMapper.insert(tClucoinsHandleHistory);
                    pointChangeRecordService.addOne(groupId, playerId, changeType, (int) currentPlayerPts, -coins, (int) (currentPlayerPts - coins), ownerId, null, null, null, DateUtils.getTodayDate());
                    groupPlayerMapper.updateCluPointPool(groupId, -coins);
                    if (!groupPlayerCacheController.debitClubPointAtomic(groupId, playerId, coins)) {
                        throw new InfServerException(Constants.RETURN_CODE_FAIL, "积分不足");
                    }
                    com.j.joker.utils.TxSync.afterRollback(() -> groupPlayerCacheController.updateClubPoint(groupId, playerId, coins));
                } else {
                    Double playerPoint = groupPlayerCacheController.queryClubPoint(groupId, playerId, null);
                    long currentPlayerPts = playerPoint == null ? 0L : playerPoint.longValue();
                    if (currentPlayerPts < coins) {
                        return Constants.Point_Nont_Enough;
                    }
                    Double ownerPoint = groupPlayerCacheController.queryClubPoint(groupId, ownerId, null);
                    long currentOwnerPts = ownerPoint == null ? 0L : ownerPoint.longValue();
                    if (currentOwnerPts + coins > Integer.MAX_VALUE) {
                        return Constants.MareThat_maxpoint;
                    }
                    clucoinsHandleHistoryMapper.insert(tClucoinsHandleHistory);
                    pointChangeRecordService.addOne(groupId, ownerId, changeType, (int) currentOwnerPts, coins, (int) (currentOwnerPts + coins), playerId, null, null, null, DateUtils.getTodayDate());
                    pointChangeRecordService.addOne(groupId, playerId, changeType, (int) currentPlayerPts, -coins, (int) (currentPlayerPts - coins), ownerId, null, null, null, DateUtils.getTodayDate());
                    if (!groupPlayerCacheController.debitClubPointAtomic(groupId, playerId, coins)) {
                        throw new InfServerException(Constants.RETURN_CODE_FAIL, "积分不足");
                    }
                    com.j.joker.utils.TxSync.afterRollback(() -> groupPlayerCacheController.updateClubPoint(groupId, playerId, coins));
                    com.j.joker.utils.TxSync.afterCommit(() -> groupPlayerCacheController.updateClubPoint(groupId, ownerId, coins));
                }
            }

            final int notifyDelta = (type == Constants.Coins_sub) ? -coins : coins;
            com.j.joker.utils.TxSync.afterCommit(() -> {
                ICache postCache = null;
                try {
                    postCache = CacheManager.getCache();
                    JSONObject jo = new JSONObject();
                    jo.put("groupId", groupId);
                    jo.put("coins", notifyDelta);
                    jo.put("type", "updatePoint");
                    jo.put("handNickName", baseCacheController.queryUserNickName(postCache, ownerId));
                    jo.put("handUid", ownerId);
                    GameServerUtil.notice2HallPublice(Long.parseLong(String.valueOf(playerId)), jo);
                } catch (Exception ignored) {
                } finally {
                    if (postCache != null) CacheManager.releaseCache(postCache);
                }
            });

            return Constants.handle_Success;
        } catch (InfServerException insufficient) {
            if (org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()) {
                org.springframework.transaction.interceptor.TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
            }
            return Constants.Point_Nont_Enough;
        } catch (Exception e) {
            log.error("积分操作" + e.getMessage());
            if (org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()) {
                org.springframework.transaction.interceptor.TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
            }
            return Constants.System_Err;
        } finally {
            if (null != cache) {
                CacheManager.releaseCache(cache);
            }
        }
    }

    public Map<String, Object> selectCluHistory(Integer groupId, String startTime, String endTime, Integer pageSize, Integer currentPage, Integer actorUid, Integer playerId) {

        int safePage = currentPage == null ? 1 : Math.clamp(currentPage, 1, 100_000);
        int safeSize = pageSize == null || pageSize < 1 ? 30 : Math.min(pageSize, 100);
        Integer beginRowIndex = (safePage - 1) * safeSize;

        TPlayerGroup caller = requireClubMember(groupId, actorUid);
        TGroupPlayer tgp = groupPlayerMapper.findById(groupId);
        if (StringUtil.isEmpty(tgp)) {
            return null;
        }

        boolean isManager = false;
        ICache cache = null;
        try {
            cache = CacheManager.getCache();
            isManager = groupPlayerCacheController.isManager(cache, groupId, actorUid);
        } finally {
            CacheManager.releaseCache(cache);
        }
        // 仅盟主与副盟主可查全群或指定成员流水；其他成员仅允许查询本人流水
        if (!java.util.Objects.equals(actorUid, tgp.getOwerId())
                && caller.getPlayerType() != PlayerTypeEnum.MASTER
                && !isManager) {
            playerId = actorUid;
        }

        List<TClucoinsHandleHistory> list = clucoinsHandleHistoryMapper.selectList(groupId, startTime, endTime, beginRowIndex, safeSize, null, playerId);
        Integer count = clucoinsHandleHistoryMapper.selectListCount(groupId, startTime, endTime, null, playerId);

        Map<String, Object> result = new HashMap<String, Object>();
        result.put("list", list);
        result.put("listCount", count);

        return result;
    }

    public TGroupPlayer getGroupInfo(Integer groupId) {
        return groupPlayerMapper.findById(groupId);
    }

    public TGroupPlayer getGroupInfo(Integer groupId, Integer actorUid) {
        requireClubMember(groupId, actorUid);
        return groupPlayerMapper.findById(groupId);
    }

    public void updatCluConfigCostPattern(Integer groupId, Integer ownerId, Integer cost_pattern, Double commission, Integer cost_user_type, Double costLimit, Integer strengthLimit) throws Exception {
        ICache cache = null;

        try {
            cache = CacheManager.getCache();
            if (groupId == null || ownerId == null || cost_pattern == null || commission == null
                    || !Double.isFinite(commission) || cost_user_type == null) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "抽成配置参数不完整或格式无效！！");
            }
            if ((costLimit != null && (!Double.isFinite(costLimit) || costLimit < 0))
                    || (strengthLimit != null && strengthLimit < 0)) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "起抽线与比赛分下限不能为负数！！");
            }
            TGroupPlayer tGroupPlayer = groupPlayerMapper.findById(groupId);
            if (tGroupPlayer == null || !Objects.equals(tGroupPlayer.getOwerId(), ownerId)) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "您不是群主,无权更改配置!!");
            }

            if (cost_pattern != Constants.Cost_Pattern_Com && cost_pattern != Constants.Cost_Pattern_guding) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "请设置有效的抽成类型！！");
            }

            if (cost_pattern == Constants.Cost_Pattern_Com && (commission < 0 || commission > 100)) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "请输入有效的抽成比例（0-100）！！");
            }

            if (cost_pattern == Constants.Cost_Pattern_guding && commission < 0) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "请输入有效的抽成数量！！");
            }

            if (cost_user_type != Constants.cost_user_type_dayingjia && cost_user_type != Constants.cost_user_type_yingjia) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "请设置有效的抽水群体类型！！");
            }

            groupPlayerMapper.updateComConfig(groupId, cost_pattern, commission, cost_user_type, costLimit, strengthLimit);

            cache.del(Constants.Group_Commission + groupId);
            cache.hdel(Constants.Min_Join_FreeGame_Coins, String.valueOf (groupId));

        } finally {
            if (null != cache) {
                CacheManager.releaseCache(cache);
            }
        }

    }

    public void updatCluConfigMinCoins(Integer groupId, Integer ownerId, Integer coins) throws Exception {

        ICache cache = null;

        try {
            if (coins == null || coins < 0) {
                throw new InfServerException(Constants.RETURN_CODE_PARAM_ERROR, "入桌最低积分不能为负数!!");
            }
            cache = CacheManager.getCache();
            TGroupPlayer tGroupPlayer = groupPlayerMapper.findById(groupId);
            if (tGroupPlayer == null) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "联盟不存在!!");
            }
            if (!Objects.equals(tGroupPlayer.getOwerId(), ownerId)) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "您不是群主,无权更改配置!!");
            }


            groupPlayerMapper.updatePlayCoins(groupId, coins);
            if (cache != null) {
                cache.hdel(Constants.Min_Join_FreeGame_Coins, String.valueOf (groupId));
            }

        } finally {
            if (null != cache) {
                CacheManager.releaseCache(cache);
            }
        }

    }

    public void updatCostUserType(Integer groupId, Integer ownerId, Integer costUserType) throws Exception {

        ICache cache = null;

        try {
            cache = CacheManager.getCache();
            TGroupPlayer tGroupPlayer = groupPlayerMapper.findById(groupId);
            if (tGroupPlayer == null) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "联盟不存在!!");
            }
            if (!Objects.equals(tGroupPlayer.getOwerId(), ownerId)) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "您不是群主,无权更改配置!!");
            }


            groupPlayerMapper.updatCostUserType(groupId, costUserType);
            if (cache != null) {
                cache.hdel(Constants.Cost_user_type, String.valueOf (groupId));
            }

        } catch (Exception e) {
            throw e;
        } finally {
            if (null != cache) {
                CacheManager.releaseCache(cache);
            }
        }

    }

    public void setCost(Integer groupId, Integer playerId, Integer costPattern, Double commission, Integer costUserType) throws Exception {
        // 只有群主或管理员才能设置抽水
        Integer playerType = playerGroupMapper.getPlayTypeByGroupIdAndPlayerId(groupId, playerId);
        if (playerType == null) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "操作错误：玩家没有权限设置联盟抽水!!");
        } else if (playerType != 0 && playerId != 1) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "玩家没有权限设置联盟抽水!!");
        }
        groupPlayerMapper.setCost(groupId, playerId, costPattern, commission, costUserType);
    }

    public JSONObject selectCluConfigCostPattern(Integer groupId) {
        return selectCluConfigCostPattern(groupId, null);
    }

    public JSONObject selectCluConfigCostPattern(Integer groupId, Integer actorUid) {
        if (actorUid != null) {
            requireClubMember(groupId, actorUid);
        }
        TGroupPlayer tGroupPlayer = groupPlayerMapper.findById(groupId);
        if (tGroupPlayer == null) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "没有找到这个群！");
        }
        JSONObject jsonObject = new JSONObject();
        jsonObject.put("groupId", tGroupPlayer.getGroupId());
        jsonObject.put("ownerId", tGroupPlayer.getOwerId());
        jsonObject.put("cost_pattern", tGroupPlayer.getCostPattern());
        jsonObject.put("cost_user_type", tGroupPlayer.getCostUserType());
        jsonObject.put("commission", tGroupPlayer.getCommission());
        jsonObject.put("costLimit", tGroupPlayer.getCostLimit());
        jsonObject.put("strengthLimit", tGroupPlayer.getStrengthLimit());
        jsonObject.put("updateCostCount", tGroupPlayer.getUpdateCostCount());
        return jsonObject;
    }

    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public void savePoint2Repository(Integer groupId, Integer playerId, Integer savePoint) throws Exception {

        ICache cache = null;
        try {
            if (savePoint == null || savePoint <= 0) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "请输入有效的数字...");
            }
            cache = CacheManager.getCache();
            boolean inGame = baseCacheController.isInGame(playerId, cache);
            if (inGame) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "请退出游戏后再操作...");
            }
            if (groupPlayerMapper.lockClub(groupId) == null) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "联盟数据异常...");
            }
            TPlayerGroup tpg = playerGroupMapper.selectByPlayerIdAndGroupId(playerId, groupId);
            if (StringUtil.isEmpty(tpg)) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "联盟数据异常...");
            }
            if (Integer.valueOf(PlayerTypeEnum.MASTER).equals(tpg.getPlayerType())) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "群主不允许积分存入保险箱...");
            }

            Double playerPoint = groupPlayerCacheController.queryClubPoint(groupId, playerId, null);
            long currentPts = playerPoint == null ? 0L : playerPoint.longValue();
            if (savePoint > currentPts) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "积分不足");
            }
            int repoBefore = tpg.getRepositoryPoint() == null ? 0 : tpg.getRepositoryPoint();
            if ((long) repoBefore + savePoint > Integer.MAX_VALUE) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "保险箱积分超出上限...");
            }
            int updateCount = playerGroupMapper.updatePoint2Repository(groupId, playerId, savePoint);
            if (updateCount <= 0) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "请刷新后重试...");
            }
            pointChangeRecordService.addOne(groupId, playerId, ClubConstants.PointChange_repository, (int) currentPts, -savePoint, (int) (currentPts - savePoint), playerId, null, null, null, DateUtils.getTodayDate());
            Integer poolUpdated = groupPlayerMapper.updateCluProfitCount(groupId, savePoint, 0, -savePoint);
            if (poolUpdated == null || poolUpdated <= 0) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "联盟数据异常...");
            }
            cluRepositoryHandleHistoryService.addOne(playerId, groupId, 1, savePoint);
            if (!groupPlayerCacheController.debitClubPointAtomic(groupId, playerId, savePoint)) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "积分不足");
            }
            com.j.joker.utils.TxSync.afterRollback(() -> groupPlayerCacheController.updateClubPoint(groupId, playerId, savePoint));

        } catch (Exception e) {
            throw e;
        } finally {
            if (cache != null) CacheManager.releaseCache(cache);
        }

    }

    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public void heHuoRenTixian(Integer groupId, Integer playerId, Integer tixianCount) throws Exception {

        try {
            if (tixianCount == null || tixianCount <= 0) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "请输入有效的领取数额...");
            }
            if (groupPlayerMapper.lockClub(groupId) == null) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "联盟数据异常...");
            }
            TPlayerGroup tpg = playerGroupMapper.selectByPlayerIdAndGroupId(playerId, groupId);
            if (StringUtil.isEmpty(tpg)) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "联盟数据异常...");
            }

            if (Integer.valueOf(PlayerTypeEnum.MASTER).equals(tpg.getPlayerType())) {
                Integer updated = groupPlayerMapper.updateCluProfitCount(groupId, -tixianCount, -tixianCount, 0);
                if (updated == null || updated <= 0) {
                    throw new InfServerException(Constants.RETURN_CODE_FAIL, "积分不足以本次提取...");
                }
                // 同步扣减盟主在 t_player_group 的镜像保险箱余额（下限归零），与 ClubManagementController 保持一致
                int currentOwnerRepo = tpg.getRepositoryPoint() == null ? 0 : tpg.getRepositoryPoint();
                playerGroupMapper.updateRepositoryPoint(groupId, playerId, Math.max(0, currentOwnerRepo - tixianCount));
                cluRepositoryHandleHistoryService.addOne(playerId, groupId, 0, tixianCount);
            } else {
                int subPoint = tpg.getRepositoryPoint() == null ? 0 : tpg.getRepositoryPoint();
                if (tixianCount > subPoint) {
                    throw new InfServerException(Constants.RETURN_CODE_FAIL, "积分不足以本次提取...");
                }
                Double playerPoint = groupPlayerCacheController.queryClubPoint(groupId, playerId, null);
                long currentPts = playerPoint == null ? 0L : playerPoint.longValue();
                if (currentPts + tixianCount > Integer.MAX_VALUE) {
                    throw new InfServerException(Constants.RETURN_CODE_FAIL, "积分余额超出上限...");
                }

                int updateCount = playerGroupMapper.updateTixianCount(groupId, playerId, tixianCount);
                if (updateCount <= 0) {
                    throw new InfServerException(Constants.RETURN_CODE_FAIL, "领取失败，请稍后再试...");
                }
                pointChangeRecordService.addOne(groupId, playerId, ClubConstants.PointChange_repository, (int) currentPts, tixianCount, (int) (currentPts + tixianCount), playerId, null, null, null, DateUtils.getTodayDate());
                Integer poolUpdated = groupPlayerMapper.updateCluProfitCount(groupId, -tixianCount, 0, tixianCount);
                if (poolUpdated == null || poolUpdated <= 0) {
                    throw new InfServerException(Constants.RETURN_CODE_FAIL, "联盟数据异常...");
                }
                cluRepositoryHandleHistoryService.addOne(playerId, groupId, 0, tixianCount);
                // 仅在数据库事务提交后才增加 Redis 余额，杜绝提交失败回滚导致凭空铸币
                com.j.joker.utils.TxSync.afterCommit(() -> groupPlayerCacheController.updateClubPoint(groupId, playerId, tixianCount));
            }
        } catch (Exception e) {
            throw e;
        }
    }

    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public void baiRenPoolTixian(Integer groupId, Integer playerId, Integer tixianCount) throws Exception {

        try {
            if (tixianCount == null || tixianCount <= 0) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "请输入有效的领取数额...");
            }
            if (groupPlayerMapper.lockClub(groupId) == null) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "联盟数据异常...");
            }
            TPlayerGroup tpg = playerGroupMapper.selectByPlayerIdAndGroupId(playerId, groupId);
            if (StringUtil.isEmpty(tpg)) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "联盟数据异常...");
            }
            if (!Integer.valueOf(PlayerTypeEnum.MASTER).equals(tpg.getPlayerType())) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "只允许盟主操作...");
            }

            groupPlayerMapper.updateCluPointPool(groupId, -tixianCount);
            cluRepositoryHandleHistoryService.addOne(playerId, groupId, 2, tixianCount);
            if (!groupPlayerCacheController.debitClubBaiRenPoolAtomic(groupId, tixianCount)) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "池子不足以本次提取...");
            }
            com.j.joker.utils.TxSync.afterRollback(() -> groupPlayerCacheController.hinClubBaiRenPool(groupId, -Long.valueOf(tixianCount)));
        } catch (Exception e) {
            throw e;
        }
    }

    public Map<String, Object> gotoClub(Integer groupId, Integer uid, Integer gameType) throws Exception {

        ICache cache = null;
        try {
            Map<String, Object> result = new HashMap<String, Object>();
            cache = CacheManager.getCache();

            TPlayerGroup tPlayerGroup = playerGroupMapper.selectByPlayerIdAndGroupId(uid, groupId);
            if (StringUtil.isEmpty(tPlayerGroup)) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "俱乐部不存在...");
            }

            result.put("point", groupPlayerCacheController.queryClubPoint(groupId, uid, null));

            result.put("gameConfigs", playerGroupService.selectGameConfig(groupId, uid, null, null, gameType));

            result.put("notice", groupNoticeService.getNotice(groupId, uid));

            result.put("gameLimits", RedisUtil3.getRu().smembers(CLUB_NEED_GAME_LIST_ + groupId));

            return result;
        } catch (Exception e) {
            throw e;
        } finally {
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }

    }

    public Map<String, Object> repositoryHandleHistory(Integer groupId, Integer playerId, Integer pageSize, Integer currentPage, String type) throws Exception {

        ICache cache = null;
        try {

            cache = CacheManager.getCache();
            TPlayerGroup tPlayerGroup = playerGroupMapper.selectByPlayerIdAndGroupId(playerId, groupId);
            if (StringUtil.isEmpty(tPlayerGroup)) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "联盟用户信息异常");
            }

            int safePage = currentPage == null ? 1 : Math.clamp(currentPage, 1, 100_000);
            int safeSize = pageSize == null ? 30 : Math.clamp(pageSize, 1, 100);
            int startIndex = (safePage - 1) * safeSize;
            List<TCluRepositoryHandleHistory> list = cluRepositoryHandleHistoryService.selectMyHistory(playerId, groupId, type, startIndex, safeSize);
            Integer listCount = cluRepositoryHandleHistoryService.selectMyHistoryCount(playerId, groupId, type);

            Map<String, Object> result = new HashMap<String, Object>();
            result.put("list", list);
            result.put("listCount", listCount);
            result.put("xiaohaoToday", tPlayerGroup.getXiaohaoToday());
            result.put("xiaohaoYesterday", tPlayerGroup.getXiaohaoYesterday());
            result.put("repositoryPoint", tPlayerGroup.getRepositoryPoint());
            result.put("bonus", tPlayerGroup.getBonus());
            if (tPlayerGroup.getPlayerType() == PlayerTypeEnum.MASTER) {
                TGroupPlayer groupPlayer = groupPlayerMapper.findById(groupId);
                if (StringUtil.isEmpty(groupPlayer)) {
                    throw new InfServerException(Constants.RETURN_CODE_FAIL, "联盟信息异常");
                }
                result.put("maxPoint", groupPlayer.getMaxPoint());
                result.put("pointPool", groupPlayer.getPointPool());
                result.put("profitOwnerPoint", groupPlayer.getProfitClubCount());
                result.put("profitPoint", groupPlayer.getProfitCount());
                result.put("ClubBaiRenPool", groupPlayerCacheController.getClubBaiRenPool(groupId, cache));
            }

            return result;

        } catch (Exception e) {
            throw e;
        } finally {
            CacheManager.releaseCache(cache);
        }


    }

    public Map<String, Object> selectMyXiaohaoList(Integer groupId, Integer xyUid, Integer searchUid, Integer currentPage, Integer pageSize, String startTime, String endTime) throws Exception {

        ICache cache = null;
        try {
            cache = CacheManager.getCache();
            Map<String, Object> result = new HashMap<String, Object>();

            List<TGroupXiaohaoHistory> list = xiaoHaoHistoryService.getXiaohaoList(groupId, xyUid, startTime, endTime, currentPage, pageSize, searchUid);
            Integer count = xiaoHaoHistoryService.getXiaohaoListLen(groupId, xyUid, startTime, endTime, searchUid);
//        Integer profitCount = xiaoHaoHistoryService.getXiaoHaoCount(groupId, xyUid, startTime, endTime, searchUid);
            for (TGroupXiaohaoHistory history : list) {
                String urlPhone = baseCacheController.queryUserPhoto(cache, history.getPlayerId());
                String nickName = baseCacheController.queryUserNickName(cache, history.getPlayerId());
                history.setSmallPhoto(urlPhone);
                history.setNickName(nickName);
            }

            result.put("list", list);
            result.put("listCount", count);
//        result.put("profitCount", profitCount);
            return result;
        }catch (Exception e ) {
            throw e;
        }finally {
            CacheManager.releaseCache(cache);
        }

    }

    public Map<String, Object> selectPointChangeHistory(Integer groupId, Integer xyUid, String type, String startTime, String endTime, Integer pageSize, Integer currentPage, Integer searchId) {
        TPlayerGroup caller = playerGroupMapper.selectByPlayerIdAndGroupId(xyUid, groupId);
        if (caller == null) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "您不是该联盟成员");
        }
        Integer targetUid = xyUid;
        if (!StringUtil.isEmpty(searchId) && !searchId.equals(xyUid)) {
            boolean canInspect = caller.getPlayerType() == PlayerTypeEnum.MASTER;
            if (!canInspect) {
                ICache cache = null;
                try {
                    cache = CacheManager.getCache();
                    canInspect = groupPlayerCacheController.isManager(cache, groupId, xyUid);
                } finally {
                    CacheManager.releaseCache(cache);
                }
            }
            if (!canInspect && caller.getPlayerType() == PlayerTypeEnum.PARTNER) {
                TPlayerGroup target = playerGroupMapper.selectByPlayerIdAndGroupId(searchId, groupId);
                canInspect = target != null && xyUid.equals(target.getUpPlayerId());
            }
            if (!canInspect) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "无权查看其他成员的积分流水");
            }
            targetUid = searchId;
        }

        return pointChangeRecordService.selectChangeRecord(groupId, targetUid, type, currentPage, pageSize);

    }

    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public void setClubManagerByOwner(Integer xyUid, Integer playerId, Integer groupId, Integer status) throws Exception {
        if (xyUid == null || playerId == null || groupId == null || status == null) {
            throw new InfServerException(Constants.RETURN_CODE_PARAM_ERROR, "参数无效");
        }
        if (Objects.equals(xyUid, playerId)) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "不可将自己设为管理员...");
        }

        TGroupPlayer tGroupPlayer = groupPlayerMapper.lockClub(groupId);
        if (StringUtil.isEmpty(tGroupPlayer) || !Objects.equals(tGroupPlayer.getOwerId(), xyUid)) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "您不是群主,无法设置管理员...");
        }

        TPlayerGroup targetMember = playerGroupMapper.selectByPlayerIdAndGroupId(playerId, groupId);
        if (StringUtil.isEmpty(targetMember)) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "该成员不在当前俱乐部内");
        }
        final boolean grant = Integer.valueOf(1).equals(status);
        if (grant) {
            if (targetMember.getPlayerType() == null || Integer.valueOf(PlayerTypeEnum.MEMBER).equals(targetMember.getPlayerType())) {
                targetMember.setPlayerType(PlayerTypeEnum.MANAGER);
                playerGroupMapper.update(targetMember, false);
            }
        } else {
            if (Integer.valueOf(PlayerTypeEnum.MANAGER).equals(targetMember.getPlayerType())) {
                targetMember.setPlayerType(PlayerTypeEnum.MEMBER);
                playerGroupMapper.update(targetMember, false);
            }
        }

        com.j.joker.utils.TxSync.afterCommit(() -> {
            ICache postCache = null;
            try {
                postCache = CacheManager.getCache();
                if (grant) {
                    groupPlayerCacheController.setManager(postCache, groupId, playerId);
                } else {
                    groupPlayerCacheController.removeManager(postCache, groupId, playerId);
                }
                groupPlayerCacheController.removeRoleType(postCache, groupId, playerId);
                try {
                    JSONObject jo = new JSONObject();
                    jo.put("groupId", groupId);
                    jo.put("status", status);
                    jo.put("type", "setManager");
                    GameServerUtil.notice2HallPublice(playerId.longValue(), jo);
                } catch (Exception ignored) {
                }
            } catch (Exception ignored) {
            } finally {
                if (postCache != null) CacheManager.releaseCache(postCache);
            }
        });
    }

    public void opeSetClubGameLimit(Integer groupId, Integer xyUid, String gameLimits) throws Exception{

        ICache cache = null;
        try {
            cache = CacheManager.getCache();

            TGroupPlayer tGroupPlayer = groupPlayerMapper.findById(groupId);

            if (StringUtil.isEmpty(tGroupPlayer) || !tGroupPlayer.getOwerId().equals(xyUid)) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "您不是群主,无法设置...");
            }

            RedisUtil3 ru = RedisUtil3.getRu();
            if (!StringUtil.isEmpty(gameLimits )) {
                ru.del(CLUB_NEED_GAME_LIST_ + groupId);
                String[] lists = gameLimits.split("-");
                if (lists.length > 0) {
                    for (String level : lists) {
                        ru.sadd(CLUB_NEED_GAME_LIST_ + groupId, level);
                    }
                }
            }

            // 通知玩家
            JSONObject jo = new JSONObject();
            jo.put("groupId", groupId);
            jo.put("type", "gameLimits");
            jo.put("data", gameLimits);

            GameServerUtil.notice2HallPubliceAllMember(groupId, jo);

        } catch (Exception e) {
            throw e;
        } finally {
            CacheManager.releaseCache(cache);
        }

    }

    public Object getClubUserInfo(Integer groupId, Integer xyUid, Integer searchId) throws Exception {
        requireClubMember(groupId, xyUid);
        ICache cache = null;
        try {
            cache = CacheManager.getCache();

            TPlayerGroup newPlayer = playerGroupMapper.selectByPlayerIdAndGroupId(searchId, groupId);
            if (newPlayer != null) {
                String nickName = baseCacheController.queryUserNickName(cache, searchId);
                String photo = baseCacheController.queryUserPhoto(cache, searchId);

                Map result = new HashMap<String, Object>();
                result.put("uid", searchId);
                result.put("nickName", nickName);
                result.put("smallIcon", photo);

                return result;
            }

            throw new InfServerException(Constants.RETURN_CODE_FAIL,"玩家不存在...");

        } catch (Exception e) {
            throw e;
        } finally {
            CacheManager.releaseCache(cache);
        }

    }

    public Object queryJoinGameLimit(Integer groupId, Integer xyUid) throws Exception{
        requireClubMember(groupId, xyUid);
        ICache cache = null;
        try {
            cache = CacheManager.getCache();

            JSONObject result = new JSONObject();

            RedisUtil3 ru = RedisUtil3.getRu();
            Map<String, String> all = ru.hgetall(ClubConstant.CLUB_JOIN_TOGETHER_LIMIT_ + groupId);
            if (null != all && all.size() > 0 ) {
                for (Map.Entry<String, String> entry : all.entrySet()) {
                    String mapKey = entry.getKey();
                    String mapValue = entry.getValue();

                    if (!StringUtil.isEmpty(mapValue) ) {
                        String[] list = mapValue.split("-");
                        JSONArray players = new JSONArray();
                        for (String str : list) {
                            JSONObject json = new JSONObject();
                            int uid = Integer.parseInt(str);
                            json.put("smallIcon", baseCacheController.queryUserPhoto(cache, uid));
                            json.put("nickName", baseCacheController.queryUserNickName(cache, uid));
                            json.put("uid", uid);
                            players.add(json);
                        }
                        result.put(mapKey ,players);
                    }
                }
            }

            return result;
        } catch (Exception e) {
            throw e;
        } finally {
            CacheManager.releaseCache(cache);
        }

    }

    public void addJoinGameLimit(Integer groupId, Integer xyUid, String addUser, String key) throws Exception{

        ICache cache = null;
        try {
            cache = CacheManager.getCache();
            if (StringUtil.isEmpty(addUser)) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "至少需要两个玩家...");
            }
            Set<String> distinct = new LinkedHashSet<>();
            for (String raw : addUser.split("-")) {
                String trimmed = raw == null ? "" : raw.trim();
                if (!trimmed.isEmpty()) {
                    int memberUid;
                    try {
                        memberUid = Integer.parseInt(trimmed);
                    } catch (NumberFormatException ex) {
                        throw new InfServerException(Constants.RETURN_CODE_FAIL, "玩家ID格式无效...");
                    }
                    if (playerGroupMapper.selectByPlayerIdAndGroupId(memberUid, groupId) == null) {
                        throw new InfServerException(Constants.RETURN_CODE_FAIL, "玩家 " + memberUid + " 不在当前联盟中...");
                    }
                    distinct.add(Integer.toString(memberUid));
                }
            }
            if (distinct.size() < 2) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "至少需要两个玩家...");
            }
            if (distinct.size() > 20) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "单组同桌限制最多 20 名玩家...");
            }
            String[] users = distinct.toArray(String[]::new);
            String normalizedAddUser = String.join("-", users);

            Integer playerType = playerGroupMapper.getPlayTypeByGroupIdAndPlayerId(groupId, xyUid);
            boolean authorized = Objects.equals(playerType, PlayerTypeEnum.MASTER)
                    || Objects.equals(playerType, PlayerTypeEnum.MANAGER)
                    || (cache != null && groupPlayerCacheController.isManager(cache, groupId, xyUid));
            if (!authorized) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "没有权限管理同桌限制...");
            }

            RedisUtil3 ru = RedisUtil3.getRu();
            String hashKey = ClubConstant.CLUB_JOIN_TOGETHER_LIMIT_ + groupId;
            String oldM = StringUtil.isEmpty(key) ? null : ru.hget(hashKey, key);
            String fieldKey = StringUtil.isEmpty(key) ? String.valueOf(System.currentTimeMillis()) : key;
            ru.hset(hashKey, fieldKey, normalizedAddUser);

            // 按全量同桌限制规则重建受影响玩家的互斥集合，避免删除/修改重叠组时误伤其他生效规则
            java.util.Set<String> affected = new java.util.LinkedHashSet<>(java.util.Arrays.asList(users));
            if (!StringUtil.isEmpty(oldM)) {
                for (String u : oldM.split("-")) {
                    if (!StringUtil.isEmpty(u)) affected.add(u);
                }
            }
            rebuildJoinGameLimitSets(ru, groupId, affected);

        } catch (Exception e) {
            throw e;
        } finally {
            CacheManager.releaseCache(cache);
        }

    }

    public void delJoinGameLimit(Integer groupId, Integer xyUid, String key) throws Exception{
        ICache cache = null;
        try {
            cache = CacheManager.getCache();
            Integer playerType = playerGroupMapper.getPlayTypeByGroupIdAndPlayerId(groupId, xyUid);
            boolean authorized = Objects.equals(playerType, PlayerTypeEnum.MASTER)
                    || Objects.equals(playerType, PlayerTypeEnum.MANAGER)
                    || (cache != null && groupPlayerCacheController.isManager(cache, groupId, xyUid));
            if (!authorized) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "没有权限管理同桌限制...");
            }
            RedisUtil3 ru = RedisUtil3.getRu();
            String hashKey = ClubConstant.CLUB_JOIN_TOGETHER_LIMIT_ + groupId;
            String oldM = ru.hget(hashKey, key);
            if (!StringUtil.isEmpty(oldM)) {
                ru.hdel(hashKey, key);
                java.util.Set<String> affected = new java.util.LinkedHashSet<>();
                for (String u : oldM.split("-")) {
                    if (!StringUtil.isEmpty(u)) affected.add(u);
                }
                rebuildJoinGameLimitSets(ru, groupId, affected);
            }
        } catch (Exception e) {
            throw e;
        } finally {
            CacheManager.releaseCache(cache);
        }
    }

    private void rebuildJoinGameLimitSets(RedisUtil3 ru, Integer groupId, java.util.Set<String> affectedUsers) {
        if (affectedUsers == null || affectedUsers.isEmpty()) return;
        Map<String, String> allRules = ru.hgetall(ClubConstant.CLUB_JOIN_TOGETHER_LIMIT_ + groupId);
        Map<String, java.util.Set<String>> expected = new HashMap<>();
        for (String u : affectedUsers) {
            expected.put(u, new java.util.LinkedHashSet<>());
        }
        if (allRules != null) {
            for (String rule : allRules.values()) {
                if (StringUtil.isEmpty(rule)) continue;
                String[] parts = rule.split("-");
                for (String a : parts) {
                    java.util.Set<String> peers = expected.get(a);
                    if (peers == null) continue;
                    for (String b : parts) {
                        if (!StringUtil.isEmpty(b) && !a.equals(b)) {
                            peers.add(b);
                        }
                    }
                }
            }
        }
        for (Map.Entry<String, java.util.Set<String>> entry : expected.entrySet()) {
            String userSetKey = ClubConstant.CLUB_USER_JOIN_TOGETHER_LIMIT_ + groupId + "_" + entry.getKey();
            ru.del(userSetKey);
            for (String peer : entry.getValue()) {
                ru.sadd(userSetKey, peer);
            }
        }
    }

    public void updateClubThresholdValue(Integer xyUid, Integer groupId, Integer hehuorenId, Integer thresholdValue) throws Exception {
        ICache cache = null;
        try {
            cache = CacheManager.getCache();

            TPlayerGroup tpg = playerGroupMapper.selectByPlayerIdAndGroupId(hehuorenId, groupId);
            if (StringUtil.isEmpty(tpg) || !Integer.valueOf(PlayerTypeEnum.PARTNER).equals(tpg.getPlayerType())) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "联盟用户信息异常...");
            }

            if (!Objects.equals(tpg.getUpPlayerId(), xyUid)) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "不是你的下级,不允许设置...");
            }

            if (thresholdValue == null || thresholdValue < 0) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "阀值不允许小于0...");
            }


            RedisUtil3 ru = RedisUtil3.getRu();
            ru.hset(ClubConstant.CLUB_PARTNER_THRESHOLD_VALUE_ + groupId, hehuorenId+"", thresholdValue+"");

        } catch (Exception e) {
            throw e;
        } finally {
            CacheManager.releaseCache(cache);
        }
    }

}
