package com.j.joker.mapper;

import com.j.joker.model.ImsMsg;
import org.apache.ibatis.annotations.Param;
import com.j.joker.core.mapper.EntityMapper;

public interface ImsMsgMapper extends EntityMapper<ImsMsg> {

    ImsMsg selectByPhone(@Param("phone") String phone);

    /** 原子消费尚未使用的短信验证码，返回受影响行数（1 表示成功消费）。 */
    int markUsedIfUnused(@Param("id") Integer id);

}