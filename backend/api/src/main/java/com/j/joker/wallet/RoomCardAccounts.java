package com.j.joker.wallet;

import com.j.joker.cache.CacheManager;
import com.j.joker.constants.Constants;
import com.j.joker.datasource.FlexStore;
import com.j.joker.utils.InfServerException;
import com.mybatisflex.core.query.QueryColumn;
import com.mybatisflex.core.query.QueryWrapper;
import com.mybatisflex.core.row.Row;
import java.util.HashMap;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static com.j.joker.datasource.FlexStore.field;
import static com.j.joker.datasource.FlexStore.select;
import static com.mybatisflex.core.query.QueryMethods.coalesce;
import static com.mybatisflex.core.query.QueryMethods.number;
import static com.mybatisflex.core.query.QueryMethods.string;

/** 纯 Java 部署按账号首次读取旧 Redis 余额，随后收付共用同一数据库行。 */
@Service
@Transactional
public class RoomCardAccounts {
    private final FlexStore db;

    public RoomCardAccounts(FlexStore db) {
        this.db = db;
    }

    public int balance(long uid) {
        var user = field("userid").eq(uid);
        var rows = db.rows(select("t_user", "card_count", "joker_card_sql").where(user).forUpdate());
        if (rows.isEmpty()) throw new InfServerException("1", "玩家不存在");
        var row = rows.getFirst();
        int cards = row.getInt("card_count", 0);
        if (row.getBoolean("joker_card_sql", false)) return cards;
        var cache = CacheManager.getCache();
        try {
            String old = cache.hget(Constants.PLAYER_ROOM_CARD, Long.toString(uid));
            if (old != null && !old.isBlank()) cards = Integer.parseInt(old);
            db.update("t_user", Row.of("card_count", cards).set("joker_card_sql", 1), user);
            return cards;
        } finally {
            CacheManager.releaseCache(cache);
        }
    }

    private static QueryColumn balanceField(String column, String label) {
        return coalesce(field(column), number(0)).as(label);
    }

    public Map<String, Object> summary(long uid) {
        var userRows = db.rows(select("t_user", "card_count", "joker_card_sql")
                .where(field("userid").eq(uid)).limit(1));
        if (userRows.isEmpty()) throw new InfServerException("1", "玩家不存在");
        int cards = userRows.getFirst().getBoolean("joker_card_sql", false)
                ? userRows.getFirst().getInt("card_count", 0)
                : balance(uid);
        // 分表名称由 UID 取模确定。一次查询读取同一玩家的游戏账户、赠金与积分。
        String shard = "bullfight_gameinfo" + Math.floorMod(uid, 10);
        var walletRows = db.list(QueryWrapper.create().select(
                        balanceField(shard + ".money", "gold"), balanceField(shard + ".money_repository", "repositoryMony"),
                        balanceField(shard + ".chip", "chips"),
                        balanceField("t_user.gift_gold", "owerIncome"), balanceField("t_user.gift_gold_count", "goldCount"),
                        balanceField("t_user.yaoqing_roomcards", "yaoqingRoomcards"), balanceField("t_user.first_login", "firstLogin"),
                        balanceField("t_free_game_total.total", "points"))
                .from("t_user").leftJoin(shard).on(field(shard + ".mid").eq(field("t_user.userid")))
                .leftJoin("t_free_game_total").on(field("t_free_game_total.user_id").eq(field("t_user.userid")))
                .where(field("t_user.userid").eq(uid)).limit(1));
        if (walletRows.isEmpty()) throw new InfServerException("1", "玩家不存在");
        var wallet = walletRows.getFirst();
        wallet.put("cardCount", cards);
        var promoter = db.list(QueryWrapper.create().select(
                        field("t_yaoqing_bangding.promoter_id").as("promoterId"),
                        coalesce(field("t_user.nick_name"), coalesce(field("t_yaoqing_bangding.promoter_name"), string(""))).as("promoterName"),
                        coalesce(field("t_user.small_icon"), string("")).as("smallIcon"))
                .from("t_yaoqing_bangding").leftJoin("t_user")
                .on(field("t_user.userid").eq(field("t_yaoqing_bangding.promoter_id")))
                .where(field("t_yaoqing_bangding.user_id").eq(uid)).orderBy(field("t_yaoqing_bangding.id").desc()).limit(1));
        if (!promoter.isEmpty()) wallet.putAll(promoter.getFirst());
        if (((Number) wallet.get("firstLogin")).intValue() == 0) {
            var config = new HashMap<String, String>();
            var rows = db.rows(select("t_config", "k", "v")
                    .where(field("k").in("firstBlood", "giftOfPlayerFirstLogin", "giftOfPlayerFirstLogin2Gold"))
                    .orderBy(field("id").asc()));
            for (var row : rows) config.put(row.getString("k"), row.getString("v"));
            if (!"0".equals(config.get("firstBlood"))) {
                wallet.put("welcomeCards", config.getOrDefault("giftOfPlayerFirstLogin", "0"));
                wallet.put("welcomeGold", config.getOrDefault("giftOfPlayerFirstLogin2Gold", "0"));
            }
        }
        return wallet;
    }

    public void adjust(long uid, int delta) {
        long next = (long) balance(uid) + delta;
        if (next < 0 || next > Integer.MAX_VALUE) throw new InfServerException("1", "房卡余额不足或超限");
        db.update("t_user", Row.of("card_count", next), field("userid").eq(uid));
    }
}
