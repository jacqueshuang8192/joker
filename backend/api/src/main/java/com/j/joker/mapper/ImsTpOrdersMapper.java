package com.j.joker.mapper;

import com.j.joker.model.ImsTpOrders;
import com.j.joker.core.mapper.EntityMapper;
import com.mybatisflex.core.query.QueryWrapper;

/**
 * Created by muzi on 06/12/2017.
 */
public interface ImsTpOrdersMapper extends EntityMapper<ImsTpOrders> {
    default Integer lockOrder(String orderId) {
        if (orderId == null) return null;
        return selectObjectByQueryAs(QueryWrapper.create().select(ImsTpOrders::getOrderId)
                .where(ImsTpOrders::getOrderNo).eq(orderId).forUpdate(), Integer.class);
    }
}
