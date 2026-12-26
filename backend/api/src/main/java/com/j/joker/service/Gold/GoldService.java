package com.j.joker.service.Gold;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.j.joker.core.beanUtil.MapUtils;
import com.j.joker.core.util.ConfigUtil;
import com.j.joker.core.util.RedisUtil;
import com.j.joker.core.util.StringUtil;
import com.j.joker.cache.CacheManager;
import com.j.joker.cache.ICache;
import com.j.joker.cache.controller.BaseCacheController;
import com.j.joker.cache.controller.GameCacheController;
import com.j.joker.cache.controller.GoldCacheController;
import com.j.joker.cache.controller.PlayerCacheController;
import com.j.joker.constants.Constants;
import com.j.joker.mapper.GoldMapper;
import com.j.joker.mapper.TUserMapper;
import com.j.joker.model.TUser;
import com.j.joker.service.charge.BaseChargeService;
import com.j.joker.service.roomcard.RoomCardService;
import com.j.joker.utils.GameServerUtil;
import com.j.joker.utils.InfServerException;
import com.j.joker.vo.response.Response;
import com.j.joker.vo.response.gold.pickUpGoldVo;
import org.apache.log4j.Logger;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Created by muzi on 16/11/2017.
 */
@Service
public class GoldService {

    private static final Logger LOGGER = Logger.getLogger(GoldService.class);
    private static final String MEMDATA = "MEMDATA_";
    private static final String PLAYER = "PLAYER_";
    private static final String GOLDRANKING = "GOLDRANKING";


    @Autowired
    private GoldCacheController goldCacheController;
    @Autowired
    private GoldMapper goldMapper;
    @Autowired
    private PlayerCacheController playerCacheController;
    @Autowired
    private RoomCardService roomCardService;
    @Autowired
    private BaseChargeService baseChargeService;
    @Autowired
    private TUserMapper userMapper;
    @Autowired
    private GameCacheController gameCacheController;
    @Autowired
    private BaseCacheController baseCacheController;

    public Map<String,String> getPlayerCountByPlayerBind(Long playerId) throws Exception {
        ICache cache = null;

        try {
            cache = CacheManager.getCache();
            Map<String,String> map = goldCacheController.getPlayerCountByPlayerBind(playerId,cache);
            return map;
        }catch (Exception e ) {
            LOGGER.error(e.getMessage());
            throw e;
        }finally {
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }
    }



    public void authIdCard(Long playerId, String name, String idCardNo, String phone) throws Exception {

        try {
            int updated = goldMapper.updateAuthIdCard(playerId, name, idCardNo, phone);
            if (updated == 0) {
                throw new com.j.joker.utils.InfServerException(com.j.joker.constants.Constants.RETURN_CODE_FAIL, "您已完成实名认证，不可重复修改");
            }
        } catch (Exception e) {
            LOGGER.error(e.getMessage());
            throw e;
        }
    }

    public void complaint2Admin(Long playerId, String context) throws Exception {
        try {
            goldMapper.complaint2Admin(playerId,"game",context,new Date());
        }catch (Exception e ) {
            LOGGER.error(e.getMessage());
            throw e;
        }

    }

    public Map<String,String> getUserInfo(Long playerId) throws Exception {
        ICache cache = null;
        try {
            cache = CacheManager.getCache();
            String nickName = playerCacheController.getNickName(playerId, cache);

            Map<String,String> map = goldCacheController.getUserInfo(playerId ,cache);
            map.put("nickName",nickName);
            Integer cardCount = roomCardService.queryRoomCardCount(playerId);
            map.put("cardCount",cardCount.toString());


            return map;
        }catch (Exception e ) {
            LOGGER.error(e.getMessage());
            throw e;
        }finally {
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }
    }

    public void saveSigName(Long playerId, String context) throws Exception {
        ICache cache = null;
        try {
            cache = CacheManager.getCache();
            goldCacheController.saveSigName(playerId,context,cache);
        }catch (Exception e ) {
            LOGGER.error(e.getMessage());
            throw e;
        }finally {
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }
    }

    public Response getConfigByGameType(String isGoldRoom) throws Exception {
        ICache cache  = null;
        try {
            cache = CacheManager.getCache();
            Response response = new Response();
            String result = goldCacheController.getConfigByGameType(isGoldRoom,cache);

            response.setReturnCode(Constants.RETURN_CODE_SUCCESS);
            response.setData(result);
            return response;
        }catch (Exception e ) {
            LOGGER.error(e.getMessage());
            throw e;
        }finally {
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }
    }

