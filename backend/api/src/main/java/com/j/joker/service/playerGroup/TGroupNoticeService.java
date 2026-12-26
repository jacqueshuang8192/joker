package com.j.joker.service.playerGroup;

import com.j.joker.constants.Constants;
import com.j.joker.mapper.TGroupNoticeMapper;
import com.j.joker.mapper.TGroupPlayerMapper;
import com.j.joker.mapper.TPlayerGroupMapper;
import com.j.joker.model.TGroupNotice;
import com.j.joker.utils.InfServerException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Create by Mars on 2019/6/12 17:43
 */
@Service
public class TGroupNoticeService {

    @Autowired
    private TGroupNoticeMapper groupNoticeMapper;
    @Autowired
    private TGroupPlayerMapper groupPlayerMapper;
    @Autowired
    private TPlayerGroupMapper playerGroupMapper;

    public void updateNotice(Integer groupId, Integer ownerId, String notice) throws Exception {
        if (groupId == null || ownerId == null) {
            throw new InfServerException(Constants.RETURN_CODE_PARAM_ERROR, "联盟参数无效");
        }
        // 只有联盟群主才能修改公告（注意：联盟不存在时 queryGroupOwerId 返回 null，不可直接拆箱）
        Long dbOwnerId = groupPlayerMapper.queryGroupOwerId(groupId);
        if (dbOwnerId == null || dbOwnerId.longValue() != ownerId.longValue()) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "只有联盟群主才能修改公告");
        }
        String safeNotice = notice == null ? "" : notice;
        TGroupNotice tGroupNotice = groupNoticeMapper.getByGroupId(groupId);
        if (tGroupNotice == null) {
            tGroupNotice = new TGroupNotice();
            tGroupNotice.setGroupId(groupId);
            tGroupNotice.setNotice(safeNotice);
            groupNoticeMapper.insertTGroupNotice(tGroupNotice);
        } else {
            tGroupNotice.setNotice(safeNotice);
            groupNoticeMapper.updateTGroupNotice(tGroupNotice);
        }
    }

    public TGroupNotice getNotice(Integer groupId, Integer playerId) throws Exception {
        if (groupId == null || playerId == null) {
            throw new InfServerException(Constants.RETURN_CODE_PARAM_ERROR, "联盟参数无效");
        }
        // 仅允许本联盟成员读取联盟公告，且读操作绝不向数据库插入空记录污染数据表
        Integer count = playerGroupMapper.countByGroupIdAndPlayerId(groupId, playerId);
        if (count == null || count <= 0) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "不是群成员，没有权限查看！");
        }
        TGroupNotice tGroupNotice = groupNoticeMapper.getByGroupId(groupId);
        if (tGroupNotice == null) {
            tGroupNotice = new TGroupNotice();
            tGroupNotice.setGroupId(groupId);
            tGroupNotice.setNotice("");
        }
        return tGroupNotice;
    }
}
