package com.j.joker.club;

import static com.j.joker.club.ClubRoster.require;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.util.*;

final class ClubDistributions {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final JdbcTemplate db;

    ClubDistributions(JdbcTemplate db) {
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

    Map<Integer, Option> options(ClubRoster roster, int target) {
        roster.partner(target);
        var limits = new LinkedHashMap<Integer, Amount>();
        db.query(
                "SELECT id,config FROM t_group_gameconfig WHERE group_id=? AND status=1 ORDER BY"
                        + " id",
                rs -> {
                    limits.put(rs.getInt(1), limits(rs.getString(2)));
                },
                roster.club());
        var shares = new HashMap<Integer, Map<Integer, Amount>>();
        db.query(
                "SELECT config_id,uid,fixed_share,extra_share FROM joker_club_distribution WHERE"
                        + " club_id=?",
                rs -> {
                    shares.computeIfAbsent(rs.getInt(1), k -> new HashMap<>())
                            .put(rs.getInt(2), new Amount(rs.getInt(3), rs.getInt(4)));
                },
                roster.club());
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
                if (inherit == 1)
                    db.update(
                            "DELETE FROM joker_club_distribution WHERE club_id=? AND config_id=?"
                                    + " AND uid=?",
                            roster.club(),
                            id,
                            target);
                else
                    db.update(
                            """
INSERT INTO joker_club_distribution(club_id,config_id,uid,fixed_share,extra_share) VALUES(?,?,?,?,?)
ON DUPLICATE KEY UPDATE fixed_share=VALUES(fixed_share),extra_share=VALUES(extra_share)
""",
                            roster.club(),
                            id,
                            target,
                            base,
                            extra);
            }
        } catch (NumberFormatException invalid) {
            throw new com.j.joker.utils.InfServerException("1", "固定分成须为整数");
        }
        require(!seen.isEmpty(), "请选择玩法");
    }
}