    public Response getGameTypeByRoomType(Integer roomType) throws Exception {
        ICache cache = null;
        try {
            cache = CacheManager.getCache();
            Response response = new Response();

            JSONObject result = goldCacheController.getGameTypeByRoomType(roomType,cache);

            response.setReturnCode(Constants.RETURN_CODE_SUCCESS);
            response.setData(result);
            return response;
        }catch (Exception e ) {
            LOGGER.error(e.getMessage());
            throw e;
        }finally {
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }
    }

    public Response getGameConfigByLevel(Integer level) throws Exception {
        ICache cache = null;
        try {
            cache = CacheManager.getCache();
            Response response = new Response();
            String result = gameCacheController.queryGameConfig(level,cache);
            response.setReturnCode(Constants.RETURN_CODE_SUCCESS);
            response.setData(result);
            return response;
        }catch (Exception e ) {
            LOGGER.error(e.getMessage());
            throw e;
        }finally {
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }

    }

    public Long queryGoldCount(Long userId) throws Exception {
        ICache cache = null;
        try {
//            cache = CacheManager.getCache();
//            return goldCacheController.queryGoldCount(userId,cache);
            String s = GameServerUtil.invokeQuery(userId);
            if (StringUtil.isEmpty(s)) {
                return 0L;
            }else {
                JSONObject jsonObject = JSONObject.parseObject(s);
                return jsonObject.getLong("coinAmount");
            }
        }catch (Exception e ) {
        LOGGER.error(e.getMessage());
            throw e;
        }finally {
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }
    }

    public Long queryRepositoryMney(Long userId) {
        long l = Math.floorMod(userId, 10L);
        return goldMapper.queryRepositoryMney(l,userId);
    }

