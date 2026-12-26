package com.j.joker.game;

import static com.j.joker.game.GameSql.*;
import static com.mybatisflex.core.query.QueryMethods.coalesce;
import static com.mybatisflex.core.query.QueryMethods.count;
import static com.mybatisflex.core.query.QueryMethods.currentDate;
import static com.mybatisflex.core.query.QueryMethods.date;
import static com.mybatisflex.core.query.QueryMethods.now;

import com.j.joker.game.niuniu.util.Json;
import com.mybatisflex.core.query.QueryColumn;
import com.mybatisflex.core.query.QueryCondition;
import com.mybatisflex.core.query.QueryWrapper;
import com.mybatisflex.core.row.Row;

import redis.clients.jedis.Jedis;

import java.sql.*;
import java.util.*;

/** 大厅的存取、转赠和领取在 data 的同一 SQL 事务内核对资格并保存回执。 */
record HallWallet(Connection db, Jedis redis, String shard, int uid, List<String> migratedCardKeys) {
    HallWallet(Connection db, Jedis redis, String shard, int uid) {
        this(db, redis, shard, uid, new ArrayList<>());
    }

    private static void require(boolean test, String message) {
        if (!test) throw new IllegalArgumentException(message);
    }

    private String value(QueryWrapper query) throws SQLException {
        try (var q = prepare(db, query);
                var rows = q.executeQuery()) {
            return rows.next() ? rows.getString(1) : null;
        }
    }

    private long number(QueryWrapper query) throws SQLException {
        var next = value(query);
        return (next == null || next.isBlank()) ? 0L : Long.parseLong(next.trim());
    }

    private long countRows(String table, QueryCondition condition) throws SQLException {
        return number(QueryWrapper.create().select(count()).from(table).where(condition));
    }

    private String setting(String key) throws SQLException {
        return value(
                select("t_config", "v")
                        .where(field("k").eq(key))
                        .orderBy(field("id").desc())
                        .limit(1));
    }

    private int config(String key) throws SQLException {
        String raw = setting(key);
        return (raw == null || raw.isBlank()) ? 0 : Math.toIntExact(Long.parseLong(raw.trim()));
    }

    private static QueryCondition player(int id) {
        return field("userid").eq(id);
    }

    private static QueryColumn zeroIfMissing(String name) {
        return coalesce(field(name), com.mybatisflex.core.query.QueryMethods.number(0));
    }

    private void lock(int id) throws SQLException {
        require(
                id > 0
                        && number(
                                        select("t_user", "userid")
                                                .where(player(id))
                                                .and(field("deprecated").eq(0))
                                                .forUpdate())
                                == id,
                "玩家不存在");
    }

    private void ensureShardRow() throws SQLException {
        if (countRows(shard, field("mid").eq(uid)) == 0) {
            insert(db, shard, Row.of("mid", uid));
        }
    }

    private void cards(int id, int delta) throws SQLException {
        if (delta == 0) return;
        if (number(select("t_user", "joker_card_sql").where(player(id))) == 0) {
            String cached = redis.hget("PLAYER_ROOM_CARD", Integer.toString(id));
            Long sanitizedCached = null;
            if (cached != null && !cached.isBlank()) {
                try {
                    sanitizedCached = Math.clamp(Long.parseLong(cached.trim()), 0L, (long) Integer.MAX_VALUE);
                } catch (NumberFormatException ignored) {
                    sanitizedCached = null;
                }
            }
            update(
                    db,
                    "t_user",
                    Row.of("card_count", sanitizedCached == null ? zeroIfMissing("card_count") : sanitizedCached)
                            .set("joker_card_sql", 1),
                    player(id));
        }
        var current = zeroIfMissing("card_count");
        var guard = delta > 0
                ? player(id).and(current.ge(0)).and(current.le(Integer.MAX_VALUE - delta))
                : player(id).and(current.ge(-(long) delta));
        require(
                update(
                                db,
                                "t_user",
                                Row.of("card_count", current.add(delta)),
                                guard)
                        == 1,
                "房卡余额不足或超限");
        // 仅记录待清理的旧缓存键；待 SQL 事务真正 commit 成功后由调用方统一 HDEL，避免回滚时丢失存量房卡。
        migratedCardKeys.add(Integer.toString(id));
    }

