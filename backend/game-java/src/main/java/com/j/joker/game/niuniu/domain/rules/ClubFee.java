package com.j.joker.game.niuniu.domain.rules;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

/** 俱乐部模板约定的百分比、固定积分和区间收费。所有计算结果均为百分之一积分。 */
public record ClubFee(int mode, BigDecimal profit, long threshold, int winners, boolean share,
                      int additional, boolean partnerFunded, Map<Long,Integer> tiers, List<Tier> ranges,
                      int startCost, boolean firstOnly, int upRate, int downRate) {
    public record Tier(long start, long end, int fee) {}
    public boolean hasTableCharges() { return startCost > 0 || upRate > 0 || downRate > 0; }
    public record Charge(int base, int additional) { public long total() { return (long)base + additional; } }
    public record Plan(Map<Integer,Charge> charges, Map<Integer,Integer> attribution) {
        public long total() { return charges.values().stream().mapToLong(Charge::total).sum(); }
    }
    public boolean enabled() { return profit.signum() > 0 || !ranges.isEmpty() || additional > 0; }
    private static Object unwrapOption(Map<String,Object> m, String key) {
        Object value = m.get(key);
        if (value instanceof Map<?,?> option) value = option.get("optionValue");
        return value;
    }
    private static BigDecimal number(Map<String,Object> m, String key, int fallback) {
        Object value = unwrapOption(m, key);
        if (value == null || value.toString().isBlank()) return BigDecimal.valueOf(fallback);
        String text = value.toString().trim();
        if (text.length() > 32) throw new IllegalArgumentException("俱乐部收费数值长度超限");
        BigDecimal parsed = new BigDecimal(text);
        if (parsed.scale() > 6 || parsed.precision() > 18) throw new IllegalArgumentException("俱乐部收费数值精度超限");
        return parsed.stripTrailingZeros();
    }
    private static int exactInt(BigDecimal value, String message) {
        try {
            return value.intValueExact();
        } catch (ArithmeticException ex) {
            throw new IllegalArgumentException(message, ex);
        }
    }
    public static ClubFee from(Map<String,Object> rules) {
        int mode = exactInt(number(rules,"rateOrConstant",1), "俱乐部收费模式无效");
        var profit = number(rules,"profit",0);
        int winners = exactInt(number(rules,"profitType",0), "赢家名额无效");
        int sharing = exactInt(number(rules,"oneOrAll",2), "分摊方式无效");
        int threshold = exactInt(number(rules,"profitLimit",5000), "起扣阈值无效");
        int extra = exactInt(number(rules,"additionalPoint",0), "额外赠分无效");
        if (mode < 1 || mode > 3 || profit.signum() < 0
                || (mode == 1 && profit.compareTo(BigDecimal.valueOf(100)) > 0)
                || profit.compareTo(BigDecimal.valueOf(10_000_000)) > 0
                || winners < 0 || winners > 3 || sharing < 1 || sharing > 2 || threshold < 0 || extra < 0)
            throw new IllegalArgumentException("俱乐部收费模板无效");
        Map<Long,Integer> tiers = new TreeMap<>();
        List<Tier> parsedRanges = new ArrayList<>();
        Object rawObj = unwrapOption(rules, "secConstant");
        String raw = Objects.toString(rawObj, "").trim();
        if (mode == 3 && !raw.isEmpty()) {
            for (String item : raw.split(",")) {
                String[] fields = item.trim().split("-");
                if (fields.length != 3) throw new IllegalArgumentException("区间须填写起点、终点和金额");
                long start = Long.parseLong(fields[0].trim()), end = Long.parseLong(fields[1].trim());
                int fee = Integer.parseInt(fields[2].trim());
                if (start < 0 || end < start || fee < 0 || tiers.put(start, fee) != null)
                    throw new IllegalArgumentException("俱乐部区间重叠或金额无效");
                parsedRanges.add(new Tier(start, end, fee));
            }
            parsedRanges.sort(Comparator.comparingLong(Tier::start));
            for (int i = 1; i < parsedRanges.size(); i++) {
                if (parsedRanges.get(i - 1).end() >= parsedRanges.get(i).start()) {
                    throw new IllegalArgumentException("俱乐部区间重叠或金额无效");
                }
            }
        }
        Object srcObj = unwrapOption(rules, "additional_point_from");
        String source = srcObj == null || srcObj.toString().isBlank() ? "0" : srcObj.toString().trim();
        boolean partner = switch (source) {
            case "1", "partner" -> true;
            case "0", "player" -> false;
            default -> throw new IllegalArgumentException("额外赠分来源无效");
        };
        int start = exactInt(number(rules, "startCost", 0), "开局台费无效");
        int once = exactInt(number(rules, "startCostOneOrAll", 0), "台费周期无效");
        int up = exactInt(number(rules, "upBankWater", 0), "上庄费率无效");
        int down = exactInt(number(rules, "downBankWater", 0), "下庄费率无效");
        if (start < 0 || once < 0 || once > 1 || up < 0 || up > 100 || down < 0 || down > 100)
            throw new IllegalArgumentException("台费或上下庄费率无效");
        return new ClubFee(mode, profit, threshold, winners, sharing == 2, extra, partner,
                Map.copyOf(tiers), List.copyOf(parsedRanges), start, once == 1, up, down);
    }
    public Plan calculate(Map<Integer,Long> scores, Map<Integer,Long> balances) {
        var charges = new TreeMap<Integer,Charge>();
        var attribution = new TreeMap<Integer,Integer>();
        var ranked = scores.entrySet().stream().sorted(Map.Entry.<Integer,Long>comparingByValue().reversed()
                .thenComparing(Map.Entry.comparingByKey())).toList();
        long previous = Long.MAX_VALUE, totalBase = 0;
        int rank = 0;
        for (var entry : ranked) {
            long score = entry.getValue();
            if (score <= 0 || score < threshold || winners > 0 && rank >= winners && score < previous) break;
            previous = score;
            rank++;
            long limit = Math.max(0L, Math.min(score, balances.getOrDefault(entry.getKey(),0L)));
            BigDecimal rate = switch (mode) {
                case 1 -> BigDecimal.valueOf(score).multiply(profit).movePointLeft(2);
                case 2 -> profit.movePointRight(2);
                default -> BigDecimal.valueOf(ranges.stream()
                        .filter(t -> score >= t.start() && score <= t.end())
                        .findFirst().map(Tier::fee).orElse(0));
            };
            int base = rate.min(BigDecimal.valueOf(limit)).setScale(0,RoundingMode.DOWN).intValueExact();
            int extra = partnerFunded ? 0 : (int)Math.min(additional,limit - base);
            if (base + (long)extra == 0) continue;
            charges.put(entry.getKey(), new Charge(base,extra));
            totalBase += base;
            if (base > 0) attribution.put(entry.getKey(),base);
        }
        // 平摊的是用于代理分成的贡献额，玩家仍按自己的胜分承担费用。
        // 合伙人承担时，从本次基础费用中划出一次额外赠分，剩余贡献按全桌平摊。
        long allocation = partnerFunded ? Math.min(additional, totalBase) : 0;
        if (allocation > 0) {
            totalBase -= allocation;
            long left = allocation;
            for (var winner : ranked) {
                var charge = charges.get(winner.getKey());
                if (charge == null) continue;
                int split = (int)Math.min(left, charge.base());
                charges.put(winner.getKey(), new Charge(charge.base() - split, split));
                left -= split;
                if (left == 0) break;
            }
            attribution.clear();
        }
        if ((share || allocation > 0) && totalBase > 0) {
            attribution.clear();
            int each = Math.toIntExact(totalBase / scores.size());
            for (int uid : scores.keySet()) attribution.put(uid,each);
            attribution.merge(ranked.getFirst().getKey(), (int)(totalBase % scores.size()), Math::addExact);
        }
        return new Plan(Map.copyOf(charges),Map.copyOf(attribution));
    }
}