    public Response save2repository(Long playerId, Long count, Long type) throws Exception {
        if (playerId == null || playerId <= 0 || count == null || count <= 0 || count > Integer.MAX_VALUE || type == null) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "存取金币参数无效");
        }
        ICache cache = null;
        try {
            Response response = new Response();
            cache = CacheManager.getCache();
            if (type == 0) {
                Long goldCount = queryGoldCount(playerId);
                if (goldCount == null || count > goldCount) {
                    throw new InfServerException(Constants.RETURN_CODE_FAIL,"您好,您存入的金币大于您持有的金币,请重新输入!!");
                }
                if (!baseChargeService.playerGoldRecharge(1, playerId, -Math.toIntExact(count))) {
                    throw new InfServerException(Constants.RETURN_CODE_FAIL, "扣减金币失败，请稍后重试");
                }
                goldCacheController.insertIntoMoneyRepository(playerId,count,type);

                response.setReturnCode(Constants.RETURN_CODE_SUCCESS);
                response.setData("操作成功!!");
                return response;
            }

            if (type == 1) {
                long l = Math.floorMod(playerId, 10L);
                Long repositoryMoney = goldMapper.getRepositoryMoney(l,playerId);
                if (repositoryMoney == null || count > repositoryMoney) {
                    throw new InfServerException(Constants.RETURN_CODE_FAIL,"您好,您仓库的金币小于您提取的金币,请重新输入!!");
                }
                int updated = goldMapper.updateMoneyRepository(l, playerId, -count, type);
                if (updated != 1) {
                    throw new InfServerException(Constants.RETURN_CODE_FAIL, "您好,您仓库的金币小于您提取的金币,请重新输入!!");
                }
                if (!baseChargeService.playerGoldRecharge(1, playerId, Math.toIntExact(count))) {
                    throw new InfServerException(Constants.RETURN_CODE_FAIL, "提取金币入账失败，请稍后重试");
                }
                goldMapper.insertIntoReposity(playerId, count, type);

                response.setReturnCode(Constants.RETURN_CODE_SUCCESS);
                response.setData("操作成功!!");
                return response;

            }


            response.setReturnCode(Constants.RETURN_CODE_FAIL);
            response.setData("操作失败!!");
            return response;

        }catch (Exception e ) {
            LOGGER.error(e.getMessage());
            throw e;
        }finally {
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }
    }


    public Integer queryRoomOwnerIncome(Long userId) {

        TUser user = userMapper.findById(userId);

        //Long gold = goldMapper.queryRoomOwnerIncome(userId);
        //if (gold == null || "".equals(gold)) {
        //    gold = 0l;
        //}
        return user.getGiftGold() ;
    }

    public Response pickUpGold(Long playerId, Long count) throws Exception {
        if (playerId == null || playerId <= 0 || count == null || count <= 0 || count > Integer.MAX_VALUE) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "提取金币数量必须为正整数");
        }
        ICache cache = null;
        try {
            Response response = new Response();
            cache = CacheManager.getCache();
            TUser user = userMapper.findById(playerId);
            if (user == null || user.getGiftGold() == null || count > user.getGiftGold()) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL,"您好,您提取的金币大于您持有的金币,请重新输入!!");
            }

            if (userMapper.pickUpGold(playerId, count) != 1) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "您好,您提取的金币大于您持有的金币,请重新输入!!");
            }

            if (!baseChargeService.playerGoldRecharge(1, playerId, Math.toIntExact(count))) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "提取金币入账失败，请稍后重试");
            }
            goldMapper.insertIntoReposity(playerId,count,3L);

            response.setReturnCode(Constants.RETURN_CODE_SUCCESS);
            response.setData("操作成功!!");
            return response;
        }catch (Exception e ) {
            LOGGER.error(e.getMessage());
            throw e;
        }finally {
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }
    }

    public List<pickUpGoldVo> getPickUpGoldList(Long playerId, String currentPage, String pageSize) {
        int page = Integer.parseInt(currentPage == null ? "0" : currentPage.trim());
        int size = StringUtil.isEmpty(pageSize) ? 10 : Integer.parseInt(pageSize.trim());
        if (page < 1 || size < 1 || size > 100 || (long) (page - 1) * size > Integer.MAX_VALUE) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "请输入正确的页数");
        }
        return goldMapper.getPickUpGoldList(playerId, (page - 1) * size, size);
    }

    public String getGoldRanking() throws Exception {
        ICache cache = null;
        try {
            cache = CacheManager.getCache();

            //获取真是的排行榜
            String s = cache.get(GOLDRANKING);
            if (StringUtil.isEmpty(s)){
                updateGoldRanking();
                s = cache.get(GOLDRANKING);
            }


            JSONArray objects = StringUtil.isEmpty(s) ? new JSONArray() : JSONObject.parseArray(s);
            JSONArray ranking = new JSONArray();
            //获取营商的排行
            String myRanking = cache.get(GOLDRANKING + "ME");
            if (StringUtil.isNotEmpty(myRanking)) {
                JSONArray myObj = JSONObject.parseArray(myRanking);
                if (!myObj.isEmpty()) {
                    for (int i = 0; i< myObj.size(); i++){
                        JSONObject jsonObject = myObj.getJSONObject(i);
                        ranking.add(0,jsonObject);
                    }
                }
            }
            for (int i = 0; i < objects.size(); i++) {
                ranking.add(objects.get(i));
            }
            return ranking.toJSONString();
        }catch (Exception e ) {
            LOGGER.error(e.getMessage());
            throw e;
        }finally {
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }

    }


