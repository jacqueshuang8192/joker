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
    public void adjust(long uid,int delta){
        long next=(long)balance(uid)+delta;
        if(next<0 || next>Integer.MAX_VALUE)throw new InfServerException("1","房卡余额不足或超限");
        db.update("UPDATE t_user SET card_count=? WHERE userid=?",next,uid);
    }
}
