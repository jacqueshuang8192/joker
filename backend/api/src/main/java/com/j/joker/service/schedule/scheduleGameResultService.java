package com.j.joker.service.schedule;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.j.joker.core.util.ConfigUtil;
import com.j.joker.core.util.RedisUtil;
import com.j.joker.core.util.RedisUtil3;
import com.j.joker.core.util.StringUtil;
import com.j.joker.cache.CacheManager;
import com.j.joker.cache.ICache;
import com.j.joker.cache.controller.BaseCacheController;
import com.j.joker.cache.controller.GroupPlayerCacheController;
import com.j.joker.constants.Constants;
import com.j.joker.mapper.*;
import com.j.joker.model.*;
import com.j.joker.service.playerGroup.TGroupXiaoHaoDayHistoryService;
import com.j.joker.service.playerGroup.TGroupXiaoHaoHistoryService;
import com.j.joker.utils.OSSUtil;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.interceptor.TransactionAspectSupport;
import com.mybatisflex.core.query.QueryWrapper;
import static com.mybatisflex.core.query.QueryMethods.column;

import java.sql.ResultSet;
import java.util.Date;
import java.util.List;

/**
 * Create by Mars on 2019/7/20 19:32
 */
@Service
public class scheduleGameResultService {

    private static final Log info = LogFactory.getLog("gameresult");

    private static final String GAME_RESULT_QUEUE_LOCK = "GAME_RESULT_QUEUE_LOCK";
    private static final String GAME_RESULT_QUEUE = "GAME_RESULT_QUEUE";
    private static final String GAME_RESULT_QUEUE_EXCEPTION = "GAME_RESULT_QUEUE_EXCEPTION";

    @Autowired
    private BaseCacheController baseCacheController;
    @Autowired
    private TFreeGameResultMapper freeGameResultMapper;
    @Autowired
    private TActivityMapper activityMapper;
    @Autowired
    private TPlayerGroupMapper playerGroupMapper;
    @Autowired
    private TGroupPlayerMapper groupPlayerMapper;
    @Autowired
    private GroupPlayerCacheController groupPlayerCacheController;
    @Autowired
    private org.springframework.transaction.PlatformTransactionManager transactionManager;

