package com.j.joker.game.niuniu.domain.card;

import com.j.joker.game.niuniu.domain.rules.GameConfig;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 牛牛牌型判定与比牌。
 *
 * <p>房间配置决定启用哪些特殊牌型。
 */
public final class CardLogic {

    private CardLogic() {
    }

    public static final Comparator<Card> BY_RANK_THEN_SUIT =
            Comparator.comparingInt(Card::rank).thenComparingInt(c -> c.suit().code());

    public static List<Card> sorted(List<Card> hand) {
        List<Card> copy = new ArrayList<>(hand);
        copy.sort(BY_RANK_THEN_SUIT);
        return copy;
    }

    public static int sum(List<Card> cards) {
        int s = 0;
        for (Card c : cards) {
            s += c.logicValue();
        }
        return s;
    }

    /**
     * 评估一手牌。{@code cfg} 决定特殊牌型开关与“无花牛牛/癞子”玩法。
     */
    public static HandResult evaluate(List<Card> hand, GameConfig cfg) {
        if (hand == null || hand.size() < 3) {
            throw new IllegalArgumentException("手牌不足: " + hand);
        }
        List<Card> cards = sorted(hand);
        int total = sum(cards);

        if (cfg != null && cfg.isLeperEnabled() && cards.stream().anyMatch(c -> c.suit() == Suit.LAI_ZI)) {
            if (cards.size() != 5) throw new IllegalArgumentException("癞子牌型需要五张手牌");
            return evaluateWithLeper(cards, cfg);
        }

        CardType special = detectSpecial(cards, total, cfg);
        if (special != null) {
            return new HandResult(cards, special, List.of(), total, 0);
        }

        HandResult normal = detectNormalNiu(cards);
        if (cfg != null && cfg.isNoFlowerNiu()) {
            // 无花牛牛：普通牌型与金牌牛取较大者（cardLogic.lua:138–155）
            HandResult gold = detectGoldNiu(cards);
            if (gold != null && gold.type() != CardType.WU_NIU
                    && (normal == null || gold.type().strength() > normal.type().strength())) {
                return gold;
            }
        }
        return normal != null ? normal : new HandResult(cards, CardType.WU_NIU, List.of(), total, 0);
    }

    /** 不带特殊牌型开关的默认评估（所有特殊牌型开启）。 */
    public static HandResult evaluate(List<Card> hand) {
        return evaluate(hand, GameConfig.builder().build());
    }

    private static CardType detectSpecial(List<Card> cards, int total, GameConfig cfg) {
        if (allowed(cfg, 8) && isSameSuit(cards) && isStraight(cards)) {
            return CardType.TONG_HUA_SHUN;
        }
        // 部署镜像的 DouNiuServerGroup_new 保留四十大的编号，普通房的 countfan 没有这个分支。
        if (allowed(cfg, 6) && total <= 10 && cards.stream().allMatch(c -> c.value() <= 5)) {
            return CardType.WU_XIAO;
        }
        if (allowed(cfg, 5) && isFourOfKind(cards)) {
            return CardType.SI_ZHA;
        }
        if (allowed(cfg, 4) && isFullHouse(cards)) {
            return CardType.HU_LU;
        }
        if (allowed(cfg, 3) && isSameSuit(cards)) {
            return CardType.TONG_HUA;
        }
        if (allowed(cfg, 2) && isAllFace(cards)) {
            return CardType.WU_HUA;
        }
        if (allowed(cfg, 1) && isStraight(cards)) {
            return CardType.SHUN_ZI;
        }
        return null;
    }

    private static boolean allowed(GameConfig cfg, int speTypeBit) {
        return cfg == null || cfg.isSpeTypeEnabled(speTypeBit);
    }

    private static boolean isFourOfKind(List<Card> cards) {
        Map<Integer, Integer> count = rankCount(cards);
        return count.containsValue(4);
    }

    private static boolean isFullHouse(List<Card> cards) {
        Map<Integer, Integer> count = rankCount(cards);
        return count.size() == 2 && count.containsValue(3);
    }

    private static boolean isSameSuit(List<Card> cards) {
        if (cards.isEmpty()) {
            return false;
        }
        int suit = cards.get(0).suit().code();
        for (Card c : cards) {
            if (c.suit().code() != suit) {
                return false;
            }
        }
        return true;
    }

    private static boolean isAllFace(List<Card> cards) {
        for (Card c : cards) {
            if (c.value() < 10 || c.value() > 13) {
                return false;
            }
        }
        return true;
    }

