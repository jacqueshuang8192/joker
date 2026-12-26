package com.j.joker.club;

import static com.j.joker.club.ClubRoster.require;
import static com.j.joker.datasource.FlexStore.field;
import static com.j.joker.datasource.FlexStore.select;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.j.joker.datasource.FlexStore;
import com.j.joker.mapper.ClubManagementMapper;
import java.math.BigDecimal;
import java.util.*;

final class ClubDistributions {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final FlexStore db;
    private final ClubManagementMapper queries;

    ClubDistributions(FlexStore db, ClubManagementMapper queries) {
        this.queries = queries;
        this.db = db;
    }

    record Amount(int base, int extra) {}

    record Option(
            int configId,
            int myFixedProfit,
            int superFixedProfit,
            int isDefault,
            int myFixedMaxProfit,
            int superFixedMaxProfit) {}

    private String option(JsonNode config, String key, String fallback) {
        JsonNode n = config.path(key);
        if (n.isObject()) n = n.path("optionValue");
        String text = n.asText("").trim();
        return text.isEmpty() ? fallback : text;
    }

    private BigDecimal number(JsonNode config, String key, int fallback) {
        return new BigDecimal(option(config, key, Integer.toString(fallback)));
    }

    private Amount limits(String config) {
        try {
            var fields = JSON.readTree(config == null || config.isBlank() ? "{}" : config);
            int mode = number(fields, "rateOrConstant", 1).intValueExact();
            var rate = number(fields, "profit", 0);
            int base = 0;
            if (mode == 2) base = rate.movePointRight(2).intValueExact();
            else if (mode == 1 && rate.signum() > 0) base = Integer.MAX_VALUE;
            else if (mode == 3) {
                for (String tier : option(fields, "secConstant", "").split(",")) {
                    if (!tier.isBlank())
                        base = Math.max(base, Integer.parseInt(tier.split("-")[2]));
                }
            }
            return new Amount(
                    Math.max(base, 0),
                    Math.max(number(fields, "additionalPoint", 0).intValueExact(), 0));
        } catch (Exception invalid) {
            throw new com.j.joker.utils.InfServerException("1", "玩法收费模板格式无效");
        }
    }

    private Map<Integer, Amount> activeLimits(ClubRoster roster) {
        var limits = new LinkedHashMap<Integer, Amount>();
        for (var row : db.rows(select("t_group_gameconfig", "id", "level", "config")
                .where(field("group_id").eq(roster.club())).and(field("status").eq(1)).orderBy(field("id").asc()))) {
            int configId = row.getInt("id");
            int level = row.getInt("level", 302);
            try {
                limits.put(configId, limits(row.getString("config")));
            } catch (com.j.joker.utils.InfServerException invalid) {
                if (level == 302) throw invalid;
                org.slf4j.LoggerFactory.getLogger(ClubDistributions.class)
                        .warn("跳过非牛牛历史玩法收费模板 id={} level={}", configId, level);
            }
        }
        return limits;
    }

    Map<Integer, Option> options(ClubRoster roster, int target) {
        roster.partner(target);
        var limits = activeLimits(roster);
        var shares = new HashMap<Integer, Map<Integer, Amount>>();
        for (var row : db.rows(select("joker_club_distribution", "config_id", "uid", "fixed_share", "extra_share")
                .where(field("club_id").eq(roster.club())))) {
            shares.computeIfAbsent(row.getInt("config_id"), k -> new HashMap<>())
                    .put(row.getInt("uid"), new Amount(row.getInt("fixed_share"), row.getInt("extra_share")));
        }
        var result = new LinkedHashMap<Integer, Option>();
        for (var e : limits.entrySet()) {
            var configShares = shares.getOrDefault(e.getKey(), Map.of());
            int base = e.getValue().base(),
                    extra = e.getValue().extra(),
                    parent = roster.member(target).parent();
            var seen = new HashSet<Integer>();
            while (parent != roster.owner()
                    && parent > 0
                    && seen.add(parent)
                    && roster.members().containsKey(parent)) {
                var cap = configShares.get(parent);
                if (cap != null) {
                    base = Math.min(base, cap.base());
                    extra = Math.min(extra, cap.extra());
                } else {
                    // 沿用百分比的团队，其下级只能继续分配本团队实际可得的基础份额。
                    int inherited =
                            (int)
                                    ((long) e.getValue().base()
                                            * roster.member(parent).percent()
                                            / 100);
                    base = Math.min(base, inherited);
                    extra = 0;
                }
                parent = roster.member(parent).parent();
            }
            var share = configShares.get(target);
            result.put(
                    e.getKey(),
                    new Option(
                            e.getKey(),
                            share == null ? 0 : Math.min(share.base(), base),
                            share == null ? 0 : Math.min(share.extra(), extra),
                            share == null ? 1 : 0,
                            base,
                            extra));
        }
        return result;
    }

