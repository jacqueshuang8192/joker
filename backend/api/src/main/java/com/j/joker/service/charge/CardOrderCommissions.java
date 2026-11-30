package com.j.joker.service.charge;

import com.j.joker.model.ImsTpOrders;
import java.math.BigDecimal;
import java.util.HashSet;
import java.util.List;
import com.j.joker.datasource.FlexStore;
import com.mybatisflex.core.row.Row;
import static com.j.joker.datasource.FlexStore.field;
import static com.j.joker.datasource.FlexStore.select;
import static com.mybatisflex.core.query.QueryMethods.coalesce;
import static com.mybatisflex.core.query.QueryMethods.number;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 纯 Java 房卡与代理礼包共用房卡分销账本，金额单位为分。 */
@Service
public class CardOrderCommissions {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(CardOrderCommissions.class);
    private static final long PLATFORM = 1;
    private static final List<String> INCOME_COLUMNS = List.of("commission_cardA","commission_cardB","commission_cardC");
    private final FlexStore db;

    public CardOrderCommissions(FlexStore db) {
        this.db = db;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void record(ImsTpOrders order) {
        long cents = BigDecimal.valueOf(order.getPrice()).movePointRight(2).longValueExact();
        if (cents <= 0) throw new IllegalStateException("房卡订单金额无效");
        var rows = db.rows(select("ims_tpcommissions", "commissions1", "commissions2", "commissions3")
                .where(field("id").eq(0)));
        // 旧库可能尚未设置费率。缺省和 NULL 均按 0%，剩余金额归平台。
        var config = rows.isEmpty() ? new Row() : rows.getFirst();
        int[] rates = {config.getInt("commissions1", 0), config.getInt("commissions2", 0),
                config.getInt("commissions3", 0)};
        if (rates[0]<0 || rates[1]<0 || rates[2]<0 || (long)rates[0]+rates[1]+rates[2]>100) {
            LOG.warn("房卡佣金结算已回滚，请核对三级百分比");
            throw new IllegalStateException("房卡三级佣金费率无效");
        }

        long[] agents = {PLATFORM,PLATFORM,PLATFORM};
        long[] income = new long[3];
        long surplus = cents;
        long agent = order.getParentId() == null ? PLATFORM : order.getParentId();
        var seen = new HashSet<Long>();
        // 以订单记录的直属代理起算，按层向下取整到分。未绑定、缺失、循环的上级均终止分配。
        for (int level=0; level<3 && agent>PLATFORM && seen.add(agent); level++) {
            var parents = db.rows(select("ims_tpuser", "parentid").where(field("id").eq(agent)).forUpdate());
            if (parents.isEmpty()) break;
            agents[level] = agent;
            income[level] = Math.multiplyExact(cents,rates[level]) / 100;
            if (income[level] != 0) {
                String col = INCOME_COLUMNS.get(level);
                var accumulated = coalesce(field(col), number(0));
                var ceiling = accumulated.le(Integer.MAX_VALUE - income[level]);
                if (db.update("ims_tpuser", Row.of(col, accumulated.add(income[level])),
                        field("id").eq(agent).and(ceiling)) != 1) {
                    LOG.warn("房卡佣金结算已回滚，请核对第 {} 级累计金额",level+1);
                    throw new IllegalStateException("房卡代理分成更新失败");
                }
            }
            surplus -= income[level];
            agent = parents.getFirst().getLong("parentid", PLATFORM);
        }
        db.insert("ims_tpcard", Row.of("joker_order_id", order.getOrderId()).set("userid", order.getPlayerId())
                .set("money", cents).set("agentid", agents[0]).set("agentincome", income[0])
                .set("parentid", agents[1]).set("parentincome", income[1])
                .set("grandparentid", agents[2]).set("grandparentincome", income[2]).set("surplus", surplus));
    }
}
