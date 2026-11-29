package com.j.joker.service.charge;

import com.j.joker.model.ImsTpOrders;
import java.math.BigDecimal;
import java.util.HashSet;
import java.util.List;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 纯 Java 房卡与代理礼包共用房卡分销账本，金额单位为分。 */
@Service
public class CardOrderCommissions {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(CardOrderCommissions.class);
    private static final long PLATFORM = 1;
    private static final List<String> INCOME_COLUMNS = List.of("commission_cardA","commission_cardB","commission_cardC");
    private final JdbcTemplate db;

    public CardOrderCommissions(@Qualifier("flexDataSource") DataSource source) {
        db = new JdbcTemplate(source);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void record(ImsTpOrders order) {
        long cents = BigDecimal.valueOf(order.getPrice()).movePointRight(2).longValueExact();
        if (cents <= 0) throw new IllegalStateException("房卡订单金额无效");
        var rows = db.query("SELECT commissions1,commissions2,commissions3 FROM ims_tpcommissions WHERE id=0",
                (row, index) -> new int[]{row.getInt(1), row.getInt(2), row.getInt(3)});
        // 旧库可能尚未设置费率。缺省和 NULL 均按 0%，剩余金额归平台。
        int[] rates = rows.isEmpty() ? new int[3] : rows.getFirst();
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
            var parents = db.queryForList("SELECT COALESCE(parentid,1) FROM ims_tpuser WHERE id=? FOR UPDATE",
                    Long.class, agent);
            if (parents.isEmpty()) break;
            agents[level] = agent;
            income[level] = Math.multiplyExact(cents,rates[level]) / 100;
            if (income[level] != 0) {
                String col = INCOME_COLUMNS.get(level);
                String update = "UPDATE ims_tpuser SET "+col+"=COALESCE("+col+",0)+?"
                        +" WHERE id=? AND COALESCE("+col+",0)<=?";
                if (db.update(update,income[level],agent,Integer.MAX_VALUE-income[level])!=1) {
                    LOG.warn("房卡佣金结算已回滚，请核对第 {} 级累计金额",level+1);
                    throw new IllegalStateException("房卡代理分成更新失败");
                }
            }
            surplus -= income[level];
            agent = parents.getFirst();
        }
        db.update("""
                INSERT INTO ims_tpcard(joker_order_id,userid,money,agentid,agentincome,parentid,parentincome,
                                       grandparentid,grandparentincome,surplus) VALUES(?,?,?,?,?,?,?,?,?,?)
                """, order.getOrderId(), order.getPlayerId(), cents, agents[0], income[0], agents[1], income[1],
                agents[2], income[2], surplus);
    }
}
