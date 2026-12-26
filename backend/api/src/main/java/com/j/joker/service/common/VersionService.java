package com.j.joker.service.common;

//import com.j.joker.model.TDataVersion;
import org.apache.commons.lang3.StringUtils;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.j.joker.cache.CacheManager;
import com.j.joker.cache.ICache;
import com.j.joker.cache.controller.BaseCacheController;
import com.j.joker.constants.Constants;
import com.j.joker.mapper.TFreeGameRoundMapper;
import com.j.joker.model.TFreeGameRound;
import com.j.joker.model.TVersion;
import com.j.joker.utils.InfServerException;

import java.applet.AppletContext;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.List;

@Service
public class VersionService {

    @Autowired
    private BaseCacheController baseCacheController;
    
    @Autowired
    private TFreeGameRoundMapper freeGameRoundMapper;
    
    @org.springframework.transaction.annotation.Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public TVersion queryNewestVersion(String type, String applicationType, String gameId) throws Exception {
        TVersion version = null;
        ICache cache = null;
        try {
            cache = CacheManager.getCache();
            if(Constants.VERSION_TYPE_APPLICATION.equals(type)) {
                if (StringUtils.isNotBlank(applicationType)) {
                    version = baseCacheController.queryNewestApplicationVersionByApplicationType(applicationType, cache);
                } else {
                    throw new InfServerException(Constants.RETURN_CODE_PARAM_ERROR, "应用类型不能为空");
                }
            } else if(Constants.VERSION_TYPE_GAME_HALL.equals(type)) {
                version = baseCacheController.queryNewestGameHallVersion(cache);
            } else if (Constants.VERSION_TYPE_GAME.equals(type)) {
                if (StringUtils.isNotBlank(gameId)) {
                    version = baseCacheController.queryNewestGameVersionByGameId(Long.parseLong(gameId), cache);
                } else {
                    throw new InfServerException(Constants.RETURN_CODE_PARAM_ERROR, "游戏ID不能为空");
                }
            } else {
                throw new InfServerException(Constants.RETURN_CODE_PARAM_ERROR, "类型错误");
            }
        } catch (Exception e) {
            throw e;
        } finally {
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }
        
        return version;
    }

    public void downloadRecordsByLevel(int level) throws Exception {
        List<TFreeGameRound> list = freeGameRoundMapper.queryUrlsByLevel(level);
        if (list == null) return;
        java.nio.file.Path baseDir = java.nio.file.Path.of("records", Integer.toString(level)).toAbsolutePath().normalize();
        for (TFreeGameRound t : list) {
            String replayUrl = t == null ? null : t.getReplayUrl();
            if (StringUtils.isBlank(replayUrl) || replayUrl.contains("..") || replayUrl.startsWith("/")) continue;
            String[] strs = replayUrl.split("/");
            if (strs.length != 2 || !strs[0].matches("^[A-Za-z0-9_-]{1,64}$") || !strs[1].matches("^[A-Za-z0-9._-]{1,128}$")) {
                continue;
            }
            java.nio.file.Path targetFile = baseDir.resolve(strs[0]).resolve(strs[1]).normalize();
            if (!targetFile.startsWith(baseDir)) continue;
            URL url = new URL("https://hbirdtest.oss-cn-shenzhen.aliyuncs.com/" + strs[0] + "/" + strs[1]);
            HttpURLConnection conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(3 * 1000);
            conn.setReadTimeout(10 * 1000);
            conn.setInstanceFollowRedirects(false);
            try (InputStream inputStream = conn.getInputStream()) {
                byte[] getData = readInputStream(inputStream);
                java.nio.file.Files.createDirectories(targetFile.getParent());
                if (!java.nio.file.Files.exists(targetFile)) {
                    java.nio.file.Files.write(targetFile, getData);
                }
            } finally {
                conn.disconnect();
            }
        }
    }

    public static byte[] readInputStream(InputStream inputStream) throws IOException {
        byte[] buffer = new byte[4096];
        int len;
        int total = 0;
        final int maxBytes = 8 * 1024 * 1024;
        try (ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            while ((len = inputStream.read(buffer)) != -1) {
                total += len;
                if (total > maxBytes) throw new IOException("回放文件超过 8MB 上限");
                bos.write(buffer, 0, len);
            }
            return bos.toByteArray();
        }
    }
//    public TDataVersion queryDataVersion(String type) throws Exception{
//        ICache cache = null;
//        try {
//            cache = CacheManager.getCache();
//            TDataVersion version = baseCacheController.queryDataVersion(type, cache);
//            return version;
//        } catch (Exception e) {
//            throw e;
//        } finally {
//            if(cache != null) {
//                CacheManager.releaseCache(cache);
//            }
//        }
//    }
//
//    public List<TDataVersion> queryAllDataVersion() throws Exception{
//        ICache cache = null;
//        try {
//            cache = CacheManager.getCache();
//            List<TDataVersion>  version = baseCacheController.queryDataVersions(cache);
//            return version;
//        } catch (Exception e) {
//            throw e;
//        } finally {
//            if(cache != null) {
//                CacheManager.releaseCache(cache);
//            }
//        }
//    }
}
