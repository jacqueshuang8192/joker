package com.j.joker.service.schedule;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.j.joker.core.util.RedisUtil;
import com.j.joker.core.util.StringUtil;
import com.j.joker.cache.CacheManager;
import com.j.joker.cache.ICache;
import com.j.joker.cache.controller.BaseCacheController;
import com.j.joker.cache.controller.GroupPlayerCacheController;
import com.j.joker.constants.ClubConstants;
import com.j.joker.controller.playerGroup.ClubConstant;
import com.j.joker.mapper.TPlayerGroupMapper;
import com.j.joker.model.TGame;
import com.j.joker.service.playerGroup.TPointChangeRecordService;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.interceptor.TransactionAspectSupport;

import java.util.Map;
import java.util.Set;

/**
 * Create by Mars on 2019/7/20 19:32
 */
@Service
public class schedulePointService {

    private static final Log info = LogFactory.getLog("point");

    private static final String USER_POINT_CHANGE_LOCK = "USER_POINT_CHANGE_LOCK";
    private static final String USER_POINT_CHANGE = "USER_POINT_CHANGE";
    private static final String USER_POINT_CHANGE_EXCEPTION = "USER_POINT_CHANGE_EXCEPTION";

    private static final String changeClubIds = "changeClubIds";

    @Autowired
    private TPointChangeRecordService pointChangeRecordService;

    @Autowired
    private TPlayerGroupMapper playerGroupMapper;

    @Autowired
    private BaseCacheController baseCacheController;
    @Autowired
    private org.springframework.transaction.PlatformTransactionManager transactionManager;

    @Scheduled(cron="0/3 * * * * ?")
    public void schedulePoint() {

        RedisUtil ru2 = RedisUtil.getRu();
        if (ru2.tryLock(USER_POINT_CHANGE_LOCK, 120)) {

            int i = 0;  //防止死循环
            var tx = new org.springframework.transaction.support.TransactionTemplate(transactionManager);
            tx.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);

            try {
                while (i < 50) {

                    String pointChangeStr = ru2.lindex(USER_POINT_CHANGE,0);
                    if (!StringUtil.isEmpty(pointChangeStr)) {
                        i++;
                        long a = System.currentTimeMillis();
                        boolean result = Boolean.TRUE.equals(tx.execute(status -> procPointChange(pointChangeStr, ru2)));
                        long b = System.currentTimeMillis();
                        info.info("result--> " + result + (b-a));
                        if (result) {
                            ru2.lpop(USER_POINT_CHANGE);
                        }else {
                            ru2.rpush(USER_POINT_CHANGE_EXCEPTION,pointChangeStr);
                            ru2.lpop(USER_POINT_CHANGE);
                        }

                    }else {
                        break;
                    }
                }
            }catch (Exception e ) {
                info.info(e);
            }finally {
                ru2.del(USER_POINT_CHANGE_LOCK);
            }
        }

    }


//    @Scheduled(cron="0 */1 * * * ?")
//    public void updatePoint2Db() {
//
//        RedisUtil ru2 = RedisUtil.getRu();
//        Set<String> clubIds = ru2.smembers(changeClubIds);
//
//        for (String clubId : clubIds ) {
//            Map<String, String> clubInfos = ru2.hgetall(GroupPlayerCacheController.GROUP_USER_CHIPS_ + clubId);
//            for (Map.Entry<String, String> entry : clubInfos.entrySet() ) {
//                info.info("save point 2 Db-->" + clubId + "--" + entry.getKey() + "---" + entry.getValue());
//                playerGroupMapper.updateClubPoingCount(clubId, entry.getKey(),entry.getValue());
//            }
//        }
//
//        ru2.del(changeClubIds);
//    }

    /**
     * 处理积分变化
     * redis2 rpush  USER_POINT_CHANGE
     *
     * {
     * 	activityId:
     * 	index:
     * 	changeTime:
     * 	level:
     * 	clubId:
     * 	change: [
     *                {
     * 			uid:
     * 			before:
     * 			change:
     * 			now:
     * 			profit:
     * 			//如果有profit before + change + profit = now
     *        }
     * 	]
     * }
     * @param pointChangeStr
     * @return
     */
    private boolean procPointChange(String pointChangeStr, RedisUtil ru2 ) {
        info.info("gameString-->"  + pointChangeStr);
        ICache cache = null;
        try {

            cache = CacheManager.getCache();
            JSONObject changeJson = JSONObject.parseObject(pointChangeStr);
            if (changeJson == null) {
                return false;
            }
            Integer activityId = changeJson.getInteger("activityId");
            Integer index = changeJson.getInteger("index");
            Integer level = changeJson.getInteger("level");
            Integer clubId = changeJson.getInteger("clubId");
            Long changeTime = changeJson.getLong("changeTime");
            JSONArray changeUsers = changeJson.getJSONArray("change");

            if (StringUtil.isEmpty(activityId) || StringUtil.isEmpty(clubId) || level == null
                    || changeTime == null || StringUtil.isEmpty(changeUsers) || changeUsers.isEmpty()) {
                return false;
            }
            // 先预检全部明细，避免中途字段缺失导致部分行已提交 DB
            for (int i = 0; i < changeUsers.size(); i++) {
                JSONObject userInfo = changeUsers.getJSONObject(i);
                if (userInfo == null || userInfo.getInteger("uid") == null
                        || userInfo.getInteger("change") == null || userInfo.getInteger("now") == null) {
                    return false;
                }
            }

            String time = StringUtil.stampToDate(String.valueOf(changeTime * 1000L));

            JSONObject remarkInfoJson = new JSONObject();
            TGame g = baseCacheController.queryGameById(level.longValue(), cache);
            if (!StringUtil.isEmpty(g)) {
                remarkInfoJson.put("gameName", g.getName());
            }

            for (int i = 0; i < changeUsers.size(); i++) {
                JSONObject userInfo = changeUsers.getJSONObject(i);
                Integer uid = userInfo.getInteger("uid");
                Integer change = userInfo.getInteger("change");
                Integer now = userInfo.getInteger("now");
                Integer profit = userInfo.getInteger("profit");
                Integer type = userInfo.getInteger("type");
                profit = StringUtil.isEmpty(profit) ? 0 : profit;
                Integer beform = now - change;

                if (change != 0 ) {
                    Integer changeType = ClubConstants.PointChange_game;
                    String remarkInfo = null;
                    if (!StringUtil.isEmpty(type) && type == 1) {
                        changeType = ClubConstants.PointChange_BaiRenGame;
                        if (remarkInfoJson.size() > 0) {
                            remarkInfo = remarkInfoJson.toJSONString();
                        }
                    }
                    pointChangeRecordService.addOne(clubId, uid, changeType, beform, change, now, level,activityId, index, remarkInfo, time);
                }

                if (profit != 0) {
                    pointChangeRecordService.addOne(clubId, uid, ClubConstants.PointChange_game_profit, now, -profit, now-profit, level,activityId, index, null, time);
                }

            }

            final String clubKey = String.valueOf(clubId);
            com.j.joker.utils.TxSync.afterCommit(() -> ru2.sadd(changeClubIds, clubKey));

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
