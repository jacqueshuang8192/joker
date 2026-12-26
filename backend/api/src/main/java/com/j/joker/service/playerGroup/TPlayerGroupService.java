package com.j.joker.service.playerGroup;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.j.joker.core.beanUtil.MapUtils;
import com.j.joker.core.util.ConfigUtil;
import com.j.joker.core.util.RedisUtil;
import com.j.joker.core.util.StringUtil;
import com.j.joker.cache.CacheManager;
import com.j.joker.cache.ICache;
import com.j.joker.cache.controller.BaseCacheController;
import com.j.joker.cache.controller.GroupPlayerCacheController;
import com.j.joker.constants.ClubConstants;
import com.j.joker.constants.Constants;
import com.j.joker.enums.PlayerTypeEnum;
import com.j.joker.mapper.TGameMapper;
import com.j.joker.mapper.TGroupPlayerMapper;
import com.j.joker.mapper.TPlayerGroupMapper;
import com.j.joker.model.*;
import com.j.joker.utils.GameServerUtil;
import com.j.joker.utils.InfServerException;
import com.j.joker.utils.QrCodeUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.DataInputStream;
import java.io.InputStream;
import java.net.URL;
import java.util.*;

/**
 * Create by Mars on 2019/5/27 20:53
 */
@Service
public class TPlayerGroupService {