    private void coins(int delta) throws SQLException {
        if (delta == 0) return;
        if (delta > 0) ensureShardRow();
        var current = zeroIfMissing("money");
        QueryCondition guard;
        if (delta > 0) {
            long maxMoney = GiftLedger.moneyColumnLimit(db, shard);
            require(delta <= maxMoney, "金币余额不足或超限");
            guard = field("mid").eq(uid).and(current.ge(0L)).and(current.le(maxMoney - delta));
        } else {
            guard = field("mid").eq(uid).and(current.ge(-(long) delta));
        }
        require(
                update(
                                db,
                                shard,
                                Row.of("money", current.add(delta)),
                                guard)
                        == 1,
                "金币余额不足或超限");
    }

    /** 校验推荐人绑定链不存在环路，防止双向或多级循环互绑刷取推荐房卡。 */
    private void ensureNoPromoterCycle(int promoter) throws SQLException {
        Set<Long> visited = new HashSet<>();
        long cur = promoter;
        int hop = 0;
        while (hop < 32 && cur > 0) {
            require(cur != uid, "不可与已绑定自己的下级互相绑定");
            require(visited.add(cur), "推荐关系链存在异常环路，无法绑定");
            String next = value(select("t_yaoqing_bangding", "promoter_id")
                    .where(field("user_id").eq(cur)).limit(1));
            if (next == null || next.isBlank()) return;
            try {
                cur = Long.parseLong(next.trim());
            } catch (NumberFormatException ignored) {
                return;
            }
            hop++;
        }
        require(cur <= 0, "推荐关系链层级超限，无法绑定");
    }

    private Map<String, Object> reward(int card, int gold, int type, int agent)
            throws SQLException {
        require(card >= 0 && gold >= 0 && (card > 0 || gold > 0), "当前未配置领取奖励");
        cards(uid, card);
        coins(gold);
        insert(
                db,
                "t_player_sharegift_record",
                Row.of("player_id", uid)
                        .set("card_cound", card)
                        .set("gold_cound", gold)
                        .set("type", type)
                        .set("agent_id", agent)
                        .set("create_time", now()));
        return Map.of("msg", "领取成功", "cardCount", card, "goldCount", gold);
    }

