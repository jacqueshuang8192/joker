package com.j.joker.service.schedule;

import com.j.joker.core.util.ConfigUtil;
import com.j.joker.core.util.RedisUtil;
import com.j.joker.core.util.RedisUtil3;
import com.j.joker.core.util.StringUtil;
import com.j.joker.cache.CacheManager;
import com.j.joker.cache.ICache;
import com.j.joker.cache.controller.BaseCacheController;
import com.j.joker.cache.controller.FreeGameCacheController;
import com.j.joker.mapper.TActivityHistoryMapper;
import com.j.joker.mapper.TActivityMapper;
import com.j.joker.mapper.TFreeGameActivityMapper;
import com.j.joker.model.TActivity;
import com.j.joker.model.TActivityHistory;
import com.j.joker.model.TFreeGameActivity;
import com.j.joker.service.game.FreeGameService;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.interceptor.TransactionAspectSupport;
import java.util.Date;
import java.util.Map;

/**
 * Create by Mars on 2019/7/20 19:31
 */
@Service
public class scheduleCloseGameService {

    private static final Log info = LogFactory.getLog("closegame");

//    private static final String WAIT_CLOSE_GROUP = "WAIT_CLOSE_GROUP";
//    private static final String WAIT_CLOSE_GROUP_EXCEPTION = "WAIT_CLOSE_GROUP_EXCEPTION";
//    private static final String WAIT_CLOSE_GROUP_LOCK = "WAIT_CLOSE_GROUP_LOCK";

    private static final String WAIT_CLOSE_GROUP = "WAIT_CLOSE_GROUP_NEW";
    private static final String WAIT_CLOSE_GROUP_EXCEPTION = "WAIT_CLOSE_GROUP_EXCEPTION";
    private static final String WAIT_CLOSE_GROUP_LOCK = "WAIT_CLOSE_GROUP_LOCK";

    @Autowired
    private TActivityHistoryMapper activityHistoryMapper;
    @Autowired
    private BaseCacheController baseCacheController;
    @Autowired
    private TActivityMapper activityMapper;
    @Autowired
    private TFreeGameActivityMapper freeGameActivityMapper;
    @Autowired
    private com.j.joker.mapper.TPlayerGroupMapper playerGroupMapper;
    @Autowired(required = false)
    private com.j.joker.mapper.TGroupPlayerMapper groupPlayerMapper;
    @Autowired
    private org.springframework.transaction.PlatformTransactionManager transactionManager;

