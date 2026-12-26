package com.j.joker.service.tack;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.j.joker.core.util.StringUtil;
import com.j.joker.cache.CacheManager;
import com.j.joker.cache.ICache;
import com.j.joker.cache.controller.BaseCacheController;
import com.j.joker.constants.Constants;
import com.j.joker.mapper.GoldMapper;
import com.j.joker.mapper.TPlayerTaskMapper;
import com.j.joker.mapper.TUserMapper;
import com.j.joker.model.TPlayerTask;
import com.j.joker.model.TTask;
import com.j.joker.service.charge.BaseChargeService;
import com.j.joker.service.roomcard.RoomCardService;
import com.j.joker.vo.response.Response;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.List;

/**
 * Created by muzi on 23/11/2017.
 */
@Service
public class TPlayerTaskService {

    @Autowired
    private TPlayerTaskMapper playerTaskMapper;
    @Autowired
    private GoldMapper goldMapper;
    @Autowired
    private TUserMapper userMapper;
    @Autowired
    private BaseChargeService baseChargeService;
    @Autowired
    private RoomCardService roomCardService;
    @Autowired
    private BaseCacheController baseCacheController;

    private final static String TASK = "TASK";
    private static final Object[] TASK_LOCKS = new Object[1024];
    static {
        for (int i = 0; i < TASK_LOCKS.length; i++) {
            TASK_LOCKS[i] = new Object();
        }
    }

    private Object taskLock(Long playerId) {
        if (playerId == null) return this;
        return TASK_LOCKS[Math.floorMod(playerId, TASK_LOCKS.length)];
    }



    public JSONObject getTaskList(Long playerId) {
        JSONObject taskJson = selectTask();
        if (taskJson == null) {
            return new JSONObject();
        }
        //绑定任务处理,根据绑定任务确定是否满足升级为代理的条件
        JSONObject taskTwo = taskJson.getJSONObject(Constants.TASK_CHENG_JIU);
        if (taskTwo != null && taskTwo.getJSONArray("task") != null && !taskTwo.getJSONArray("task").isEmpty()){
            getTaskTwo(playerId,taskJson);
        }

        //充值任务
        JSONObject taskThree = taskJson.getJSONObject(Constants.TASK_SHENG_JI);
        if (StringUtil.isNotEmpty(taskThree) && taskThree.getJSONArray("task") != null){
            getTaskThree(playerId,taskJson);
        }

        //成就任务
        JSONObject taskOne = taskJson.getJSONObject(Constants.TASK_EVERY_DAY);
        if (taskOne != null && taskOne.getJSONArray("task") != null && !taskOne.getJSONArray("task").isEmpty()){
            getTaskOne(playerId,taskJson);
        }

        return taskJson;
    }

    private void getTaskOne(Long playerId, JSONObject taskJson) {
        JSONObject dailyTask = taskJson.getJSONObject(Constants.TASK_EVERY_DAY).getJSONArray("task").getJSONObject(0);
        dailyTask.put("status", playerTaskMapper.claimedDailyRewardToday(playerId) ? "1" : "2");
    }

    private void getTaskThree(Long playerId, JSONObject taskJson) {
        long l = playerId%10;
        JSONArray recTask = taskJson.getJSONObject(Constants.TASK_SHENG_JI).getJSONArray("task");
        recTask.clear();
        int recCount = userMapper.selectRechangeGoldCount(playerId);
        for (TTask stage : playerTaskMapper.selectByTaskIdNotSquence(5)) {
            TPlayerTask progress = playerTaskMapper.selectPlayerTaskByTask(playerId,l,5,stage.getSquence());
            JSONObject row = new JSONObject();
            row.put("gife",stage.getGift());
            row.put("gift",stage.getGift());
            row.put("squence",stage.getSquence());
            row.put("taskDescribe",stage.getTaskDescribe());
            row.put("taskId",stage.getTaskId());
            row.put("taskName",stage.getTaskName());
            row.put("taskTerm",stage.getTaskTerm());
            row.put("taskNow",recCount);
            boolean claimed = progress != null && Integer.valueOf(1).equals(progress.getStatus());
            row.put("status",claimed ? "1" : recCount >= stage.getTaskTerm() ? "2" : "0");
            recTask.add(row);
        }
    }