    Map<String, Object> execute(int action, int a, int b, String key, boolean depositBlocked)
            throws SQLException {
        boolean paired = action == 3 || action == 7 || action == 8;
        if (paired) {
            require(a != uid, "双方玩家不能相同");
            lock(Math.min(uid, a));
            lock(Math.max(uid, a));
        } else lock(uid);
        String kind =
                switch (action) {
                    case 0, 1 -> "vault";
                    case 2 -> "commission";
                    case 3 -> "roomCardGift";
                    case 4 -> "welcome";
                    case 5 -> "dailyShare";
                    case 6 -> "task";
                    case 7 -> "bindPromoter";
                    case 8 -> "promoterReward";
                    case 9 -> "paidOrderGold";
                    default -> throw new IllegalArgumentException("未知业务类型");
                };
        String day = value(QueryWrapper.create().select(currentDate()));
        String id =
                switch (action) {
                    case 4, 7 -> "once";
                    case 5 -> day;
                    case 6 -> a + "-" + b + (a == 6 ? "-" + day : "");
                    case 8 -> "" + a;
                    default -> key;
                };
        String signature = action + "/" + a + "/" + b;
        var receipt =
                field("uid").eq(uid).and(field("action").eq(kind)).and(field("request_id").eq(id));
        String prior = value(select("joker_hall_receipt", "arguments").where(receipt));
        if (prior != null) {
            require(prior.equals(signature), "请求编号已用于其他操作");
            return Json.parseObject(value(select("joker_hall_receipt", "result").where(receipt)));
        }
        require(!depositBlocked, "请先退出当前牌桌");
        Map<String, Object> result =
                switch (action) {
                    case 0, 1, 2 -> savings(action, a);
                    case 3 -> {
                        require(b > 0, "房卡数量无效");
                        cards(uid, -b);
                        cards(a, b);
                        try (var gift =
                                mapped(
                                        db,
                                        "com.j.joker.game.HallWallet.recordCardGift",
                                        Map.of("uid", uid, "recipient", a, "cards", b))) {
                            gift.executeUpdate();
                        }
                        yield Map.of("userId", a, "count", b);
                    }
                    case 9 -> {
                        require(a > 0, "充值数量无效");
                        coins(a);
                        yield Map.of("count", a);
                    }
                    case 4 -> {
                        require(
                                number(select("t_user", "first_login").where(player(uid))) == 0,
                                "首次登录奖励已领取");
                        require(!"0".equals(setting("firstBlood")), "首登奖励未开放");
                        var gift =
                                reward(
                                        config("giftOfPlayerFirstLogin"),
                                        config("giftOfPlayerFirstLogin2Gold"),
                                        4,
                                        1);
                        update(db, "t_user", Row.of("first_login", 1), player(uid));
                        yield gift;
                    }
                    case 5 -> daily();
                    case 6 -> task(a, b);
                    case 7 -> {
                        require(
                                countRows("t_yaoqing_bangding", field("user_id").eq(uid)) == 0
                                        && number(select("t_user", "is_yaoqing").where(player(uid)))
                                                == 0,
                                "已绑定推荐人");
                        ensureNoPromoterCycle(a);
                        try (var bind =
                                mapped(
                                        db,
                                        "com.j.joker.game.HallWallet.bindPromoter",
                                        Map.of("uid", uid, "promoter", a))) {
                            bind.executeUpdate();
                        }
                        update(db, "t_user", Row.of("is_yaoqing", 1), player(uid));
                        int count = config("bindPromoterSendCard");
                        require(count >= 0, "推荐奖励无效");
                        cards(uid, count);
                        yield Map.of("promoterId", a, "cardCount", count);
                    }
                    case 8 -> {
                        require(
                                update(
                                                db,
                                                "t_yaoqing_bangding",
                                                Row.of("is_getRoomcard", 1),
                                                field("promoter_id")
                                                        .eq(uid)
                                                        .and(field("user_id").eq(a))
                                                        .and(zeroIfMissing("is_getRoomcard").eq(0)))
                                        == 1,
                                "没有可领取的该玩家推荐奖励");
                        int count = config("bindPromoterSendCard");
                        require(count > 0, "当前未配置推荐奖励");
                        cards(uid, count);
                        update(
                                db,
                                "t_user",
                                Row.of(
                                        "yaoqing_roomcards",
                                        zeroIfMissing("yaoqing_roomcards").add(count)),
                                player(uid));
                        long total =
                                number(select("t_user", "yaoqing_roomcards").where(player(uid)));
                        yield Map.of("cardCount", count, "userId", a, "referralTotal", total);
                    }
                    default -> throw new IllegalStateException();
                };
        insert(
                db,
                "joker_hall_receipt",
                Row.of("uid", uid)
                        .set("action", kind)
                        .set("request_id", id)
                        .set("arguments", signature)
                        .set("result", Json.write(result)));
        return result;
    }

    private Map<String, Object> savings(int action, int count) throws SQLException {
        require(count > 0, "请输入正整数");
        if (action == 2) {
            require(
                    update(
                                    db,
                                    "t_user",
                                    Row.of("gift_gold", field("gift_gold").subtract(count)),
                                    player(uid).and(field("gift_gold").ge(count)))
                            == 1,
                    "可领取收益不足");
            coins(count);
        } else {
            if (action == 0) ensureShardRow();
            int delta = action == 0 ? count : -count;
            var currentVault = zeroIfMissing("money_repository");
            QueryCondition vaultGuard;
            if (delta > 0) {
                long maxVault = GiftLedger.columnLimit(db, shard, "money_repository");
                require(delta <= maxVault, "保险柜余额超限或账户未就绪");
                vaultGuard = field("mid").eq(uid).and(currentVault.ge(0L)).and(currentVault.le(maxVault - delta));
            } else {
                vaultGuard = field("mid").eq(uid).and(currentVault.ge(-(long) delta));
            }
            require(
                    update(
                                    db,
                                    shard,
                                    Row.of("money_repository", currentVault.add(delta)),
                                    vaultGuard)
                            == 1,
                    action == 0 ? "保险柜余额超限或账户未就绪" : "仓库余额不足");
            coins(-delta);
        }
        insert(
                db,
                "repository_access_record",
                Row.of("player_id", uid)
                        .set("type", action == 2 ? 3 : action)
                        .set("gold_count", count)
                        .set("create_time", now()));
        return Map.of("msg", "操作成功", "count", count);
    }

