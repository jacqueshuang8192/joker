package com.j.joker.operations;

import com.j.joker.model.ImsGoods;
import com.j.joker.service.player.AgentRegistration;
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
    private final AgentRegistration agents;

    public Channels(@Qualifier("flexDataSource") DataSource source, AgentRegistration agents) {
        this.agents = agents;
        db = new JdbcTemplate(source);
    }

    public Map<String,Boolean> current() {
        Map<String,Boolean> values = new LinkedHashMap<>();
        db.query("SELECT name,enabled FROM joker_channel ORDER BY name", rs -> {
            values.put(rs.getString(1), rs.getBoolean(2));
        });
        return values;
    }

    public ImsGoods purchaseProduct(long uid,long goodsId,int count) {
        if (count < 1 || count > 1000)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"购买数量无效");
        // 一次查询同时校验在售商品并保存报价，渠道发起付款和订单入库使用相同快照。
        var products = db.query("""
                SELECT g.goodsid,g.goodsname,g.category_type,g.goodsprice*100 AS cents,g.cardnum FROM t_user u JOIN ims_tpgoods g ON g.goodsid=?
                WHERE u.userid=? AND u.state='1' AND g.goodsstatus='1' AND g.goodsprice>0
                  AND g.goodsid<=2147483647 AND g.goodsprice*100*? <= 2147483647
                  AND g.cardnum>0 AND g.cardnum*? <= 2147483647
                """, (row,index) -> {
                    var product = new ImsGoods();
                    product.setGoodsId(row.getLong("goodsid"));
                    product.setName(row.getString("goodsname"));
                    product.setCategoryType(row.getString("category_type"));
                    product.setPrice(row.getInt("cents"));
                    product.setAmount(row.getInt("cardnum"));
                    return product;
                }, goodsId, uid, count, count);
        if (products.size()!=1)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"玩家或商品无效");
        var product = products.getFirst();
        agents.checkPurchase(uid, product.getCategoryType(), count);
        return product;
    }

    public void requireOpen(String channel) {
        if (!Boolean.TRUE.equals(db.queryForObject("SELECT enabled FROM joker_channel WHERE name=?", Boolean.class, channel))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    channel.equals("wechatLogin") ? "微信登录已关闭" : "充值已关闭");
        }
    }
}
