package com.j.joker.mapper;

import java.util.List;
import org.apache.ibatis.annotations.Param;

/** 登录流程中依赖 MySQL 唯一键和旧库字符比较规则的操作。 */
public interface PlayerIdentityMapper {
    void issueCode(@Param("uid") long uid, @Param("digest") String digest);
    void reserveWechat(@Param("app") String app, @Param("openId") String openId);
    List<Long> legacyWechatPlayers(@Param("openId") String openId);
}