    private long claimedToday(int type) throws SQLException {
        return countRows(
                "t_player_sharegift_record",
                field("player_id")
                        .eq(uid)
                        .and(field("type").eq(type))
                        .and(field("create_time").ge(currentDate())));
    }

    private Map<String, Object> daily() throws SQLException {
        require(
                claimedToday(1) == 0
                        && countRows(
                                        "t_user",
                                        player(uid).and(date(field("birthday")).eq(currentDate())))
                                == 0,
                "今天已领取");
        int agent = Math.toIntExact(number(select("t_user", "agent_id").where(player(uid))));
        boolean sponsored =
                agent > 0
                        && number(select("ims_tpuser", "is_share").where(field("id").eq(agent)))
                                == 1;
        int card = config(sponsored ? "sharSendCardEveryDay4Agent" : "sharSendCardEveryDay");
        int gold = config(sponsored ? "sharSendGoldEveryDay4Agent" : "sharSendGoldEveryDay");
        var result = reward(card, gold, 1, sponsored ? agent : 1);
        if (sponsored)
            update(
                    db,
                    "ims_tpuser",
                    Row.of("usegold_share", zeroIfMissing("usegold_share").add(gold)),
                    field("id").eq(agent));
        update(
                db,
                "t_user",
                Row.of("birthday", now()).set("gift_times", zeroIfMissing("gift_times").add(1)),
                player(uid));
        return result;
    }

    private Map<String, Object> task(int task, int stage) throws SQLException {
        require(
                Set.of(4, 5, 6).contains(task) && stage >= 0 && (task == 5 || stage == 0),
                "任务编号无效");
        var active =
                field("task_id")
                        .eq(task)
                        .and(field("squence").eq(stage))
                        .and(field("parent_id").gt(0))
                        .and(field("status").eq(1));
        String gift = value(select("t_task", "gift").where(active));
        require(gift != null, "任务未开放");
        int term = Math.toIntExact(number(select("t_task", "task_term").where(active)));
        String progress = "t_player_task" + Math.floorMod(uid, 10);
        var stageFilter =
                field("player_id")
                        .eq(uid)
                        .and(field("task_id").eq(task))
                        .and(field("squence").eq(stage));
        if (task != 6)
            require(
                    countRows(progress, stageFilter.clone().and(field("status").eq(1))) == 0,
                    "奖励已领取");
        Map<String, Object> result;
        if (task == 4) {
            long boundByAgent = countRows("t_user", field("agent_id").eq(uid));
            long boundByInvite = countRows("t_yaoqing_bangding", field("promoter_id").eq(uid));
            require(Math.max(boundByAgent, boundByInvite) >= term, "尚未达到绑定人数");
            result = Map.of("msg", "已完成绑定任务");
        } else if (task == 5) {
            require(
                    number(select("t_user", "recharge_gold").where(player(uid))) >= term,
                    "尚未达到充值条件");
            result = reward(0, Integer.parseInt(gift.trim()), 6, 1);
        } else {
            require(claimedToday(8) == 0, "今天已领取");
            var v = Json.parseObject(gift.trim());
            result =
                    reward(
                            Integer.parseInt(String.valueOf(v.getOrDefault("roomCard", 0)).trim()),
                            Integer.parseInt(String.valueOf(v.getOrDefault("gold", 0)).trim()),
                            8,
                            1);
        }
        if (countRows(progress, stageFilter) == 0) {
            insert(
                    db,
                    progress,
                    Row.of("player_id", uid)
                            .set("task_id", task)
                            .set("squence", stage)
                            .set("status", 1));
        } else {
            update(db, progress, Row.of("status", 1), stageFilter);
        }
        return result;
    }
}
