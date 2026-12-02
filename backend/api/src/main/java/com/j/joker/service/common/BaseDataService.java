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

    public String queryConfig(String type) {
        ICache cache = null;
        try {
            cache = CacheManager.getCache();
            String s = baseCacheController.queryConfig(type, cache);
            return s;
        }catch (Exception e ) {
            System.out.println(e.getMessage());
        }finally {
            CacheManager.releaseCache(cache);
        }
        return null;
    }
}