    private void getTaskTwo(Long playerId, JSONObject taskJson) {
        long l = playerId%10;
        JSONObject task = taskJson.getJSONObject(Constants.TASK_CHENG_JIU).getJSONArray("task").getJSONObject(0);
        synchronized (taskLock(playerId)) {
            TPlayerTask t4 = playerTaskMapper.selectPlayerTaskByTask(playerId,l,4,0);
            Integer rawBind = goldMapper.getPlayerCountByPlayerBind(playerId);
            int bindCount = rawBind == null ? 0 : rawBind;
            Integer rawTerm = task.getInteger("taskTerm");
            int taskTerm = rawTerm == null ? 0 : rawTerm;
            task.put("taskNow", bindCount);
            if (t4 == null) {
                // 只读查询路径不再隐式写入任务行，避免多节点并发查询插入重复记录
                task.put("status", bindCount >= taskTerm ? "2" : "0");
            } else {
                if (Integer.valueOf(1).equals(t4.getStatus())) {
                    task.put("status", t4.getStatus());
                } else if (bindCount >= taskTerm) {
                    task.put("status", "2");
                } else {
                    task.put("status", "0");
                }
            }
        }
    }

    private JSONObject selectTask() {

        ICache cache = null;

        try {

            cache = CacheManager.getCache();

            String s = cache.get(TASK);
            if (StringUtil.isNotEmpty(s)) {
                return JSONObject.parseObject(s);
            }else {
                JSONObject taskJosn = new JSONObject();
                //返回任务类型
                List<TTask> parentTask = playerTaskMapper.selectTask();
                for (TTask task: parentTask) {
                    JSONObject sonTask = new JSONObject();
                    List<TTask> list = playerTaskMapper.selectByparentId(task.getTaskId());
                    sonTask.put("task",list);
                    sonTask.put("parentTaskId",task.getTaskId());
                    sonTask.put("parentTaskName",task.getTaskName());
                    taskJosn.put(task.getTaskId().toString(),sonTask);
                }

                String catalog = taskJosn.toJSONString();
                cache.set(TASK,catalog);
                return JSONObject.parseObject(catalog);
            }
        }catch (Exception e ) {
            System.out.println(e.getMessage());
        }finally {
            CacheManager.releaseCache(cache);
        }

        return new JSONObject();
    }

    public Response applyForAgent(Long playerId) {
        Response response = new Response();

        Integer rawBind = goldMapper.getPlayerCountByPlayerBind(playerId);
        int bindCount = rawBind == null ? 0 : rawBind;
        TTask t = playerTaskMapper.selectByTaskId(4,0);
        if (t == null || t.getTaskTerm() == null) {
            response.setReturnCode(Constants.RETURN_CODE_FAIL);
            response.setError("任务未开放!!");
            return response;
        }
        if (bindCount >= t.getTaskTerm()) {
            long l = playerId % 10;
            playerTaskMapper.updateTaskStatus(l,playerId,4,0,1);
            response.setReturnCode(Constants.RETURN_CODE_SUCCESS);
            response.setData("升级代理成功!!");
            return response;
        }else {
            response.setReturnCode(Constants.RETURN_CODE_FAIL);
            response.setError("绑定您的玩家数量不足!!");
            return response;
        }


    }

