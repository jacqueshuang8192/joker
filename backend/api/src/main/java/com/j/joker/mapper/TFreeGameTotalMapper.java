package com.j.joker.mapper;

import java.util.List;

import org.apache.ibatis.annotations.Param;

import com.j.joker.cache.model.CacheCompereListProfile;
import com.j.joker.model.TFreeGameResult;
import com.j.joker.model.TFreeGameTotal;
import com.j.joker.model.TFreeGameTotalranking;

import com.j.joker.core.mapper.EntityMapper;
import com.mybatisflex.core.query.QueryWrapper;
import com.mybatisflex.core.update.UpdateWrapper;
import com.mybatisflex.core.query.QueryColumn;

public interface TFreeGameTotalMapper extends EntityMapper<TFreeGameTotal>{
    default int spend(long uid, int price) {
        // 数据库在同一条更新中比较并扣减余额，避免并发兑换重复花费。
        var total = new QueryColumn("total");
        var change = UpdateWrapper.of(TFreeGameTotal.class).set(total, total.subtract(price));
        return updateByQuery(change.toEntity(), QueryWrapper.create().where(TFreeGameTotal::getUserId).eq(uid)
                .and(total.ge(price)));
    }

    TFreeGameTotal queryTotalGroupGeRenRank(@Param(value = "userId") Long userId);
	TFreeGameTotal queryTotalGroupGeRenRank2(@Param(value = "userId") Long userId);
	Long queryTotalByUserId(@Param(value = "userId") Long userId);
	List<TFreeGameTotal> queryTotalGroupRank(@Param(value = "rankcount") Long rankcount);
	Integer updateTotal(@Param("win") Integer win, @Param("draw") Integer draw, @Param("lose") Integer lose,
			@Param("total") Integer total, @Param("user_id") Long userId);
	
	
	
	TFreeGameTotal querytotal(@Param(value = "userId") Long userId);
	
}