    @Scheduled(cron="0/3 * * * * ?")
    public void scheduleJisuan() {

        RedisUtil3 ru3 = RedisUtil3.getRu();
        if (ru3.tryLock(GAME_RESULT_QUEUE_LOCK, 120)) {

            int i = 0;  //防止死循环
            var tx = new org.springframework.transaction.support.TransactionTemplate(transactionManager);
            tx.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);

            try {
                while (i < 50) {

                    String gameString = ru3.lindex(GAME_RESULT_QUEUE,0);
                    if (!StringUtil.isEmpty(gameString)) {
                        i++;
                        long a = System.currentTimeMillis();
                        boolean result = Boolean.TRUE.equals(tx.execute(status -> uploadGameResult(gameString, ru3)));
                        long b = System.currentTimeMillis();
                        info.info("result--> " + result + (b-a));
                        if (result) {
                            ru3.lpop(GAME_RESULT_QUEUE);
                        }else {
                            ru3.rpush(GAME_RESULT_QUEUE_EXCEPTION,gameString);
                            ru3.lpop(GAME_RESULT_QUEUE);
                        }

                    }else {
                        break;
                    }
                }
            }catch (Exception e ) {
                info.info(e);
            }finally {
                ru3.del(GAME_RESULT_QUEUE_LOCK);
            }
        }

    }

    private boolean uploadGameResult(String gameString,RedisUtil3 ru) {
        info.info("gameString-->"  + gameString);
        ICache cache = null;
        try {
            cache = CacheManager.getCache();
            JSONObject gameResultJson = JSONObject.parseObject(gameString);
            String activityId = gameResultJson.getString("activityId");
            String index = gameResultJson.getString("index");
            String baseChip = gameResultJson.getString("baseChip");
            String level = gameResultJson.getString("level");
            String gameTime = gameResultJson.getJSONObject("roundRoot").getString("gameTime");
            String time = StringUtil.stampToDate(gameTime + "000");
            JSONArray userinfos = gameResultJson.getJSONObject("roundRoot").getJSONArray("userinfos");
            JSONArray frame = gameResultJson.getJSONObject("roundRoot").getJSONArray("frame");
            JSONObject groupRootxx = gameResultJson.getJSONObject("groupRoot");
            Integer groupId = null;

            TGame tgame = baseCacheController.queryGameById(Long.parseLong(level),cache);
            if (!StringUtil.isEmpty(tgame)) {

                int is_gold = tgame.getIsGold();
                JSONObject contentList = new JSONObject();
                contentList.put("userinfos", userinfos);
                contentList.put("roomNumb", groupRootxx.getString("roomNum"));
                if (StringUtil.isEmpty(baseChip)) {
                    contentList.put("gameName", tgame.getName());
                } else {
                    contentList.put("gameName", tgame.getName() + "(" + baseChip + "分场)");
                }
//                contentList.put("frame", frame);

                //上传到OSS
                String replayUrl = StringUtil.dateFormat(new Date(), "yyyyMM") + "/" + activityId + "_" + level + "_"
                        + index + "_" + StringUtil.dateFormat(new Date(), "ddHHmmSSSS");

                if ("yes".equalsIgnoreCase(ConfigUtil.get("isupload2OSS"))) {
                    OSSUtil.simpleUpload(gameResultJson.getString("roundRoot"), replayUrl, ConfigUtil.get("oss.bucketName.replay"));
                }

                QueryWrapper query = QueryWrapper.create();
                query.and(column(TActivity::getActivityId).eq(activityId));
                List<TActivity> tActivitys = activityMapper.selectListByQuery(query);
                if (!StringUtil.isEmpty(tActivitys) && tActivitys.size() >= 1) {
                    TActivity tActivity = tActivitys.get(0);
                    groupId = tActivity.getGroupId();
                }

                int parsedIndex = Integer.parseInt(index);
                Integer existingResultIndex = freeGameResultMapper.selectFreeGameResult(activityId);
                // 重复或乱序回放的同/旧局号直接幂等跳过，避免重复写入并触发后续 selectOne TooManyResultsException
                if (existingResultIndex != null && existingResultIndex >= parsedIndex) {
                    return true;
                }

                // 延迟到 DB 事务提交后再更新 Redis 统计，且非俱乐部局绝不写入 *_null 脏键
                final Integer clubGroupId = groupId;
                java.util.List<Runnable> postCommitRedisOps = new java.util.ArrayList<>();

                //循环插入每个玩家的ID
                for (int i = 0; i < userinfos.size(); i++) {
                    JSONObject seatObj = userinfos.getJSONObject(i);
                    if (seatObj == null) continue;
                    Integer uid = seatObj.getInteger("uid");
                    Integer score = seatObj.getInteger("score");
                    if (uid == null) continue;
                    int l = Math.floorMod(uid, 10);
                    freeGameResultMapper.insertPlayerRound(l,uid,activityId,index,is_gold,clubGroupId);

                    if (clubGroupId != null && clubGroupId > 0 && score != null) {
                        final int finalUid = uid;
                        final long finalScore = score;
                        postCommitRedisOps.add(() -> ru.hincrby(ScheduleConstants.STT_CLUB_PLAYER_POINT_CHANGE_TODAY_ + clubGroupId, finalUid + "", finalScore));
                    }
                }

                freeGameResultMapper.insertFreeGameRound(activityId,contentList.toJSONString(),replayUrl,level,index,time, clubGroupId);

                JSONObject groupRoot = gameResultJson.getJSONObject("groupRoot");
                groupRoot.put("gameName", tgame.getName());

                String groupGameStamp = groupRoot.getString("gameTime");
                String groupGameTime = StringUtil.stampToDate(groupGameStamp + "000");


                //分布将对应的userId的记录插入到横向的表中
                JSONArray jsonArray = groupRoot.getJSONArray("userinfos");
                for (int i = 0; jsonArray != null && i < jsonArray.size(); i++) {
                    JSONObject jsonObject = jsonArray.getJSONObject(i);
                    if (jsonObject == null) continue;
                    Integer uid = jsonObject.getInteger("uid");
                    if (uid == null) continue;
                    long l = Math.floorMod(uid, 10);

                    Integer indexNow = freeGameResultMapper.selectPlayerResult(l,uid,activityId);
                    if (indexNow == null) {
                        freeGameResultMapper.insertPlayerResult(l,uid,activityId,index,is_gold,groupGameTime,clubGroupId);
                        if (!StringUtil.isEmpty(clubGroupId)) {
                            playerGroupMapper.updateplayCountToday(1,uid,clubGroupId);
                        }
                    } else if (indexNow < parsedIndex) {
                        freeGameResultMapper.updatePlayerResult(l,index,uid,activityId);
                    }
                }

                if (existingResultIndex != null) {
                    freeGameResultMapper.updateFreeGameResult(groupRoot.toJSONString(),index,activityId);
                } else {
                    freeGameResultMapper.insertFreeGameResult(activityId,groupRoot.toJSONString(),level,groupGameTime,index,clubGroupId);

                    //个人和团队的局数
                    if (!StringUtil.isEmpty(clubGroupId) ) {
                        TGroupPlayer tgp = groupPlayerMapper.findById(clubGroupId);
                        if (tgp != null) {
                            Integer ownerId = tgp.getOwerId();
                            for (int i = 0; i < userinfos.size(); i++) {
                                JSONObject seatObj = userinfos.getJSONObject(i);
                                if (seatObj == null) continue;
                                Integer uid = seatObj.getInteger("uid");
                                if (uid == null) continue;
                                final int finalUid = uid;
                                postCommitRedisOps.add(() -> ru.hincrby(ScheduleConstants.STT_CLUB_PLAYER_GAME_COUNT_TODAY_ + clubGroupId, finalUid + "", 1L));
                                if (!uid.equals(ownerId)) {
                                    List<Integer> hehuorenList = groupPlayerCacheController.queryHehuorenList(cache, clubGroupId, uid);
                                    if (hehuorenList == null || hehuorenList.isEmpty()) {
                                        postCommitRedisOps.add(() -> ru.hincrby(ScheduleConstants.STT_CLUB_TEAM_GAME_COUNT_TODAY_ + clubGroupId, finalUid + "", 1L));
                                    } else {
                                        if (!hehuorenList.get(0).equals(uid)) {
                                            postCommitRedisOps.add(() -> ru.hincrby(ScheduleConstants.STT_CLUB_TEAM_GAME_COUNT_TODAY_ + clubGroupId, finalUid + "", 1L));
                                        }
                                        final List<Integer> snapshot = new java.util.ArrayList<>(hehuorenList);
                                        postCommitRedisOps.add(() -> {
                                            for (Integer hehuorenId : snapshot) {
                                                ru.hincrby(ScheduleConstants.STT_CLUB_TEAM_GAME_COUNT_TODAY_ + clubGroupId, hehuorenId + "", 1L);
                                            }
                                        });
                                    }
                                }
                            }
                            if (ownerId != null) {
                                final int totalSeats = userinfos.size();
                                postCommitRedisOps.add(() -> ru.hincrby(ScheduleConstants.STT_CLUB_TEAM_GAME_COUNT_TODAY_ + clubGroupId, ownerId + "", (long) totalSeats));
                            }
                        }
                    }
                }
                if (!postCommitRedisOps.isEmpty()) {
                    com.j.joker.utils.TxSync.afterCommit(() -> {
                        for (Runnable op : postCommitRedisOps) {
                            try {
                                op.run();
                            } catch (Exception ex) {
                                info.warn("战绩提交后更新 Redis 统计失败", ex);
                            }
                        }
                    });
                }

                return true;
            }

        }catch (Exception e ) {
            info.info(e);
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
        }finally {
            CacheManager.releaseCache(cache);
        }

        return false;
    }

}
