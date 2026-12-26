package com.j.joker.service.playerGroup;

import com.j.joker.constants.Constants;
import com.j.joker.core.util.StringUtil;
import com.j.joker.mapper.TPointChangeRecordMapper;
import com.j.joker.model.TPointChangeRecord;
import com.j.joker.utils.InfServerException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
public class TPointChangeRecordService {

    @Autowired
    private TPointChangeRecordMapper pointChangeRecordMapper;

    /**
     * 积分变化记录
     */
    public Integer addOne(Integer clubId, Integer uid, Integer type, Integer beforePoint, Integer changePoint,
                          Integer nowPoint, Integer operator, Integer activityId, Integer index, String remarkInfo, String changeTime) {

        int tab = Math.floorMod(clubId, 10);

        return pointChangeRecordMapper.addOne(tab, clubId, uid, type, beforePoint, changePoint, nowPoint, operator, activityId, index, remarkInfo, changeTime);
    }

    public Map<String, Object> selectChangeRecord(Integer clubId, Integer uid, String typesStr, Integer currentPage, Integer pageSize) {
        if (clubId == null || clubId <= 0) {
            throw new InfServerException(Constants.RETURN_CODE_PARAM_ERROR, "联盟编号无效");
        }
        int safePage = currentPage == null ? 1 : Math.clamp(currentPage, 1, 100_000);
        int safeSize = pageSize == null || pageSize < 1 ? 30 : Math.min(pageSize, 200);
        int tab = Math.floorMod(clubId, 10);
        int startInex = (safePage - 1) * safeSize;

        List<Integer> types = parseTypes(typesStr);

        List<TPointChangeRecord> list = pointChangeRecordMapper.selectChangeRecord(tab, clubId, uid, types, startInex, safeSize);
        Integer listCount = pointChangeRecordMapper.selectChangeRecordCount(tab, clubId, uid, types);

        HashMap<String, Object> result = new HashMap<String, Object>();
        result.put("list", list);
        result.put("listCount", listCount);

        return result;
    }

    /** 严格解析逗号分隔的整型类型列表，杜绝 SQL 注入。 */
    private static List<Integer> parseTypes(String typesStr) {
        if (StringUtil.isEmpty(typesStr)) {
            return null;
        }
        String[] parts = typesStr.split(",");
        List<Integer> result = new ArrayList<>();
        for (String raw : parts) {
            String trimmed = raw == null ? "" : raw.trim();
            if (trimmed.isEmpty()) continue;
            if (!trimmed.matches("^[0-9]{1,4}$")) {
                throw new InfServerException(Constants.RETURN_CODE_PARAM_ERROR, "积分流水类型参数无效");
            }
            result.add(Integer.parseInt(trimmed));
        }
        return result.isEmpty() ? null : result;
    }
}
