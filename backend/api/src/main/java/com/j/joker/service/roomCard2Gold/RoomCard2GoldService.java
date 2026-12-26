package com.j.joker.service.roomCard2Gold;

import com.j.joker.core.util.StringUtil;
import com.j.joker.cache.CacheManager;
import com.j.joker.cache.ICache;
import com.j.joker.cache.controller.BaseCacheController;
import com.j.joker.cache.controller.GoldCacheController;
import com.j.joker.constants.Constants;
import com.j.joker.mapper.TUserMapper;
import com.j.joker.model.TUser;
import com.j.joker.service.charge.BaseChargeService;
import com.j.joker.utils.InfServerException;
import org.apache.log4j.Logger;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class RoomCard2GoldService {
    private static final Logger LOGGER = Logger.getLogger(RoomCard2GoldService.class);
    @Autowired
    private TUserMapper userMapper;
    @Autowired
    private BaseCacheController baseCacheController;
    @Autowired
    private BaseChargeService baseChargeService;
    @Autowired
    private GoldCacheController goldCacheController;

    public void changeByRoomCardAndGold(Long playerId, Integer category_type, Long count) throws Exception {
        if (playerId == null || playerId <= 0 || category_type == null || count == null
                || count <= 0 || count > Integer.MAX_VALUE) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "兑换数量必须为正整数");
        }
        ICache cache = null;

        try {
            cache = CacheManager.getCache();
            if (category_type == Constants.giftTypeCard2gold) {
                Integer roomCard = baseCacheController.queryPlayerRoomCard(playerId);
                if (roomCard == null || roomCard < count) {
                    throw new InfServerException(Constants.RETURN_CODE_FAIL,"您的钻石余额不足!!");
                }
                String roomCard2Gold = baseCacheController.queryConfig("roomCard2Gold", cache);
                if (StringUtil.isEmpty(roomCard2Gold)) {
                    throw new InfServerException(Constants.RETURN_CODE_FAIL, "兑换比例未配置");
                }
                long rate = Long.parseLong(roomCard2Gold.trim());
                if (rate <= 0) {
                    throw new InfServerException(Constants.RETURN_CODE_FAIL, "兑换比例配置无效");
                }
                long gold = Math.multiplyExact(count, rate);
                if (gold <= 0 || gold > Integer.MAX_VALUE) {
                    throw new InfServerException(Constants.RETURN_CODE_FAIL, "兑换金币超出上限");
                }
                baseCacheController.updateRoomCard(playerId, -Math.toIntExact(count));
                if (!baseChargeService.playerGoldRecharge(1, playerId, Math.toIntExact(gold))) {
                    throw new InfServerException(Constants.RETURN_CODE_FAIL, "金币入账失败，请稍后重试");
                }
                userMapper.insertTplayerShareGiftRecord(playerId, count.toString(), Long.toString(gold), Constants.giftTypeCard2gold);
            }

            if (category_type == Constants.giftTypeGold2Card) {
                String minGold2RoomCard = baseCacheController.queryConfig("minGold2RoomCard", cache);
                if (StringUtil.isEmpty(minGold2RoomCard)) {
                    throw new InfServerException(Constants.RETURN_CODE_FAIL, "最低兑换数量未配置");
                }
                if (count < Long.parseLong(minGold2RoomCard.trim())) {
                    throw new InfServerException(Constants.RETURN_CODE_FAIL,"最低金币兑换数量:"+minGold2RoomCard);
                }
                String gold2RoomCard = baseCacheController.queryConfig("gold2RoomCard", cache);
                if (StringUtil.isEmpty(gold2RoomCard)) {
                    throw new InfServerException(Constants.RETURN_CODE_FAIL, "兑换比例未配置");
                }
                long rate = Long.parseLong(gold2RoomCard.trim());
                if (rate <= 0 || count % rate != 0) {
                    throw new InfServerException(Constants.RETURN_CODE_FAIL, "兑换金币须为兑换比例的整数倍");
                }
                long roomCardCount = count / rate;
                if (roomCardCount <= 0 || roomCardCount > Integer.MAX_VALUE) {
                    throw new InfServerException(Constants.RETURN_CODE_FAIL, "兑换数量无效");
                }
                Long money = goldCacheController.queryGoldCount(playerId, cache);
                if (money == null || count > money) {
                    throw new InfServerException(Constants.RETURN_CODE_FAIL,"您的金币余额不足!!");
                }
                if (!baseChargeService.playerGoldRecharge(1, playerId, -Math.toIntExact(count))) {
                    throw new InfServerException(Constants.RETURN_CODE_FAIL, "扣减金币失败，请稍后重试");
                }
                baseCacheController.updateRoomCard(playerId, Math.toIntExact(roomCardCount));
                userMapper.insertTplayerShareGiftRecord(playerId, Long.toString(roomCardCount), count.toString(), Constants.giftTypeGold2Card);
            }
        }catch (Exception e) {
            throw e;
        }finally {
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }
    }

    public Integer queryMinGold2Card() {
        ICache cache = null;
        try {
            cache = CacheManager.getCache();
            String minGold2RoomCard = baseCacheController.queryConfig("minGold2RoomCard", cache);
            if (StringUtil.isEmpty(minGold2RoomCard)) {
                minGold2RoomCard = "0";
            }
            return Integer.parseInt(minGold2RoomCard);
        }catch (Exception e ) {

        }finally {
            CacheManager.releaseCache(cache);
        }
        return 0;
    }
}
