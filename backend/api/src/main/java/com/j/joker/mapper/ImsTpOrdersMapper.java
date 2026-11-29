package com.j.joker.mapper;

import com.j.joker.model.ImsTpOrders;
import com.j.joker.core.mapper.EntityMapper;

/**
 * Created by muzi on 06/12/2017.
 */
public interface ImsTpOrdersMapper extends EntityMapper<ImsTpOrders> {
    @org.apache.ibatis.annotations.Select("SELECT orderid FROM ims_tporders WHERE order_no=#{orderId} FOR UPDATE")
    Integer lockOrder(String orderId);
}
