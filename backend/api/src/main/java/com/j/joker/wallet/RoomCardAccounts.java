package com.j.joker.wallet;

import com.j.joker.cache.CacheManager;
import com.j.joker.constants.Constants;
import com.j.joker.utils.InfServerException;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 纯 Java 部署按账号首次读取旧 Redis 余额，随后收付共用同一数据库行。 */
@Service
@Transactional
public class RoomCardAccounts {
    private final JdbcTemplate db;
    public RoomCardAccounts(@Qualifier("flexDataSource") DataSource source){ db=new JdbcTemplate(source); }
    public int balance(long uid){
        var rows=db.queryForList("SELECT COALESCE(card_count,0) AS cards,joker_card_sql AS migrated FROM t_user WHERE userid=? FOR UPDATE",uid);
        if(rows.isEmpty()) throw new InfServerException("1","玩家不存在");
        int cards=((Number)rows.getFirst().get("cards")).intValue();
        Object flag=rows.getFirst().get("migrated");
        if(Boolean.TRUE.equals(flag) || (flag instanceof Number n && n.intValue()!=0)) return cards;
        var cache=CacheManager.getCache();
        try{
            String old=cache.hget(Constants.PLAYER_ROOM_CARD,Long.toString(uid));
            if(old!=null && !old.isBlank()) cards=Integer.parseInt(old);
            db.update("UPDATE t_user SET card_count=?,joker_card_sql=1 WHERE userid=?",cards,uid);
            return cards;
        }finally{CacheManager.releaseCache(cache);}
    }
    public java.util.Map<String,Object> summary(long uid) {
        int cards = balance(uid);
        // 注册和游戏服务将账户按 UID 分到十张余额表。
        String shard = "bullfight_gameinfo" + Math.floorMod(uid, 10);
        var wallet = db.queryForMap("""
                SELECT COALESCE(g.money,0) AS gold, COALESCE(g.money_repository,0) AS repositoryMony,
                       COALESCE(u.gift_gold,0) AS owerIncome, COALESCE(u.gift_gold_count,0) AS goldCount,
                       COALESCE(u.yaoqing_roomcards,0) AS yaoqingRoomcards, COALESCE(u.first_login,0) AS firstLogin,
                       COALESCE((SELECT total FROM t_free_game_total WHERE user_id=u.userid LIMIT 1),0) AS points
                FROM t_user u LEFT JOIN %s g ON g.mid=u.userid WHERE u.userid=?
                """.formatted(shard), uid);
        wallet.put("cardCount", cards);
        var promoter = db.queryForList("""
                SELECT b.promoter_id AS promoterId, COALESCE(p.nick_name,b.promoter_name,'') AS promoterName,
                       COALESCE(p.small_icon,'') AS smallIcon
                FROM t_yaoqing_bangding b LEFT JOIN t_user p ON p.userid=b.promoter_id
                WHERE b.user_id=? ORDER BY b.id DESC LIMIT 1
                """, uid);
        if (!promoter.isEmpty()) wallet.putAll(promoter.getFirst());
        if (((Number) wallet.get("firstLogin")).intValue() == 0) {
            var config = new java.util.HashMap<String,String>();
            db.query("SELECT k,v FROM t_config WHERE k IN ('firstBlood','giftOfPlayerFirstLogin','giftOfPlayerFirstLogin2Gold') ORDER BY id",
                    (org.springframework.jdbc.core.RowCallbackHandler) row -> config.put(row.getString(1), row.getString(2)));
            if (!"0".equals(config.get("firstBlood"))) {
                wallet.put("welcomeCards", config.getOrDefault("giftOfPlayerFirstLogin","0"));
                wallet.put("welcomeGold", config.getOrDefault("giftOfPlayerFirstLogin2Gold","0"));
            }
        }
        return wallet;
    }

    public void adjust(long uid,int delta){
        long next=(long)balance(uid)+delta;
        if(next<0 || next>Integer.MAX_VALUE)throw new InfServerException("1","房卡余额不足或超限");
        db.update("UPDATE t_user SET card_count=? WHERE userid=?",next,uid);
    }
}