    private static boolean isStraight(List<Card> cards) {
        // A 可当 1 也可当 14，整体看是否存在 5 张连续点数
        Map<Integer, Boolean> distinct = new HashMap<>();
        for (Card c : cards) {
            distinct.put(c.rank(), true);
            if (c.rank() == 14) {
                distinct.put(1, true);
            }
        }
        List<Integer> ranks = new ArrayList<>(distinct.keySet());
        ranks.sort(Integer::compareTo);
        int run = 1;
        for (int i = 1; i < ranks.size(); i++) {
            if (ranks.get(i) == ranks.get(i - 1) + 1) {
                run++;
                if (run >= 5) {
                    return true;
                }
            } else if (!ranks.get(i).equals(ranks.get(i - 1))) {
                run = 1;
            }
        }
        return run >= 5;
    }

    /** 无花牛牛：存在三张同点，剩余两张求和取个位。 */
    private static HandResult detectGoldNiu(List<Card> cards) {
        Map<Integer, Integer> count = rankCount(cards);
        for (Map.Entry<Integer, Integer> e : count.entrySet()) {
            if (e.getValue() == 3) {
                List<Card> rest = new ArrayList<>();
                for (Card c : cards) {
                    if (c.rank() != e.getKey()) {
                        rest.add(c);
                    }
                }
                if (rest.size() != 2) {
                    continue;
                }
                int restSum = sum(rest);
                if (restSum % 10 == 0) {
                    return new HandResult(cards, CardType.NIU_NIU, rest, sum(cards), restSum);
                }
                return new HandResult(cards, CardType.GOLD_NIU, rest, sum(cards), restSum);
            }
        }
        return null;
    }

    private static HandResult detectNormalNiu(List<Card> cards) {
        int n = cards.size();
        for (int i = 0; i < n - 2; i++) {
            for (int j = i + 1; j < n - 1; j++) {
                for (int k = j + 1; k < n; k++) {
                    int s = cards.get(i).logicValue() + cards.get(j).logicValue() + cards.get(k).logicValue();
                    if (s % 10 != 0) {
                        continue;
                    }
                    List<Card> niuPart = List.of(cards.get(i), cards.get(j), cards.get(k));
                    List<Card> rest = new ArrayList<>(cards);
                    rest.remove(cards.get(i));
                    rest.remove(cards.get(j));
                    rest.remove(cards.get(k));
                    int restSum = sum(rest);
                    CardType type;
                    if (restSum % 10 == 0) {
                        type = CardType.NIU_NIU;
                    } else {
                        type = CardType.ofId(restSum % 10 + 1); // 无牛=1，牛一=2 … 牛牛=11
                    }
                    return new HandResult(cards, type, niuPart, sum(cards), restSum);
                }
            }
        }
        return null;
    }

    /** 只统计实牌。普通牛最多检查十组三张牌，四张同码癞子也无需枚举替代牌。 */
    private static HandResult evaluateWithLeper(List<Card> cards, GameConfig cfg) {
        List<Card> natural = cards.stream().filter(c -> c.suit() != Suit.LAI_ZI).toList();
        int wild = cards.size() - natural.size();
        var ranks = rankCount(natural);
        boolean flush = isSameSuit(natural);
        boolean highAce = natural.stream().anyMatch(c -> c.value() >= 10);
        var points = natural.stream().mapToInt(c -> highAce ? c.rank() : c.value()).summaryStatistics();
        boolean straight = natural.isEmpty() || (ranks.size() == natural.size() && points.getMax() - points.getMin() < 5);
        CardType type;
        if (allowed(cfg, 8) && flush && straight) type = CardType.TONG_HUA_SHUN;
        else if (allowed(cfg, 6) && sum(natural) + wild <= 10 && natural.stream().allMatch(c -> c.value() <= 5)) type = CardType.WU_XIAO;
        else if (allowed(cfg, 5) && ranks.values().stream().anyMatch(n -> n + wild >= 4)) type = CardType.SI_ZHA;
        else if (allowed(cfg, 4) && ranks.size() <= 2 && ranks.values().stream().allMatch(n -> n <= 3)) type = CardType.HU_LU;
        else if (allowed(cfg, 3) && flush) type = CardType.TONG_HUA;
        else if (allowed(cfg, 2) && isAllFace(natural)) type = CardType.WU_HUA;
        else if (allowed(cfg, 1) && straight) type = CardType.SHUN_ZI;
        else {
            int best = 0;
            List<Card> triple = List.of();
            for (int mask = 1; mask < 32; mask++) {
                if (Integer.bitCount(mask) != 3) continue;
                int three = 0, two = 0, inThree = 0;
                var part = new ArrayList<Card>(3);
                for (int i = 0; i < cards.size(); i++) {
                    Card card = cards.get(i);
                    if ((mask & (1 << i)) != 0) {
                        part.add(card);
                        if (card.suit() == Suit.LAI_ZI) inThree++;
                        else three += card.logicValue();
                    } else if (card.suit() != Suit.LAI_ZI) two += card.logicValue();
                }
                if (inThree == 0 && three % 10 != 0) continue;
                int point = wild > inThree || two % 10 == 0 ? 10 : two % 10;
                if (point > best) {
                    best = point;
                    triple = List.copyOf(part);
                }
            }
            return new HandResult(cards, CardType.ofId(best + 1), triple, sum(cards), best);
        }
        return new HandResult(cards, type, List.of(), sum(cards), 0);
    }