    @Autowired
    private TPlayerGroupMapper playerGroupMapper;
    @Autowired
    private TGroupPlayerMapper groupPlayerMapper;
    @Autowired
    private GroupPlayerCacheController groupPlayerCacheController;
    @Autowired
    private TGroupGameconfigService gameconfigService;
    @Autowired
    private BaseCacheController baseCacheController;
    @Autowired
    private TGameMapper gameMapper;

    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public void addPlayerGroup(Integer playerId1, Integer playerId2, Integer groupId, Double bonus) throws InfServerException, Exception {

        ICache cache = null;
        try {
            cache = CacheManager.getCache();
            if (bonus == null || !Double.isFinite(bonus) || bonus < 0d || bonus > 100d) {
                throw new InfServerException(Constants.RETURN_CODE_PARAM_ERROR, "分红比例必须在0%~100%之间!!");
            }
            // 判断邀请人是不是群主或合伙人，加俱乐部行锁串行化成员职务变更
            TGroupPlayer groupPlayer = groupPlayerMapper.lockClub(groupId);
            if (groupPlayer == null) {
                throw new InfServerException(Constants.RETURN_CODE_PARAM_ERROR, "联盟不存在!!");
            }
            Integer owerId = groupPlayer.getOwerId();
            TPlayerGroup callerGroup = playerId1 == null ? null : playerGroupMapper.selectByPlayerIdAndGroupId(playerId1, groupId);
            Integer p1PlayerType = callerGroup == null ? null : callerGroup.getPlayerType();
            if (!Objects.equals(p1PlayerType, PlayerTypeEnum.MASTER)
                    && !Objects.equals(p1PlayerType, PlayerTypeEnum.PARTNER)) {
                throw new InfServerException(Constants.RETURN_CODE_PARAM_ERROR, "无权添加合伙人，请联系群主或上级合伙人!!");
            }
            double callerMaxBonus = Objects.equals(p1PlayerType, PlayerTypeEnum.MASTER)
                    ? 100d
                    : (callerGroup.getBonus() == null ? 0d : callerGroup.getBonus());
            if (bonus > callerMaxBonus) {
                throw new InfServerException(Constants.RETURN_CODE_PARAM_ERROR, "下级的比例不可以高于" + callerMaxBonus + "!!");
            }
            // 不能邀请群主作为合伙人
            if (Objects.equals(owerId, playerId2)) {
                throw new InfServerException(Constants.RETURN_CODE_PARAM_ERROR, "不能邀请群主作为合伙人!!");
            }
            Integer p2PlayerType = playerGroupMapper.getPlayTypeByGroupIdAndPlayerId(groupId, playerId2);
            TPlayerGroup p2Player = playerGroupMapper.selectByPlayerIdAndGroupId(playerId2, groupId);

            if (StringUtil.isEmpty(p2PlayerType) || StringUtil.isEmpty(p2Player)) {
                throw new InfServerException(Constants.RETURN_CODE_PARAM_ERROR, "请先邀请玩家加入联盟!!");
            }

            if (Objects.equals(p1PlayerType, PlayerTypeEnum.PARTNER) && !Objects.equals(playerId1, p2Player.getUpPlayerId())) {
                throw new InfServerException(Constants.RETURN_CODE_PARAM_ERROR, "该玩家不是您邀请过来的玩家!!");
            }

            // 不允许重复添加合伙人
            if (Objects.equals(p2PlayerType, PlayerTypeEnum.PARTNER)) {
                throw new InfServerException(Constants.RETURN_CODE_PARAM_ERROR, "不允许重复添加合伙人!!");
            }
            String inviteCode = groupPlayerCacheController.getClubInviteCode(cache);

            // 在联盟，设置成合伙人并赋予邀请码
            playerGroupMapper.setPlayerType(groupId, playerId2, PlayerTypeEnum.PARTNER, bonus, inviteCode);

            final boolean wasManager = Objects.equals(p2PlayerType, PlayerTypeEnum.MANAGER);
            com.j.joker.utils.TxSync.afterCommit(() -> {
                ICache postCache = null;
                try {
                    postCache = CacheManager.getCache();
                    groupPlayerCacheController.removeRoleType(postCache, groupId, playerId2);
                    if (wasManager) {
                        groupPlayerCacheController.removeManager(postCache, groupId, playerId2);
                    }
                    postCache.hset(ClubConstants.Club2InviteCode + playerId2, groupId + "", inviteCode);
                    postCache.hdel(Constants.Group_Hehuoren_Commission + groupId, playerId2 + "");
                    try {
                        JSONObject jo = new JSONObject();
                        jo.put("groupId", groupId);
                        jo.put("type", "addHhr");
                        GameServerUtil.notice2HallPublice(Long.parseLong(playerId2 + ""), jo);
                    } catch (Exception ignored) {
                    }
                } catch (Exception ignored) {
                } finally {
                    if (postCache != null) CacheManager.releaseCache(postCache);
                }
            });

        } catch (Exception e) {
            throw e;
        } finally {
            if (cache != null) CacheManager.releaseCache(cache);
        }

    }

    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public void setBonus(Integer groupId, Integer playerId1, Integer playerId2, Double bonus) throws Exception {
        if (bonus == null || !Double.isFinite(bonus) || bonus < 0d || bonus > 100d) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "分红比例必须在0%~100%之间！");
        }
        if (groupPlayerMapper.lockClub(groupId) == null) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "联盟不存在！");
        }
        TPlayerGroup playerGroup = playerGroupMapper.getPlayerGroupByGroupIdAndPlayerId(groupId, playerId2);
        if (playerGroup == null) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "玩家不在当前群组，设置失败！");
        }
        if (!Objects.equals(playerGroup.getUpPlayerId(), playerId1)) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "不能越权设置，设置失败！");
        }
        if (Objects.equals(playerGroup.getPlayerType(), PlayerTypeEnum.MEMBER)) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "普通成员不能设置分红!");
        }
        TPlayerGroup playerGroup1 = playerGroupMapper.getPlayerGroupByGroupIdAndPlayerId(groupId, playerId1);
        if (playerGroup1 == null) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "操作人不在当前群组，设置失败！");
        }
        double callerBonus = Objects.equals(playerGroup1.getPlayerType(), PlayerTypeEnum.MASTER)
                ? 100d
                : (playerGroup1.getBonus() == null ? 0d : playerGroup1.getBonus());
        if (callerBonus < bonus.doubleValue()) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "下级的比例不可以高于" + callerBonus + "!!");
        }
        // 校验不能低于直属下级合伙人已有分红比例，保证分成层级单调不倒挂
        List<TPlayerGroup> children = playerGroupMapper.selectMySonList(groupId, playerId2, null, null, null);
        if (children != null) {
            for (TPlayerGroup child : children) {
                if (child != null && Objects.equals(child.getPlayerType(), PlayerTypeEnum.PARTNER)
                        && child.getBonus() != null && child.getBonus() > bonus) {
                    throw new InfServerException(Constants.RETURN_CODE_FAIL, "分红比例不能低于下级合伙人当前比例(" + child.getBonus() + "%)！");
                }
            }
        }
        // 如果设置的分红跟之前一致，不需要执行修改
        if (playerGroup.getBonus() == null || Double.compare(playerGroup.getBonus(), bonus) != 0) {
            playerGroupMapper.setBonus(groupId, playerId1, playerId2, bonus);
            com.j.joker.utils.TxSync.afterCommit(() -> {
                ICache postCache = null;
                try {
                    postCache = CacheManager.getCache();
                    postCache.hdel(Constants.Group_Hehuoren_Commission + groupId, playerId2 + "");
                } catch (Exception ignored) {
                } finally {
                    if (postCache != null) CacheManager.releaseCache(postCache);
                }
            });
        }
    }

    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public void deletePlayerGroup(Integer groupId, Integer playerId1, Integer playerId2) throws Exception {
        ICache cache = null;
        try {
            cache = CacheManager.getCache();

            if (java.util.Objects.equals(playerId1, playerId2)) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "不能把自己移除群！");
            }
            if (groupPlayerMapper.lockClub(groupId) == null) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "联盟不存在！");
            }
            Integer playerType1 = playerGroupMapper.getPlayTypeByGroupIdAndPlayerId(groupId, playerId1);
            if (playerType1 == null || (playerType1 != PlayerTypeEnum.MASTER && playerType1 != PlayerTypeEnum.PARTNER)) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "没有移除玩家的权限！");
            }
            TPlayerGroup tPlayerGroup = playerGroupMapper.selectByPlayerIdAndGroupId(playerId2, groupId);
            if (tPlayerGroup == null) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "该玩家不在本联盟中！");
            }
            if (baseCacheController.isInGame(playerId2, cache)) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "该成员正在牌局中，请待牌局结束后再移除！");
            }
            // 只要还有未结清的正负积分就不能踢
            Double playerPoint = groupPlayerCacheController.queryClubPoint(groupId, playerId2, null);
            if (playerPoint != null && (playerPoint < 0 || playerPoint >= 100)) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "玩家还有积分未结算！");
            }
            if (tPlayerGroup.getRepositoryPoint() != null && (tPlayerGroup.getRepositoryPoint() < 0 || tPlayerGroup.getRepositoryPoint() >= 100)) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "该玩家仓库还有积分,不允许删除");
            }

            if (playerType1 != PlayerTypeEnum.MASTER) { // 踢人者是合伙人
                if (!java.util.Objects.equals(tPlayerGroup.getUpPlayerId(), playerId1)) {
                    throw new InfServerException(Constants.RETURN_CODE_FAIL, "没有移除这个玩家的权限！");
                }
            }
            groupPlayerMapper.deleteClubDistributions(groupId, playerId2);
            groupPlayerCacheController.deleteRedisGroupPlayer(playerId2, groupId, cache);

            com.j.joker.utils.TxSync.afterCommit(() -> {
                ICache postCache = null;
                try {
                    postCache = CacheManager.getCache();
                    String groupJsonRaw = postCache.hget(Constants.GROUP_PLAYER, String.valueOf(groupId));
                    if (StringUtil.isNotEmpty(groupJsonRaw)) {
                        JSONObject groupObj = JSONObject.parseObject(groupJsonRaw);
                        if (groupObj != null) {
                            JSONArray players = groupObj.getJSONArray("players");
                            List<JSONObject> kept = new ArrayList<>();
                            for (int i = 0; players != null && i < players.size(); i++) {
                                JSONObject item = players.getJSONObject(i);
                                if (item != null && !Objects.equals(playerId2, item.getInteger("userId"))) {
                                    kept.add(item);
                                }
                            }
                            groupObj.put("players", new JSONArray((List) kept));
                            Integer pc = groupObj.getInteger("playerCount");
                            groupObj.put("playerCount", pc != null ? Math.max(1, pc - 1) : Math.max(1, kept.size()));
                            postCache.hset(Constants.GROUP_PLAYER, String.valueOf(groupId), groupObj.toJSONString());
                        }
                    }
                    groupPlayerCacheController.removeRoleType(postCache, groupId, playerId2);
                    groupPlayerCacheController.removeManager(postCache, groupId, playerId2);
                    try {
                        JSONObject jo = new JSONObject();
                        jo.put("groupId", groupId);
                        jo.put("type", "delMember");
                        GameServerUtil.notice2HallPublice(Long.parseLong(playerId2 + ""), jo);
                    } catch (Exception ignored) {
                    }
                } catch (Exception ignored) {
                } finally {
                    if (postCache != null) CacheManager.releaseCache(postCache);
                }
            });

        } catch (Exception e) {
            throw e;
        } finally {
            if (cache != null) CacheManager.releaseCache(cache);
        }

    }

    public List<TGroupGameconfig> selectGameConfig(Integer groupId, Integer playerId, Integer configId, Integer level, Integer gameType) throws Exception {
        if (playerId != null && playerGroupMapper.selectByPlayerIdAndGroupId(playerId, groupId) == null) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "您不是该联盟成员");
        }
        ICache cache = null;
        try {
            cache = CacheManager.getCache();

            Map<String, String> configs = cache.hgetAll("GroupGameConfig_" + groupId);
            if (StringUtil.isEmpty(configs) || configs.isEmpty()) {

                configs = new HashMap<String, String>();
                List<TGroupGameconfig> tGroupGameconfigs = gameconfigService.selectAll(groupId, null, null);
                for (TGroupGameconfig config : tGroupGameconfigs) {
                    configs.put(config.getId()+"", JSON.toJSONString(config));
                }
                if (!configs.isEmpty()) {
                    cache.hmset("GroupGameConfig_" + groupId, configs);
                }
            }

            List<TGroupGameconfig> result = new ArrayList<TGroupGameconfig>();
            //一个玩法
            if (!StringUtil.isEmpty(configId)) {

                String configOne = configs.get(configId + "");
                if (!StringUtil.isEmpty(configOne)) {
                    TGroupGameconfig gameconfig = JSON.parseObject(configOne, TGroupGameconfig.class);
                    if (!StringUtil.isEmpty(gameconfig)) {
                        result.add(gameconfig);
                    }
                }
                return result;
            }
            //多个玩法
            for (Map.Entry<String, String > entry : configs.entrySet() ) {

                TGroupGameconfig gameconfig = JSON.parseObject(entry.getValue(), TGroupGameconfig.class);
                if (!StringUtil.isEmpty(gameconfig) ) {
                    if (!StringUtil.isEmpty(gameType)) {
                        if (gameType.equals(gameconfig.getGameType())) {
                            result.add(gameconfig);
                        }
                    }else if (!StringUtil.isEmpty(level )) {
                        if (level.equals(gameconfig.getLevel())) {
                            result.add(gameconfig);
                        }
                    }else {
                        result.add(gameconfig);
                    }
                }
            }

            return result;
        }catch (Exception e ) {
            throw e;
        }finally {
            CacheManager.releaseCache(cache);
        }
    }

    private void requireTemplateOwner(int groupId, Integer playerId) {
        var club = groupPlayerMapper.lockClub(groupId);
        if (club == null || playerId == null || !playerId.equals(club.getOwerId()))
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "仅本联盟盟主可管理玩法");
    }

    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public void updateGameConfig(Integer groupId, Integer playerId, Integer configId, String name, String config) throws Exception {
        requireTemplateOwner(groupId, playerId);

        if (gameconfigService.updateOne(groupId, configId, name, config) != 1)
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "本联盟玩法不存在");

        TGroupGameconfig gameconfig = gameconfigService.selectOne(configId);
        com.j.joker.utils.TxSync.afterCommit(() -> {
            ICache postCache = null;
            try {
                postCache = CacheManager.getCache();
                String hget = postCache.hget("GroupGameConfig_" + groupId, configId + "");
                if (!StringUtil.isEmpty(hget) && !StringUtil.isEmpty(gameconfig)) {
                    postCache.hset("GroupGameConfig_" + groupId, configId + "", JSON.toJSONString(gameconfig));
                }
                if (!StringUtil.isEmpty(gameconfig)) {
                    GameServerUtil.notice2HallAboutCluConfig(groupId, configId, gameconfig.getGameType(), gameconfig.getConfig(), Constants.Club_GameConfig_Update, gameconfig.getName());
                }
            } catch (Exception ignored) {
            } finally {
                if (postCache != null) CacheManager.releaseCache(postCache);
            }
        });
    }

    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public void delGameConfig(Integer groupId, Integer playerId, Integer configId) throws Exception {
        requireTemplateOwner(groupId, playerId);
        TGroupGameconfig gameconfig = gameconfigService.selectOne(configId);

        if (gameconfigService.delOne(groupId, configId) != 1)
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "本联盟玩法不存在");

        com.j.joker.utils.TxSync.afterCommit(() -> {
            ICache postCache = null;
            try {
                postCache = CacheManager.getCache();
                postCache.hdel("GroupGameConfig_" + groupId, configId + "");
                if (!StringUtil.isEmpty(gameconfig)) {
                    GameServerUtil.notice2HallAboutCluConfig(groupId, configId, gameconfig.getGameType(), "", Constants.Club_GameConfig_Del, "");
                }
            } catch (Exception ignored) {
            } finally {
                if (postCache != null) CacheManager.releaseCache(postCache);
            }
        });
    }

    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public Map<String,Integer> addGameConfig(Integer groupId, Integer playerId, Integer level, String name, String config) throws Exception {
        ICache cache = null;
        try {
            cache = CacheManager.getCache();

            requireTemplateOwner(groupId, playerId);
            if (level == null) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "游戏玩法配置不存在");
            }
            TGame g = baseCacheController.queryGameById(level.longValue(), cache);
            if (g == null) {
                g = gameMapper.selectGameByLevel(level);
            }
            if (g == null || StringUtil.isEmpty(g.getGameType())) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "游戏玩法配置不存在");
            }

            Integer configCount = gameconfigService.selectConfigCountByGameType(g.getGameType(),groupId);
            String maxConfigStr = ConfigUtil.get("maxGameConfigCount");
            Integer maxConfigCount = 8;
            if (!StringUtil.isEmpty(maxConfigStr)) {
                maxConfigCount = Integer.parseInt(maxConfigStr );
            }

            if (!StringUtil.isEmpty(configCount) && configCount >= maxConfigCount ) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL,"最多可以添加" + maxConfigCount + "种玩法");
            }

            TGroupGameconfig gameconfig = gameconfigService.addOne(groupId, level,Integer.parseInt(g.getGameType()), name, config);

            Map<String, Integer> result = new HashMap<String, Integer>();
            result.put("configId",gameconfig.getId());
            result.put("gameType",gameconfig.getGameType());

            com.j.joker.utils.TxSync.afterCommit(() -> {
                ICache postCache = null;
                try {
                    postCache = CacheManager.getCache();
                    if (!StringUtil.isEmpty(gameconfig)) {
                        postCache.hset("GroupGameConfig_" + groupId, gameconfig.getId() + "", JSON.toJSONString(gameconfig));
                        GameServerUtil.notice2HallAboutCluConfig(groupId, gameconfig.getId(), gameconfig.getGameType(), gameconfig.getConfig(), Constants.Club_GameConfig_Add, gameconfig.getName());
                    }
                } catch (Exception ignored) {
                } finally {
                    if (postCache != null) CacheManager.releaseCache(postCache);
                }
            });

            return result;

        }catch (Exception e ) {
            throw e;
        }finally {
            CacheManager.releaseCache(cache);
        }
    }

    public Map<String, Object> getClubPointRanking(Integer groupId, Integer playerId, Integer currentPage, Integer pageSize) throws Exception {
        if (playerId == null || playerGroupMapper.selectByPlayerIdAndGroupId(playerId, groupId) == null) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "您不是该联盟成员");
        }
        int safePage = currentPage == null ? 1 : Math.clamp(currentPage, 1, 100_000);
        int safeSize = pageSize == null ? 10 : Math.clamp(pageSize, 1, 100);
        ICache cache = null;
        try {

            cache = CacheManager.getCache();
            RedisUtil ru = RedisUtil.getRu();

            String key = "GROUP_USER_CHIPS_" + groupId;
            Map<String, String> hgetall = ru.hgetall(key);

            Map<Integer, Integer> newAll = new HashMap<Integer, Integer>();
            if (hgetall != null) {
                for (Map.Entry<String, String> entry : hgetall.entrySet()) {
                    newAll.put(Integer.parseInt(entry.getKey()), Integer.parseInt(entry.getValue()));
                }
            }


            Map<Integer, Integer> sortMap = MapUtils.sortByValue(newAll);

            JSONArray list = new JSONArray();
            int i = 0;
            int startIndex = (safePage - 1) * safeSize;
            for (Map.Entry<Integer, Integer> entry : sortMap.entrySet()) {
                if ((startIndex + safeSize) <= i) {
                    break;
                }

                if (startIndex <= i) {
                    JSONObject json = new JSONObject();
                    json.put("dayingjiaCount", 0);
                    json.put("groupId", groupId);
                    json.put("nickName",baseCacheController.queryUserNickName(cache,entry.getKey()));
                    json.put("photo",baseCacheController.queryUserPhoto(cache,entry.getKey()));
                    json.put("playerId", entry.getKey());
                    json.put("pointCount", entry.getValue());
                    list.add(json);
                }

                i++;
            }


//            cache = CacheManager.getCache();
//
//            Integer startIndex = (currentPage-1) * pageSize;
//            List<TPlayerGroup> list = playerGroupMapper.getClubPointRanking(groupId,playerId,startIndex,pageSize);
//            Integer count = playerGroupMapper.getClubPointRankingCount(groupId,playerId);
//
//            for (TPlayerGroup tpg : list) {
//                tpg.setNickName(baseCacheController.queryUserNickName(cache,tpg.getPlayerId()));
//                tpg.setPhoto(baseCacheController.queryUserPhoto(cache,tpg.getPlayerId()));
//            }

            Map<String , Object> map = new HashMap<String, Object>();
            map.put("list",list);
            map.put("listCount", hgetall == null ? 0 : hgetall.size());

            return map;

        }catch (Exception e ) {
            throw e;
        }finally {
            CacheManager.releaseCache(cache);
        }

    }

    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public void removeHhr(Integer ownerId, Integer playerId, Integer groupId) throws Exception {
        TGroupPlayer tGroupPlayer = groupPlayerMapper.lockClub(groupId);
        if (StringUtil.isEmpty(tGroupPlayer)) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "联盟不存在");
        }
        TPlayerGroup owner = playerGroupMapper.selectByPlayerIdAndGroupId(ownerId, groupId);
        TPlayerGroup player = playerGroupMapper.selectByPlayerIdAndGroupId(playerId, groupId);

        if (StringUtil.isEmpty(player) || !Integer.valueOf(PlayerTypeEnum.PARTNER).equals(player.getPlayerType())) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "玩家不存在或者不是合伙人");
        }
        if (StringUtil.isEmpty(owner) || !Integer.valueOf(PlayerTypeEnum.MASTER).equals(owner.getPlayerType())) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "成员数据异常");
        }

        List<TPlayerGroup> sonList = playerGroupMapper.selectMySonList(groupId, playerId, null, null, null);
        List<Integer> sonIds = new ArrayList<>();
        if (sonList != null) {
            for (TPlayerGroup son : sonList) {
                if (son != null && son.getPlayerId() != null) sonIds.add(son.getPlayerId());
            }
        }
        // 将下级玩家归到群主名下，移除该合伙人职务与固定分成规则
        playerGroupMapper.updateUpPlayerId(groupId, playerId, tGroupPlayer.getOwerId());
        playerGroupMapper.setPlayerType(groupId, playerId, PlayerTypeEnum.MEMBER, 0d, null);
        groupPlayerMapper.deleteClubDistributions(groupId, playerId);

        com.j.joker.utils.TxSync.afterCommit(() -> {
            ICache postCache = null;
            try {
                postCache = CacheManager.getCache();
                for (Integer sonId : sonIds) {
                    postCache.hdel(ClubConstants.Club2InviteCode + sonId, groupId.toString());
                    postCache.hdel(Constants.Group_Uid_Shangji_Id + groupId, sonId + "");
                }
                groupPlayerCacheController.removeHhr(playerId, groupId, postCache);
                // 同步撤除该前合伙人可能兼任的 Redis 管理员标记，防止降级为普通成员后残留管理权限
                groupPlayerCacheController.removeManager(postCache, groupId, playerId);
                groupPlayerCacheController.removeRoleType(postCache, groupId, playerId);
                try {
                    JSONObject jo = new JSONObject();
                    jo.put("groupId", groupId);
                    jo.put("type", "removeHhr");
                    GameServerUtil.notice2HallPublice(Long.parseLong(playerId + ""), jo);
                } catch (Exception ignored) {
                }
            } catch (Exception ignored) {
            } finally {
                if (postCache != null) CacheManager.releaseCache(postCache);
            }
        });
    }

    public Map<String, Object> getMyIDCard(Integer groupId, Integer playerId) {
        ICache cache = null;
        try {
            cache = CacheManager.getCache();
            Map<String, Object> result = new HashMap<String, Object>();
            TPlayerGroup tpg = playerGroupMapper.selectByPlayerIdAndGroupId(playerId, groupId);
            if (!StringUtil.isEmpty(tpg)) {

                //我的名片
                if (tpg.getPlayerType() != PlayerTypeEnum.MEMBER) {
                    if ( StringUtil.isEmpty(tpg.getInviteIcon())) {
                        //生成二维码（仅允许读取可信 OSS 域名的头像，防止 SSRF）
                        String photoUrl = cache.hget(Constants.PLAYER_ + playerId, "photoUrl");
                        String inviteIcon;
                        try (InputStream is = openTrustedPhotoStream(photoUrl)) {
                            inviteIcon = QrCodeUtil.drawLogoQRCode(is, ConfigUtil.get("mlink") + "?inviteCode=" + tpg.getInviteCode(), null, Long.parseLong(playerId + ""));
                        }
                        playerGroupMapper.updateIDCard(playerId,groupId, tpg.getWxchat(),tpg.getQq(),tpg.getXianliao(),inviteIcon);
                        tpg.setInviteIcon(inviteIcon);
                    }
                    HashMap<String, String> myIDCard = new HashMap<String, String>();
                    myIDCard.put("wxchat",tpg.getWxchat());
                    myIDCard.put("qq",tpg.getQq());
                    myIDCard.put("xianliao",tpg.getXianliao());
                    myIDCard.put("inviteCode",tpg.getInviteCode());
                    myIDCard.put("inviteIcon",tpg.getInviteIcon());
                    result.put("myIdCard",myIDCard);
                }
                //我的上级的名片
                if (tpg.getPlayerType() != PlayerTypeEnum.MASTER) {

                    TPlayerGroup upTpg = playerGroupMapper.selectByPlayerIdAndGroupId(tpg.getUpPlayerId(), groupId);
                    if (!StringUtil.isEmpty(upTpg) ) {
                        if ( StringUtil.isEmpty(upTpg.getInviteIcon())) {
                            //生成二维码
                            String photoUrl = cache.hget(Constants.PLAYER_ + upTpg.getPlayerId(), "photoUrl");
                            String inviteIcon;
                            try (InputStream is = openTrustedPhotoStream(photoUrl)) {
                                inviteIcon = QrCodeUtil.drawLogoQRCode(is, ConfigUtil.get("mlink") + "?inviteCode=" + upTpg.getInviteCode(), null, Long.parseLong(upTpg.getPlayerId() + ""));
                            }
                            playerGroupMapper.updateIDCard(upTpg.getPlayerId(), groupId, upTpg.getWxchat(), upTpg.getQq(), upTpg.getXianliao(), inviteIcon);
                            upTpg.setInviteIcon(inviteIcon);
                        }
                        HashMap<String, String> upIDCard = new HashMap<String, String>();
                        upIDCard.put("wxchat",upTpg.getWxchat());
                        upIDCard.put("qq",upTpg.getQq());
                        upIDCard.put("xianliao",upTpg.getXianliao());
                        upIDCard.put("inviteCode",upTpg.getInviteCode());
                        upIDCard.put("inviteIcon",upTpg.getInviteIcon());
                        result.put("upIdCard",upIDCard);
                    }

                }

            }
            result.put("domain",ConfigUtil.get("domain"));
            return result;
        }catch (Exception e ) {
            return null;
        }finally {
            CacheManager.releaseCache(cache);
        }

    }

    public void updateMyIDCard(Integer groupId, Integer playerId, String wechat, String qq, String xianliao) {

        TPlayerGroup tpg = playerGroupMapper.selectByPlayerIdAndGroupId(playerId, groupId);
        if (!StringUtil.isEmpty(tpg) ) {

//            if (!StringUtil.isEmpty(wechat)) {
                tpg.setWxchat(wechat);
//            }
//            if (!StringUtil.isEmpty(qq)) {
                tpg.setQq(qq);
//            }
//            if (!StringUtil.isEmpty(xianliao)) {
                tpg.setXianliao(xianliao);
//            }

            playerGroupMapper.updateIDCard(playerId,groupId,tpg.getWxchat(),tpg.getQq(),tpg.getXianliao(),tpg.getInviteIcon());
        }

    }

    /** 仅允许读取可信 OSS 域名的头像流，拒绝内网与非 HTTP(S) 协议以防 SSRF。 */
    private static InputStream openTrustedPhotoStream(String photoUrl) {
        if (StringUtil.isEmpty(photoUrl)) return null;
        try {
            java.net.URI uri = java.net.URI.create(photoUrl.trim());
            String scheme = uri.getScheme();
            String host = uri.getHost();
            if (host == null || (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme))) {
                return null;
            }
            String ossDomain = ConfigUtil.get("oss.domain");
            if (ossDomain == null || ossDomain.isBlank()) {
                return null;
            }
            java.net.URI allowed = java.net.URI.create(ossDomain.trim());
            if (allowed.getHost() == null || !allowed.getHost().equalsIgnoreCase(host)) {
                return null;
            }
            java.net.InetAddress addr = java.net.InetAddress.getByName(host);
            if (addr.isAnyLocalAddress() || addr.isLoopbackAddress() || addr.isLinkLocalAddress()
                    || addr.isSiteLocalAddress() || addr.isMulticastAddress()) {
                return null;
            }
            java.net.URLConnection rawConn = uri.toURL().openConnection();
            if (rawConn instanceof java.net.HttpURLConnection httpConn) {
                httpConn.setInstanceFollowRedirects(false);
            }
            rawConn.setConnectTimeout(2000);
            rawConn.setReadTimeout(3000);
            return new DataInputStream(rawConn.getInputStream());
        } catch (Exception ignored) {
            return null;
        }
    }
}
