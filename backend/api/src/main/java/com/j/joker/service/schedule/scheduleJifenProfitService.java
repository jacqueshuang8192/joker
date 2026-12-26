package com.j.joker.service.schedule;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.j.joker.core.util.RedisUtil;
import com.j.joker.core.util.RedisUtil3;
import com.j.joker.core.util.StringUtil;
import com.j.joker.cache.CacheManager;
import com.j.joker.cache.ICache;
import com.j.joker.cache.controller.GroupPlayerCacheController;
import com.j.joker.enums.PlayerTypeEnum;
import com.j.joker.mapper.TGroupPlayerMapper;
import com.j.joker.mapper.TPlayerGroupMapper;
import com.j.joker.model.TGroupPlayer;
import com.j.joker.model.TGroupXiaohaoDayHistory;
import com.j.joker.model.TPlayerGroup;
import com.j.joker.service.playerGroup.TGroupXiaoHaoDayHistoryService;
import com.j.joker.service.playerGroup.TGroupXiaoHaoHistoryService;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.interceptor.TransactionAspectSupport;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Create by Mars on 2019/7/20 13:08
 */
@Service
public class scheduleJifenProfitService {

    private static final Log info = LogFactory.getLog("jifen");

    private static final String JIFENPROFIT_LOCK = "JIFENPROFIT_LOCK";
    private static final String JIFEN_PROFIT = "JIFEN_PROFIT";
    private static final String JIFEN_PROFIT_EXCEPTION = "JIFEN_PROFIT_EXCEPTION";

    @Autowired
    private GroupPlayerCacheController groupPlayerCacheController;
    @Autowired
    private TPlayerGroupMapper playerGroupMapper;
    @Autowired
    private TGroupPlayerMapper groupPlayerMapper;
    @Autowired
    private TGroupXiaoHaoHistoryService groupXiaoHaoHistoryService;
    @Autowired
    private TGroupXiaoHaoDayHistoryService groupXiaoHaoDayHistoryService;
    @Autowired
    private org.springframework.transaction.PlatformTransactionManager transactionManager;