    public Response applyForRecGold(Long playerId,Integer squence) throws IOException {
        Response response = new Response();
        if (playerId == null || squence == null) {
            response.setReturnCode(Constants.RETURN_CODE_PARAM_ERROR);
            response.setError("任务参数无效");
            return response;
        }
        synchronized (taskLock(playerId)) {
            long l = playerId % 10;
            TTask t = playerTaskMapper.selectByTaskId(5,squence);
            if (t == null || t.getTaskTerm() == null || StringUtil.isEmpty(t.getGift())) {
                response.setReturnCode(Constants.RETURN_CODE_FAIL);
                response.setError("任务未开放!!");
                return response;
            }
            TPlayerTask progress = playerTaskMapper.selectPlayerTaskByTask(playerId, l, 5, squence);
            if (progress != null && Integer.valueOf(1).equals(progress.getStatus())) {
                response.setReturnCode(Constants.RETURN_CODE_FAIL);
                response.setError("该档位奖励已领取");
                return response;
            }
            int recCount = userMapper.selectRechangeGoldCount(playerId);
            if (recCount >= t.getTaskTerm()) {
                if (progress == null) {
                    goldMapper.insertPlayerTask(l, playerId, squence, recCount);
                }
                playerTaskMapper.updateTaskStatus(l,playerId,5,squence,1);
                baseChargeService.playerGoldRecharge(1,playerId,Integer.parseInt(t.getGift()));
                userMapper.insertTplayerShareGiftRecord(playerId,"0",t.getGift(),Constants.giftPlayerByTask);
                return response;
            } else {
                response.setReturnCode(Constants.RETURN_CODE_FAIL);
                response.setError("您的条件不满足领取条件!!");
                return response;
            }
        }
    }

    public Response gifEveryDay(Long playerId, Integer squence) throws Exception {
        Response response = new Response();
        ICache cache = null;
        try {
            cache = CacheManager.getCache();
            TPlayerTask tPlayerTask = playerTaskMapper.selectByTask_id(playerId % 10, playerId, Constants.GIFT_EVERY_DAY);
            if (tPlayerTask.getStatus() == 1 ) {
                response.setReturnCode(Constants.RETURN_CODE_OBJECT_NOT_FOUND_ERROR);
                response.setData("今日已经领取过了,请明日再来,谢谢您的参与!!");
                return response;
            }else {
                String gift = playerTaskMapper.selectByTaskId(Constants.GIFT_EVERY_DAY,0).getGift();
                JSONObject jsonObject = JSONObject.parseObject(gift);

//                String cardEveryDay = baseCacheController.queryConfig("sharSendCardEveryDay", cache);
//                String goldEveryDay = baseCacheController.queryConfig("sharSendGoldEveryDay", cache);
                  String cardEveryDay = jsonObject.getString("roomCard");
                  String goldEveryDay = jsonObject.getString("gold");
                if (!StringUtil.isEmpty(cardEveryDay)) {
                    cache.hincrby(Constants.PLAYER_ROOM_CARD,playerId+"",Integer.parseInt(cardEveryDay));
                    userMapper.giftRoomCardEveryDay(playerId,cardEveryDay);
                }
                if (!StringUtil.isEmpty(goldEveryDay) && Integer.parseInt(goldEveryDay) > 0) {
                    baseChargeService.playerGoldRecharge(1,playerId,Integer.parseInt(goldEveryDay));
                }
                userMapper.insertTplayerShareGiftRecord(playerId,cardEveryDay,goldEveryDay,Constants.giftPlayerByTaskEvery);
                playerTaskMapper.updateTaskStatus(playerId%10,playerId,Constants.GIFT_EVERY_DAY,0,1);
                response.setReturnCode(Constants.RETURN_CODE_SUCCESS);
                JSONObject jo = new JSONObject();
                jo.put("goldCount",goldEveryDay);
                jo.put("cardCount",cardEveryDay);
                jo.put("msg","今日领取成功!!");
                response.setData(jo);
            }
//            response = roomCardService.giftRoomCardEveryDay(playerId);
        }catch (Exception e) {
//            new InfServerException(Constants.RETURN_CODE_FAIL,"网络异常!!");
            throw e;
        }finally {
            CacheManager.releaseCache(cache);
        }
        return response;
    }
}