    private static Map<Integer, Integer> rankCount(List<Card> cards) {
        Map<Integer, Integer> map = new HashMap<>();
        for (Card c : cards) {
            map.merge(c.rank(), 1, Integer::sum);
        }
        return map;
    }

    /**
     * 比牌，对应 CGameTable::CompareUserCards(0x4d9926) / CompareUser(0x4d9efe)：
     * <ol>
     *   <li>牌型编号差（hasJQK!=1 时四炸 +3 → 19）；</li>
     *   <li>同为五小牛：比五张点数和；</li>
     *   <li>同为四炸：比"炸的那张"；</li>
     *   <li>其余：比最大单张（点数 A=1，再比花色）。</li>
     * </ol>
     * 返回 &gt;0 表示 a 赢，&lt;0 表示 b 赢，0 表示完全相同。
     */
    public static int compare(HandResult a, HandResult b, GameConfig cfg) {
        int ta = a.type().id();
        int tb = b.type().id();
        double fa = ta == CardType.GOLD_NIU.id() ? 20.0 : ta;
        double fb = tb == CardType.GOLD_NIU.id() ? 20.0 : tb;
        if (cfg != null && !cfg.hasJQK()) {
            if (ta == CardType.SI_ZHA.id()) {
                fa += 3.0;
            }
            if (tb == CardType.SI_ZHA.id()) {
                fb += 3.0;
            }
        }
        if (fa != fb) {
            return Double.compare(fa, fb);
        }
        if (ta == CardType.WU_XIAO.id() && tb == CardType.WU_XIAO.id()) {
            int s = wuXiaoSum(a.hand()) - wuXiaoSum(b.hand());
            if (s != 0) {
                return s;
            }
        }
        if (ta == CardType.SI_ZHA.id() && tb == CardType.SI_ZHA.id()) {
            int r = Integer.compare(siZhaValue(a.hand()), siZhaValue(b.hand()));
            if (r != 0) {
                return r;
            }
        }
        return maxCard(a.hand()).compareTo(maxCard(b.hand()));
    }

    public static int compare(HandResult a, HandResult b) {
        return compare(a, b, null);
    }

    private static int wuXiaoSum(List<Card> cards) {
        int s = 0;
        for (Card c : cards) {
            s += c.suit() == Suit.LAI_ZI ? 1 : c.logicValue();
        }
        return s;
    }

    private static Card maxCard(List<Card> cards) {
        Card best = null;
        for (Card c : cards) {
            if (c.suit() != Suit.LAI_ZI && (best == null || c.compareTo(best) > 0)) {
                best = c;
            }
        }
        return best == null ? Card.of(0x02) : best;
    }

    /** 四炸代表牌：4 癞子直接成型最大四炸 K(13)，否则按自然牌点数降序取能凑齐四张的最大点数。 */
    private static int siZhaValue(List<Card> cards) {
        var natural = cards.stream().filter(c -> c.suit() != Suit.LAI_ZI).toList();
        int wild = cards.size() - natural.size();
        if (wild >= 4) {
            return 13;
        }
        var count = new java.util.TreeMap<Integer,Integer>();
        natural.forEach(card -> count.merge(card.value(), 1, Integer::sum));
        for (Map.Entry<Integer, Integer> e : count.descendingMap().entrySet()) {
            if (e.getValue() + wild >= 4) {
                return e.getKey();
            }
        }
        return 0;
    }
}