    @Scheduled(cron="0/3 * * * * ?")
    public void scheduleJisuan() {
        RedisUtil ru = RedisUtil.getRu();
        if (ru.tryLock(JIFENPROFIT_LOCK, 120)) {

            int i = 0;  //防止死循环
            var tx = new org.springframework.transaction.support.TransactionTemplate(transactionManager);
            tx.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);

            try {
                while (i < 50) {

                    String profitString = ru.lindex(JIFEN_PROFIT,0);
                    if (!StringUtil.isEmpty(profitString)) {
                        i++;
                        long a = System.currentTimeMillis();
                        boolean result = Boolean.TRUE.equals(tx.execute(status -> jisuanJifenProfit(profitString)));
                        long b = System.currentTimeMillis();
                        info.info("result--> " + result + (b-a));
                        if (result) {
                            ru.lpop(JIFEN_PROFIT);
                        }else {
                            ru.rpush(JIFEN_PROFIT_EXCEPTION,profitString);
                            ru.lpop(JIFEN_PROFIT);
                        }

                    }else {
                        break;
                    }
                }
            }catch (Exception e ) {
                info.info(e);
            }finally {
                ru.del(JIFENPROFIT_LOCK);
            }
        }

    }


    private  boolean jisuanJifenProfit(String profitString) {
        info.info(profitString);
        ICache cache = null;
        RedisUtil3 ru = RedisUtil3.getRu();
        try {

            JSONObject profitJson = JSONObject.parseObject(profitString);
            Integer groupId = profitJson.getInteger("groupId");
            if (StringUtil.isEmpty(groupId)) {
                info.info("group_id is null");
                return false;
            }
            JSONArray players = profitJson.getJSONArray("players");
            JSONArray additional = profitJson.getJSONArray("additional");
            Long activityId = profitJson.getLong("activityId");
            Integer level = profitJson.getInteger("level");

            if (StringUtil.isEmpty(players) && StringUtil.isEmpty(additional) ) {
                info.info("players is null and additional is null");
                return false;
            }

            TGroupPlayer tgp = groupPlayerMapper.findById(groupId);
            if (tgp == null) {
                return false;
            }
            Integer ownerId = tgp.getOwerId();

            cache = CacheManager.getCache();
            int choushuiCount = 0;
            int shengyuCount = 0;
            // 先在本地聚合 Redis 日贡献增量，待数据库事务成功提交后通过 TxSync.afterCommit 一次性落 Redis，避免事务回滚后重复累加
            Map<String, Map<String, Long>> pendingRedisDeltas = new java.util.LinkedHashMap<>();
            java.util.function.BiConsumer<String, java.util.AbstractMap.SimpleEntry<String, Long>> queueDelta =
                    (redisKey, entry) -> pendingRedisDeltas
                            .computeIfAbsent(redisKey, k -> new java.util.LinkedHashMap<>())
                            .merge(entry.getKey(), entry.getValue(), Long::sum);
            if (!StringUtil.isEmpty(players) && !players.isEmpty() ) {
                for (int i = 0; i < players.size(); i++) {

                    JSONObject player = players.getJSONObject(i);
                    if (!StringUtil.isEmpty(player)) {

                        Integer uid = player.getInteger("uid");
                        Integer profit = player.getInteger("profit");
                        if (!StringUtil.isEmpty(uid) && !StringUtil.isEmpty(profit) && profit > 0) {
                            choushuiCount += profit;
                            int shengyuMoney = profit;
                            int sonCommission = 0;
                            List<Integer> shangjiList= groupPlayerCacheController.queryHehuorenList(cache,groupId,uid);
                            //如果没有合伙人,证明是盟主的玩家
                            if (shangjiList == null || shangjiList.size() == 0 ) {
                                queueDelta.accept(ScheduleConstants.STT_CLUB_PLAYER_CONTRI_TODAY_ + groupId,
                                        new java.util.AbstractMap.SimpleEntry<>(uid + "", (long) shengyuMoney));
                            }

                            info.info(shangjiList);
                            int shangjiId = 0;
                            for (int j = 0; shangjiList != null && j < shangjiList.size(); j++) {
                                shangjiId = shangjiList.get(j);
                                int commission = groupPlayerCacheController.queryMyCommission(cache,groupId,shangjiId);
                                int effectiveCommission = nextEffectiveCommission(sonCommission, commission);
                                int agentIncome = computePartnerIncome(profit, sonCommission, effectiveCommission);
                                sonCommission = effectiveCommission;

                                if (agentIncome <= 0) {
                                    continue;
                                }else {
                                    if (agentIncome >= shengyuMoney) {
                                        agentIncome = shengyuMoney;
                                    }
                                }
                                info.info("shangjiId-->" + shangjiId + " agentIncome-->" + agentIncome);
                                //上级的收入就是下级的贡献
                                if (j == 0 ) {
                                    if (uid.equals(shangjiId) ) {
                                        //合伙人自己玩,贡献给自己
                                        queueDelta.accept(ScheduleConstants.STT_CLUB_MYSELF_CONTRI_TODAY_ + groupId,
                                                new java.util.AbstractMap.SimpleEntry<>(uid + "", (long) agentIncome));
                                    }else {
                                        queueDelta.accept(ScheduleConstants.STT_CLUB_PLAYER_CONTRI_TODAY_ + groupId,
                                                new java.util.AbstractMap.SimpleEntry<>(uid + "", (long) agentIncome));
                                    }
                                } else {
                                    queueDelta.accept(ScheduleConstants.STT_CLUB_PLAYER_CONTRI_TODAY_ + groupId,
                                            new java.util.AbstractMap.SimpleEntry<>(shangjiList.get(j-1) + "", (long) agentIncome));
                                }

                                //代理的收入
                                playerGroupMapper.updateJifenInfo(agentIncome,1,groupId,shangjiId);
                                //收入记录
                                groupXiaoHaoHistoryService.insertOne(groupId,shangjiId,uid,profit,agentIncome,level,activityId);
                                //日收入记录
                                groupXiaoHaoDayHistoryService.update(groupId,shangjiId,agentIncome,1);

                                shengyuMoney -= agentIncome;
                                if (shengyuMoney <= 0 ) {
                                    break;
                                }
                            }

                            // 如果存在合伙人分,并且分了之后还有的盛,最后一个代理就是他贡献给盟主的
                            if (shangjiList != null && shangjiList.size() > 0 && shengyuMoney > 0 && shangjiId > 0) {
                                queueDelta.accept(ScheduleConstants.STT_CLUB_PLAYER_CONTRI_TODAY_ + groupId,
                                        new java.util.AbstractMap.SimpleEntry<>(shangjiId + "", (long) shengyuMoney));
                            }
                            //群主的收入（日汇总记盟主实际净留存 shengyuMoney 而非总抽水 profit）
                            if (shengyuMoney > 0 ) {
                                shengyuCount += shengyuMoney;
                                groupXiaoHaoHistoryService.insertOne(groupId,ownerId,uid,profit,shengyuMoney,level,activityId);
                                groupXiaoHaoDayHistoryService.update(groupId,ownerId,shengyuMoney,1);
                            }

                            //统计玩家的大赢家次数
                            playerGroupMapper.updateDayingjiaCount(1,uid,groupId);

                        }

                    }

                }
            }


            //额外赠送的处理
            if (!StringUtil.isEmpty(additional) && !additional.isEmpty() ) {
                for (int i =0; i < additional.size(); i++) {
                    JSONObject jsonObject = additional.getJSONObject(i);
                    if (!StringUtil.isEmpty(jsonObject)) {
                        Integer profit = jsonObject.getInteger("profit");
                        Integer uid = jsonObject.getInteger("uid");
                        if (!StringUtil.isEmpty(profit) && profit > 0) {
                            choushuiCount += profit;
                            shengyuCount += profit;

                            groupXiaoHaoHistoryService.insertOne(groupId,ownerId,uid,profit,profit,level,activityId);
                            groupXiaoHaoDayHistoryService.update(groupId,ownerId,profit,1);
                        }
                    }
                }
            }

            //联盟的总抽水额度
            if (choushuiCount > 0 ) {
                groupPlayerMapper.updateChoushuiCount(groupId,choushuiCount,shengyuCount);
                playerGroupMapper.updateJifenInfo(shengyuCount,0,groupId,ownerId);
            }

            if (!pendingRedisDeltas.isEmpty()) {
                com.j.joker.utils.TxSync.afterCommit(() -> {
                    for (var keyEntry : pendingRedisDeltas.entrySet()) {
                        for (var fieldEntry : keyEntry.getValue().entrySet()) {
                            ru.hincrby(keyEntry.getKey(), fieldEntry.getKey(), fieldEntry.getValue());
                        }
                    }
                });
            }

            return true;
        }catch (Exception e ) {

            info.info(e);
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
        }finally {

            CacheManager.releaseCache(cache);

        }

        return false;
    }

    public static int nextEffectiveCommission(int previousCommission, int rawCommission) {
        int clamped = Math.max(0, Math.min(100, rawCommission));
        return Math.max(Math.max(0, previousCommission), clamped);
    }

    public static int computePartnerIncome(int profit, int previousCommission, int effectiveCommission) {
        if (profit <= 0 || effectiveCommission <= previousCommission) return 0;
        return (int) ((long) profit * (effectiveCommission - previousCommission) / 100L);
    }

    @Scheduled(cron = "0 0 0 * * ?")
    public void updateXiaohaoInfo() {
        if (!com.j.joker.core.util.RedisUtil3.getRu().tryLock("LOCK_MIDNIGHT_UPDATE_XIAOHAO", 300)) {
            return;
        }
        info.info("每日初始化群主的抽水" + System.currentTimeMillis());
        playerGroupMapper.updateYesterday20();
        playerGroupMapper.updateToday2Yesterday();
        playerGroupMapper.updateToday20();

        // 团队昨日打的局数：先按俱乐部与直属上级 O(N) 归并，避免全表 O(N²) 扫描
        List<TPlayerGroup> list = playerGroupMapper.selectAll();
        if (list == null || list.isEmpty()) {
            return;
        }
        java.util.Map<Integer, Integer> clubYesterdaySum = new java.util.HashMap<>();
        java.util.Map<String, Integer> partnerDownlineSum = new java.util.HashMap<>();
        for (TPlayerGroup row : list) {
            if (row == null || row.getGroupId() == null) continue;
            int yesterday = row.getPlayCountYesterday() == null ? 0 : row.getPlayCountYesterday();
            if (yesterday <= 0) continue;
            clubYesterdaySum.merge(row.getGroupId(), yesterday, Integer::sum);
            if (row.getUpPlayerId() != null) {
                partnerDownlineSum.merge(row.getGroupId() + ":" + row.getUpPlayerId(), yesterday, Integer::sum);
            }
        }
        for (TPlayerGroup tpg : list) {
            if (tpg == null) continue;
            Integer playerType = tpg.getPlayerType();
            Integer groupId = tpg.getGroupId();
            Integer playerId = tpg.getPlayerId();
            if (playerType == null || groupId == null || playerId == null) continue;

            int teamPlayerCount = 0;
            if (playerType == PlayerTypeEnum.MASTER) {
                teamPlayerCount = clubYesterdaySum.getOrDefault(groupId, 0);
            } else if (playerType == PlayerTypeEnum.PARTNER) {
                int selfYesterday = tpg.getPlayCountYesterday() == null ? 0 : tpg.getPlayCountYesterday();
                teamPlayerCount = selfYesterday + partnerDownlineSum.getOrDefault(groupId + ":" + playerId, 0);
            }
            if (teamPlayerCount > 0) {
                playerGroupMapper.updateTeamPlayCount(groupId, playerId, teamPlayerCount);
            }
        }
    }

//    @Scheduled(cron = "0 0 0 * * ?")
//    public void updateXiaohaoInfo() {
//
//        info.info("每日初始化成员的" + System.currentTimeMillis());
//        try {
//            playerGroupMapper.updateYesterday20();
//            playerGroupMapper.updateToday2Yesterday();
//            playerGroupMapper.updateToday20();
//        }catch (Exception e ) {
//            info.info(e);
//        }
//
//    }

}
