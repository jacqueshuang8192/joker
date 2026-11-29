package com.j.joker.operations;

import java.util.LinkedHashMap;
import java.util.Map;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

@Service
public class Channels {
    final JdbcTemplate db;

    public Channels(@Qualifier("flexDataSource") DataSource source) {
        db = new JdbcTemplate(source);
    }

    public Map<String,Boolean> current() {
        Map<String,Boolean> values = new LinkedHashMap<>();
        db.query("SELECT name,enabled FROM joker_channel ORDER BY name", rs -> {
            values.put(rs.getString(1), rs.getBoolean(2));
        });
        return values;
    }

    public void checkProduct(long uid,long goodsId,int count) {
        if (count < 1 || count > 1000 || db.queryForObject(
                "SELECT COUNT(*) FROM t_user u JOIN ims_tpgoods g ON g.goodsid=? WHERE u.userid=? AND u.state='1' AND g.goodsstatus='1' AND g.goodsprice>0 AND g.goodsprice*100*? <= 2147483647 AND g.cardnum>0 AND g.cardnum*? <= 2147483647",
                Integer.class,goodsId,uid,count,count)!=1)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"玩家、商品或数量无效");
    }

    public void requireOpen(String channel) {
        if (!Boolean.TRUE.equals(db.queryForObject("SELECT enabled FROM joker_channel WHERE name=?", Boolean.class, channel))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    channel.equals("wechatLogin") ? "微信登录已关闭" : "充值已关闭");
        }
    }
}
