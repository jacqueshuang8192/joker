package com.j.joker.operations;

import com.j.joker.datasource.FlexStore;
import com.j.joker.model.ImsGoods;
import com.j.joker.service.player.AgentRegistration;
import com.mybatisflex.core.query.QueryWrapper;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import static com.j.joker.datasource.FlexStore.field;
import static com.j.joker.datasource.FlexStore.select;

@Service
public class Channels {
    private final FlexStore db;
    private final AgentRegistration agents;
    private final WechatConfigStore wechatConfig;

    public Channels(FlexStore db, AgentRegistration agents, WechatConfigStore wechatConfig) {
        this.db = db;
        this.agents = agents;
        this.wechatConfig = wechatConfig;
    }

    public Map<String, Boolean> current() {
        Map<String, Boolean> values = new LinkedHashMap<>();
        var rows = db.rows(select("joker_channel", "name", "enabled").orderBy(field("name").asc()));
        for (var row : rows) values.put(row.getString("name"), row.getBoolean("enabled", false));
        return values;
    }

    public Map<String, Object> publicStatus() {
        Map<String, Object> values = new LinkedHashMap<>(current());
        boolean wxOpen = Boolean.TRUE.equals(values.get("wechatLogin"));
        var cfg = wechatConfig.current();
        values.put("wechatMode", cfg.mode());
        values.put("wechatOfficial", wxOpen && cfg.allowsOfficial());
        values.put("wechatRelay", wxOpen && cfg.allowsRelay());
        values.put("wechatOfficialReady", cfg.officialReady());
        values.put("wechatRelayReady", cfg.relayReady());
        return values;
    }

    public ImsGoods purchaseProduct(long uid, long goodsId, int count) {
        if (count < 1 || count > 1000)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "购买数量无效");
        // 人民币先转分，再由数据库校验总价和总卡数，渠道和订单同时使用这一报价。
        var id = field("ims_tpgoods.goodsid");
        var price = field("ims_tpgoods.goodsprice");
        var cards = field("ims_tpgoods.cardnum");
        var products = db.rows(QueryWrapper.create()
                .select(id, field("ims_tpgoods.goodsname"), field("ims_tpgoods.category_type"), price, cards)
                .from("t_user").innerJoin("ims_tpgoods").on(id.eq(goodsId))
                .where(field("t_user.userid").eq(uid)).and(field("t_user.state").eq("1"))
                .and(field("ims_tpgoods.goodsstatus").eq("1")).and(price.gt(0))
                .and(id.le(Integer.MAX_VALUE)).and(price.multiply(100L * count).le(Integer.MAX_VALUE))
                .and(cards.gt(0)).and(cards.multiply(count).le(Integer.MAX_VALUE)));
        if (products.size() != 1) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "玩家或商品无效");
        var row = products.getFirst();
        var product = new ImsGoods();
        product.setGoodsId(row.getLong("goodsid"));
        product.setName(row.getString("goodsname"));
        product.setCategoryType(row.getString("category_type"));
        product.setPrice(row.getBigDecimal("goodsprice").movePointRight(2).intValue());
        product.setAmount(row.getInt("cardnum"));
        agents.checkPurchase(uid, product.getCategoryType(), count);
        return product;
    }

    public void requireOpen(String channel) {
        var row = db.one(select("joker_channel", "enabled").where(field("name").eq(channel)));
        if (!row.getBoolean("enabled", false))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    channel.equals("wechatLogin") ? "微信登录已关闭" : "充值已关闭");
    }
}