    @Scheduled(cron="0/2 * * * * ?")
    public void scheduleJisuan() {

        RedisUtil ru = RedisUtil.getRu();
        if (ru.tryLock(WAIT_CLOSE_GROUP_LOCK, 120)) {

            try {

                Map<String, String> closeGroup = ru.hgetall(WAIT_CLOSE_GROUP);
                if (closeGroup != null && !closeGroup.isEmpty()) {
                    var tx = new org.springframework.transaction.support.TransactionTemplate(transactionManager);
                    tx.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);

                    String[] strs;
                    for (String key : closeGroup.keySet()) {
                        String value = closeGroup.get(key);
                        strs = value.split("_");
                        if (strs.length != 3 || StringUtil.isEmpty(strs[0]) || StringUtil.isEmpty(strs[1]) || StringUtil.isEmpty(strs[2])) {
                            ru.hset(WAIT_CLOSE_GROUP_EXCEPTION,key,closeGroup.get(key));
                            ru.hdel(WAIT_CLOSE_GROUP,key);
                            continue;
                        }

                        long a = System.currentTimeMillis();
                        final String invite = strs[0], actId = strs[1], roundStr = strs[2];
                        boolean result = Boolean.TRUE.equals(tx.execute(status -> closeGame(invite, actId, roundStr, ru)));
                        long b = System.currentTimeMillis();
                        info.info("result-->" + result + (b-a));

                        if (!result) {
                            ru.hset(WAIT_CLOSE_GROUP_EXCEPTION,key,closeGroup.get(key));
                            ru.hdel(WAIT_CLOSE_GROUP,key);
                        }else {
                            ru.hdel(WAIT_CLOSE_GROUP,key);
                        }
                    }

                }

            }catch (Exception e ) {
                info.info(e);
            }finally {
                ru.del(WAIT_CLOSE_GROUP_LOCK);
            }

        }
    }

    private boolean closeGame(String inviteCode,String gameActivityId,String rounds,RedisUtil ru) {

        ICache cache = null;
        RedisUtil3 ru3 = RedisUtil3.getRu();
        try {
            info.info("inviteCode->" + inviteCode + " activityId=>" + gameActivityId + " round=>" + rounds);
            TFreeGameActivity freeGameActivity = freeGameActivityMapper.findById(Long.parseLong(gameActivityId));
            if (!StringUtil.isEmpty(freeGameActivity) ) {
                inviteCode = freeGameActivity.getInviteCode();
            }else {
                return false;
            }

            cache = CacheManager.getCache();
            long activityIdLong = Long.parseLong(gameActivityId);
            int playedRounds = 0;
            try {
                playedRounds = Integer.parseInt(rounds);
            } catch (NumberFormatException ignored) {
            }
            TActivity activity = activityMapper.findById(activityIdLong);
            // 已关闭的房间直接幂等清理残留待关队列，避免与房主主动解散并发冲突二次退卡
            if (activity != null && Integer.valueOf(2).equals(activity.getStatus())) {
                ru.hdel(WAIT_CLOSE_GROUP, gameActivityId);
                return true;
            }
            if (activity != null && activityMapper.updateStatus22(activityIdLong) <= 0) {
                ru.hdel(WAIT_CLOSE_GROUP, gameActivityId);
                return true;
            }
            String userId = cache.hget("GAME_ACTIVITY_" + inviteCode, "creatorId");
            if (StringUtil.isEmpty(userId) && activity != null && activity.getOwnerId() != null) {
                userId = activity.getOwnerId().toString();
            }
            String level = cache.hget("GAME_ACTIVITY_" + inviteCode, "level");
            int levelNum = activity != null && activity.getLevel() != null ? activity.getLevel() : 302;
            if (!StringUtil.isEmpty(level)) {
                try {
                    levelNum = Integer.parseInt(level);
                } catch (NumberFormatException ignored) {
                }
            }
            // 优先从 Redis 读取开房参数，若 Redis 重启丢失则回退解析 t_activity.game_json，杜绝 AA 计费或群主退卡漏判
            com.alibaba.fastjson.JSONObject dbGameJson = null;
            if (activity != null && !StringUtil.isEmpty(activity.getGameJson())) {
                try {
                    dbGameJson = com.alibaba.fastjson.JSONObject.parseObject(activity.getGameJson());
                } catch (Exception ignored) {
                }
            }
            String paytype = cache.hget("USERPLAY_ROUND_" + gameActivityId, "pay_type");
            if (StringUtil.isEmpty(paytype) && dbGameJson != null) {
                paytype = dbGameJson.getString("pay_type");
            }

            if ("AA".equals(paytype)) {
                String cardCount = cache.hget("USERPLAY_ROUND_" + gameActivityId, "cardCount");
                int cardsPerPlayer = activity != null && activity.getCards() != null ? activity.getCards() : 0;
                if (!StringUtil.isEmpty(cardCount)) {
                    try {
                        cardsPerPlayer = Integer.parseInt(cardCount);
                    } catch (NumberFormatException ignored) {
                    }
                }
                Map<String, String> players = ru3.hgetall("USER_GAME_AA_" + gameActivityId);
                if (players == null) {
                    players = new java.util.LinkedHashMap<>();
                }
                // 纯 Java 或 Redis 重启后若 USER_GAME_AA_ 为空且实际已开局，从 t_free_game_round 补齐非机器人参战名单
                if (players.isEmpty() && playedRounds > 0) {
                    Integer clubId = activity == null ? null : activity.getGroupId();
                    java.util.List<com.j.joker.model.TFreeGameRound> roundRows =
                            freeGameActivityMapper.queryCardActivities2RoundByUserI(0L, activityIdLong);
                    if (roundRows != null) {
                        for (com.j.joker.model.TFreeGameRound row : roundRows) {
                            if (row == null || StringUtil.isEmpty(row.getContent())) continue;
                            try {
                                com.alibaba.fastjson.JSONObject parsed = com.alibaba.fastjson.JSONObject.parseObject(row.getContent());
                                com.alibaba.fastjson.JSONArray seats = parsed == null ? null : parsed.getJSONArray("userinfos");
                                if (seats == null) continue;
                                for (int i = 0; i < seats.size(); i++) {
                                    com.alibaba.fastjson.JSONObject seat = seats.getJSONObject(i);
                                    Long seatUid = seat == null ? null : seat.getLong("uid");
                                    if (seatUid == null || seatUid <= 0) continue;
                                    if (clubId != null && clubId > 0) {
                                        com.j.joker.model.TPlayerGroup member =
                                                playerGroupMapper.selectByPlayerIdAndGroupId(seatUid.intValue(), clubId);
                                        if (member != null && Integer.valueOf(1).equals(member.getIsRobot())) continue;
                                    }
                                    players.put(seatUid.toString(), "1");
                                }
                            } catch (Exception ignored) {
                            }
                        }
                    }
                }
                String others = cache.hget("USERPLAY_ROUND_" + gameActivityId, "others");
                if (StringUtil.isEmpty(others) && dbGameJson != null) {
                    others = dbGameJson.getString("others");
                }

                // 插入扣房卡历史记录
                if (cardsPerPlayer > 0 && playedRounds > 0) {
                    var nestedTx = new org.springframework.transaction.support.TransactionTemplate(transactionManager);
                    nestedTx.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_NESTED);
                    for (Map.Entry<String, String> entry : players.entrySet()) {
                        Long uid = Long.parseLong(entry.getKey());
                        boolean shouldCharge = "0".equals(others) || (userId == null || !userId.equals(uid.toString()));
                        int actualCharged = 0;
                        if (shouldCharge) {
                            Integer avail = baseCacheController.queryPlayerRoomCard(uid);
                            final int toCharge = Math.min(cardsPerPlayer, Math.max(0, avail == null ? 0 : avail));
                            if (toCharge > 0) {
                                try {
                                    // 使用嵌套保存点隔离单人 AA 扣卡失败，避免 RoomCardAccounts.adjust 抛异常污染外层事务回滚标记
                                    nestedTx.executeWithoutResult(status -> baseCacheController.updateRoomCard(uid, -toCharge));
                                    actualCharged = toCharge;
                                } catch (Exception insufficient) {
                                    actualCharged = 0;
                                }
                            }
                        } else {
                            actualCharged = cardsPerPlayer;
                        }
                        String nickName = cache.hget("PLAYER_" + uid, "nickName");

                        TActivityHistory activityHistory = new TActivityHistory();
                        activityHistory.setActivityId(activityIdLong);
                        activityHistory.setUserId(uid);
                        activityHistory.setLevel(levelNum);
                        activityHistory.setGameId((long) levelNum);
                        activityHistory.setRound(playedRounds);
                        activityHistory.setCardCount(actualCharged);
                        activityHistory.setUserNames(nickName);
                        activityHistory.setStartDate(new Date());
                        activityHistoryMapper.insert(activityHistory);
                    }
                }
            }

            if (!StringUtil.isEmpty(activity) && (activity.getIsDeduct() == null || activity.getIsDeduct() == 0)) {
                if (playedRounds > 0) {
                    // 只要实际打过局数就不允许退房卡，补标已扣卡状态
                    activityMapper.updateIsdeduct(activityIdLong);
                } else if (activityMapper.updateIsdeduct(activityIdLong) > 0) {
                    int cards = activity.getCards() == null ? 0 : activity.getCards();
                    long owner_id = activity.getOwnerId();
                    if (cards > 0) {
                        String groupOwerId = cache.hget("USERPLAY_ROUND_" + gameActivityId, "groupOwerId");
                        String curGroupMasterRoomCard = baseCacheController.queryConfig(
                                com.j.joker.constants.Constants.curGroupMasterRoomCard, cache);
                        long refundClubOwnerId = 0L;
                        if (StringUtil.isNotEmpty(groupOwerId)) {
                            try {
                                refundClubOwnerId = Long.parseLong(groupOwerId.trim());
                            } catch (NumberFormatException ignored) {
                            }
                        } else if ("1".equals(curGroupMasterRoomCard)
                                && activity.getGroupId() != null && activity.getGroupId() > 0
                                && "fangka".equals(paytype)
                                && "0".equals(dbGameJson == null ? null : dbGameJson.getString("others"))
                                && groupPlayerMapper != null) {
                            var clubRow = groupPlayerMapper.findById(activity.getGroupId());
                            if (clubRow != null && clubRow.getOwerId() != null && clubRow.getOwerId() > 0) {
                                refundClubOwnerId = clubRow.getOwerId().longValue();
                            }
                        }
                        // 仅当配置了群主扣卡且存在有效正数群主 UID 时退还群主，避免 0 哨兵崩溃与成员盗刷群主房卡
                        if ("1".equals(curGroupMasterRoomCard) && refundClubOwnerId > 0L) {
                            baseCacheController.updateRoomCard(refundClubOwnerId, cards);
                        } else {
                            baseCacheController.updateRoomCard(owner_id, cards);
                        }
                    }
                }
            }

            final String creatorId = cache.hget("GAME_ACTIVITY_" + inviteCode, "creatorId");
            final Long extendActivityId = (activity != null && !StringUtil.isEmpty(activity.getExtendActivityId()) && activity.getExtendActivityId() != 0)
                    ? activity.getExtendActivityId() : null;
            final String finalInviteCode = inviteCode;
            final String finalGameActivityId = gameActivityId;
            // 仅在数据库事务成功提交后再清理 Redis 状态与队列键，防止回滚后永久丢失退卡/扣卡任务
            com.j.joker.utils.TxSync.afterCommit(() -> {
                ICache postCache = null;
                try {
                    postCache = CacheManager.getCache();
                    if (StringUtil.isNotEmpty(creatorId)) {
                        postCache.hdel("GAME_ACTIVITY_" + creatorId, finalGameActivityId);
                    }
                    postCache.del("GAME_ACTIVITY_" + finalInviteCode);
                    postCache.hdel("GROUP_GAME_MAX_PLAYER_KEY_", finalGameActivityId);
                    postCache.del("FREE_GAME_INVITE_CODE_" + finalInviteCode);
                    ru.hdel(WAIT_CLOSE_GROUP, finalGameActivityId);
                    postCache.del("USERPLAY_ROUND_" + finalGameActivityId);
                    ru3.del("USER_GAME_AA_" + finalGameActivityId);
                    if (extendActivityId != null) {
                        postCache.hdel(FreeGameService.GAME_EXTEND_ACTIVITY, extendActivityId + "");
                    }
                } catch (Exception ex) {
                    info.warn("事务提交后清理组局 Redis 缓存失败: " + finalGameActivityId, ex);
                } finally {
                    if (postCache != null) CacheManager.releaseCache(postCache);
                }
            });

            return true;
        }catch (Exception e ) {

            info.info(e);
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
        }finally {

            CacheManager.releaseCache(cache);

        }

        return false;
    }

}