//    @Scheduled(cron="${goldranking.update.time}")//财富榜  每隔半个小时刷新一次
//    public void doUpdateGoldRanking() {
//        updateGoldRanking();
//    }

    private static final int GOLD_RANKING_TTL_SECONDS = 600;
    private static final long RANKING_REBUILD_COOLDOWN_MS = 60_000L;
    private final java.util.concurrent.atomic.AtomicBoolean rankingRebuilding = new java.util.concurrent.atomic.AtomicBoolean(false);
    private volatile long lastRankingRebuildMs = 0L;

    private void updateGoldRanking() {
        long nowMs = System.currentTimeMillis();
        if (nowMs - lastRankingRebuildMs < RANKING_REBUILD_COOLDOWN_MS) {
            return;
        }
        if (!rankingRebuilding.compareAndSet(false, true)) {
            return;
        }
        ICache cache = null;
        try {
            lastRankingRebuildMs = nowMs;
            cache = CacheManager.getCache();

            String rankType = ConfigUtil.get("rankType");

            if ("1".equals(rankType)) {
                List<Integer> list = goldMapper.selectAllPlayerId();
                if (list == null || list.isEmpty()) {
                    cache.setex(GOLDRANKING, GOLD_RANKING_TTL_SECONDS, "[]");
                    return;
                }
                List<Map.Entry<Integer, Long>> scored = new java.util.ArrayList<>();
                RedisUtil ru = RedisUtil.getRu();
                int scanned = 0;
                for (Integer user : list) {
                    if (user == null || user <= 0) continue;
                    if (++scanned > 50_000) break;
                    String money = ru.hget(MEMDATA + user, "MONEY");
                    if (StringUtil.isNotEmpty(money)) {
                        try {
                            long val = Long.parseLong(money.trim());
                            if (val > 0L) {
                                scored.add(Map.entry(user, val));
                            }
                        } catch (NumberFormatException ignored) {
                        }
                    }
                }
                scored.sort((a, b) -> {
                    int cmp = Long.compare(b.getValue(), a.getValue());
                    return cmp != 0 ? cmp : Integer.compare(a.getKey(), b.getKey());
                });

                JSONArray objects = new JSONArray();
                int count = 0;
                for (Map.Entry<Integer, Long> entry : scored) {
                    long uid = entry.getKey().longValue();
                    Long gold = entry.getValue();
                    try {
                        Long liveGold = queryGoldCount(uid);
                        if (liveGold != null && liveGold >= 0L) gold = liveGold;
                    } catch (Exception ignored) {
                    }
                    String nickName = playerCacheController.getNickName(uid, cache);

                    String key = PLAYER + uid;
                    String sign = cache.hget(key, "SIGN");
                    if (StringUtil.isEmpty(sign)) {
                        sign = userMapper.getSign(uid);
                        if (StringUtil.isNotEmpty(sign)) {
                            cache.hset(key, "SIGN", sign);
                        }
                    }

                    String photoUrl = playerCacheController.getPhotoUrl(uid, cache);

                    JSONObject js = new JSONObject();
                    js.put("goldCount", gold);
                    js.put("nickNmae", nickName);
                    js.put("sign", sign);
                    js.put("headURL", photoUrl);
                    objects.add(js);
                    if (++count >= 10) {
                        break;
                    }
                }
                cache.setex(GOLDRANKING, GOLD_RANKING_TTL_SECONDS, objects.toJSONString());
            }
            if ("2".equals(rankType)) {
                String rankNum = ConfigUtil.get("rankNum");
                int safeRankNum = 20;
                if (StringUtil.isNotEmpty(rankNum)) {
                    try {
                        safeRankNum = Math.clamp(Integer.parseInt(rankNum.trim()), 1, 100);
                    } catch (NumberFormatException ignored) {
                    }
                }
                List<TUser> list = userMapper.selectMaxPoint(safeRankNum);
                JSONArray objects = new JSONArray();
                for (TUser user : list) {
                    JSONObject jsonObject = new JSONObject();
                    jsonObject.put("goldCount",user.getPoint());
                    jsonObject.put("headURL",user.getSmallIcon());
                    jsonObject.put("nickNmae",user.getNickName());
                    jsonObject.put("sign",user.getSign());
                    objects.add(jsonObject);
                }
                String key = GOLDRANKING;
                cache.setex(key, GOLD_RANKING_TTL_SECONDS, objects.toJSONString());
            }
        }catch (Exception e ) {
            LOGGER.error(e.getMessage());
        }finally {
            rankingRebuilding.set(false);
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }
    }

    public JSONObject getPlayerCommissionList(Long playerId, Long year, Long month) throws Exception {
        var monthRequested = java.time.YearMonth.of(Math.toIntExact(year), Math.toIntExact(month));
        List<pickUpGoldVo> days = goldMapper.getPlayerCommissionList(playerId, monthRequested.toString());
        if (days == null) {
            days = Collections.emptyList();
        }
        long sum = days.stream()
                .mapToLong(v -> v.getGoldCount() == null ? 0L : v.getGoldCount())
                .sum();
        JSONObject result = new JSONObject();
        result.put("everyDay", days);
        result.put("count", sum);
        return result;
    }

    public String queryConfigByPayType() throws Exception {
        ICache cache = null;

        try {
            cache = CacheManager.getCache();
            String payType = baseCacheController.queryConfig("payType", cache);
            if (StringUtil.isEmpty(payType)) {
                payType = "0";
            }
            return payType;
        }catch (Exception e ) {
            throw e;
        }finally {
            CacheManager.releaseCache(cache);
        }
    }

}
