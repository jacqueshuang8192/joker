package com.j.joker.service.common;

import java.util.List;

import com.alibaba.fastjson.JSONArray;
import com.j.joker.constants.AnnounceConstants;
import org.springframework.util.CollectionUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import com.j.joker.cache.CacheManager;
import com.j.joker.cache.ICache;
import com.j.joker.cache.controller.BaseCacheController;
import com.j.joker.model.TAnnouncement;

@Service
public class BaseDataService {

    @Autowired
    private BaseCacheController baseCacheController;
    
    public JSONArray queryAnnouncementByType(String type) {
        JSONArray array = new JSONArray();
        if (StringUtils.isNotBlank(type)) {
            List<TAnnouncement> list = baseCacheController.queryAnnouncementsByType(type);
            if (!CollectionUtils.isEmpty(list)) array.add(list);
        } else {
            for (String kind : List.of(AnnounceConstants.ANNOUNCE_TYPE_ROOM_CARD,
                    AnnounceConstants.ANNOUNCE_TYPE_ZOUMADENG, AnnounceConstants.ANNOUNCE_TYPE_MESSAGE))
                array.add(baseCacheController.queryAnnouncementsByType(kind));
        }
        return array;
    }

    private static final java.util.Set<String> PUBLIC_CLIENT_CONFIG_KEYS = java.util.Set.of(
            "firstBlood",
            "giftOfPlayerFirstLogin",
            "giftOfPlayerFirstLogin2Gold",
            "bindPhoneSendCard",
            "bindAgentSendCard",
            "bindAgentSendGold",
            "bindPromoterSendCard",
            "sharSendCardEveryDay",
            "sharSendGoldEveryDay",
            "sharSendCardEveryDay4Agent",
            "sharSendGoldEveryDay4Agent",
            "leasthCard2CreateClu",
            "payType",
            "curGroupMasterRoomCard",
            "roomCard2Gold",
            "minGold2RoomCard",
            "gold2RoomCard",
            "WHEEL_OF_FORTUNE",
            "coinExchangeRatio");

    public String queryConfig(String type) {
        if (type == null || type.isBlank()) {
            return "";
        }
        String key = type.trim();
        if (!PUBLIC_CLIENT_CONFIG_KEYS.contains(key)) {
            return "";
        }
        ICache cache = null;
        try {
            cache = CacheManager.getCache();
            String s = baseCacheController.queryConfig(key, cache);
            return s;
        }catch (Exception e ) {
            System.out.println(e.getMessage());
        }finally {
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }
        return null;
    }
}
