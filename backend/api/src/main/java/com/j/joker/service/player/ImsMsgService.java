package com.j.joker.service.player;

import com.j.joker.mapper.ImsMsgMapper;
import com.j.joker.model.ImsMsg;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class ImsMsgService {

    @Autowired
    private ImsMsgMapper msgMapper;

    public ImsMsg addOne(String phone,Integer type,String smsCode, Integer status, Integer uid) {

        ImsMsg msg = new ImsMsg();
        msg.setPhone(phone);
        msg.setType(type);
        msg.setContent(smsCode);
        msg.setStatus(status);
        msg.setAgentid(uid);
        msg.setAddtime(System.currentTimeMillis()+"");
        msgMapper.insertSelective(msg);

        return msg;
    }

    public ImsMsg selectByPhone(String phone ) {

       ImsMsg msg = msgMapper.selectByPhone(phone);

       return msg;
    }

    /** 将已核验通过或超限失效的短信验证码标记为已消费，使用独立新事务确保调用方回滚时防爆破锁定仍然生效。 */
    @org.springframework.transaction.annotation.Transactional(
            propagation = org.springframework.transaction.annotation.Propagation.REQUIRES_NEW,
            rollbackFor = Exception.class)
    public void markUsed(Integer id) {
        if (id == null) return;
        msgMapper.markUsedIfUnused(id);
    }

    /** 原子消费未使用验证码，防止并发请求重复通过同一验证码。 */
    public boolean consumeIfUnused(Integer id) {
        return id != null && msgMapper.markUsedIfUnused(id) == 1;
    }

}