    void change(ClubRoster roster, int target, String encoded, boolean special) {
        var options = options(roster, target);
        var templateLimits = activeLimits(roster);
        require(encoded != null && encoded.length() <= 65535 && !encoded.isBlank(), "请先选择玩法");
        var seen = new HashSet<Integer>();
        try {
            for (String item : encoded.split(",", -1)) {
                if (item.isEmpty()) continue;
                var fields = item.split("-", -1);
                require(fields.length == (special ? 4 : 3), "分成参数格式无效");
                int id = Integer.parseInt(fields[0]);
                var o = options.get(id);
                require(o != null && seen.add(id), "玩法不存在或重复");
                int base = Integer.parseInt(fields[1]), inherit = Integer.parseInt(fields[2]);
                int extra = special ? Integer.parseInt(fields[3]) : o.superFixedProfit();
                require(inherit == 0 || inherit == 1, "默认模式参数无效");
                require(
                        base >= 0
                                && base <= o.myFixedMaxProfit()
                                && extra >= 0
                                && extra <= o.superFixedMaxProfit(),
                        "固定分成超过可分余额");
                if (inherit == 1) {
                    // 恢复默认比例前，先校验下级合伙人已有固定分成不超过回退后的有效基础上限与 0 附加分成
                    var template = templateLimits.get(id);
                    int inheritedBase = template == null
                            ? 0
                            : Math.min(o.myFixedMaxProfit(),
                                    (int) ((long) template.base() * roster.member(target).percent() / 100));
                    verifyDescendantCaps(roster, id, target, inheritedBase, 0);
                    db.delete("joker_club_distribution", field("club_id").eq(roster.club())
                            .and(field("config_id").eq(id)).and(field("uid").eq(target)));
                } else {
                    // 校验下级合伙人已有固定分成不超过本次下调后的新上限，避免库中残留超额子配置
                    verifyDescendantCaps(roster, id, target, base, extra);
                    queries.setShare(roster.club(), id, target, base, extra);
                }
            }
        } catch (NumberFormatException invalid) {
            throw new com.j.joker.utils.InfServerException("1", "固定分成须为整数");
        }
        require(!seen.isEmpty(), "请选择玩法");
    }

    private void verifyDescendantCaps(ClubRoster roster, int configId, int target, int newBase, int newExtra) {
        for (var row : db.rows(select("joker_club_distribution", "uid", "fixed_share", "extra_share")
                .where(field("club_id").eq(roster.club())).and(field("config_id").eq(configId)))) {
            int childUid = row.getInt("uid");
            if (childUid == target || !roster.members().containsKey(childUid)) continue;
            if (isDescendant(roster, childUid, target)) {
                require(row.getInt("fixed_share") <= newBase && row.getInt("extra_share") <= newExtra,
                        "存在下级合伙人固定分成高于新上限，请先调低下级分成");
            }
        }
    }

    /** 调配成员至新上级合伙人前，校验被迁移子树中所有合伙人的固定分成不超过新上级在各启用玩法下的有效上限。 */
    void verifySubtreeCapsUnderParent(ClubRoster roster, int newParentUid, Set<Integer> movedPartnerUids) {
        if (movedPartnerUids == null || movedPartnerUids.isEmpty() || newParentUid == roster.owner()) return;
        var limits = new LinkedHashMap<Integer, Amount>();
        for (var row : db.rows(select("t_group_gameconfig", "id", "level", "config")
                .where(field("group_id").eq(roster.club())).and(field("status").eq(1)).orderBy(field("id").asc()))) {
            int configId = row.getInt("id");
            int level = row.getInt("level", 302);
            try {
                limits.put(configId, limits(row.getString("config")));
            } catch (com.j.joker.utils.InfServerException invalid) {
                if (level == 302) throw invalid;
            }
        }
        if (limits.isEmpty()) return;
        var shares = new HashMap<Integer, Map<Integer, Amount>>();
        for (var row : db.rows(select("joker_club_distribution", "config_id", "uid", "fixed_share", "extra_share")
                .where(field("club_id").eq(roster.club())))) {
            shares.computeIfAbsent(row.getInt("config_id"), k -> new HashMap<>())
                    .put(row.getInt("uid"), new Amount(row.getInt("fixed_share"), row.getInt("extra_share")));
        }
        for (var e : limits.entrySet()) {
            var configShares = shares.getOrDefault(e.getKey(), Map.of());
            int capBase = e.getValue().base();
            int capExtra = e.getValue().extra();
            int cur = newParentUid;
            var seen = new HashSet<Integer>();
            while (cur != roster.owner() && cur > 0 && seen.add(cur) && roster.members().containsKey(cur)) {
                var cap = configShares.get(cur);
                if (cap != null) {
                    capBase = Math.min(capBase, cap.base());
                    capExtra = Math.min(capExtra, cap.extra());
                } else {
                    int inherited = (int) ((long) e.getValue().base() * roster.member(cur).percent() / 100);
                    capBase = Math.min(capBase, inherited);
                    capExtra = 0;
                }
                cur = roster.member(cur).parent();
            }
            for (int movedUid : movedPartnerUids) {
                var movedShare = configShares.get(movedUid);
                if (movedShare != null) {
                    require(movedShare.base() <= capBase && movedShare.extra() <= capExtra,
                            "待调配合伙人固定分成高于新上级上限，请先下调其固定分成");
                }
            }
        }
    }

    private static boolean isDescendant(ClubRoster roster, int uid, int ancestor) {
        int cur = roster.member(uid).parent();
        var visited = new HashSet<Integer>();
        while (cur > 0 && cur != roster.owner() && visited.add(cur) && roster.members().containsKey(cur)) {
            if (cur == ancestor) return true;
            cur = roster.member(cur).parent();
        }
        return false;
    }
}
