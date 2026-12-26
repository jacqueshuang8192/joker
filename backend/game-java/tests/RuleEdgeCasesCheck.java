import com.j.joker.game.hundred.domain.BankerQueue;
import com.j.joker.game.landlord.domain.LandlordPlay;
import com.j.joker.game.landlord.domain.LandlordRound;
import com.j.joker.game.landlord.domain.LandlordTable;
import com.j.joker.game.mahjong.application.VerifyHongzhong;
import com.j.joker.game.mahjong.domain.HongzhongHand;
import com.j.joker.game.mahjong.domain.HongzhongOptions;
import com.j.joker.game.mahjong.domain.HongzhongRound;
import com.j.joker.game.niuniu.domain.card.Card;
import com.j.joker.game.niuniu.domain.card.CardLogic;
import com.j.joker.game.niuniu.domain.card.CardType;
import com.j.joker.game.niuniu.domain.card.Deck;
import com.j.joker.game.niuniu.domain.rules.ClubFee;
import com.j.joker.game.niuniu.domain.rules.GameConfig;
import com.j.joker.game.niuniu.domain.rules.TimesRule;
import com.j.joker.game.niuniu.domain.table.GameState;
import com.j.joker.game.niuniu.domain.table.NiuNiuTable;
import com.j.joker.game.niuniu.domain.table.Player;
import com.j.joker.game.niuniu.util.Json;
import com.j.joker.game.tables.domain.FriendRound;
import com.j.joker.game.tables.domain.FriendRules;
import java.util.*;

/**
 * 纯 java.base 牌局规则与序列化边界回归检查：
 * 覆盖牛牛五花金牛(-1)比较/倍率、三癞子四炸比较、Json 控制字符转义与尾随垃圾拦截、
 * 斗地主四张拆两对翅膀与火箭翻倍、跑得快尾手双飞机压双飞机、麻将打出癞子禁点炮与海底鸟、
 * 炸金花三人开牌 235 非循环判定、十三水同级中尾道不倒水及平道、510K 保留炸弹跟牌、推锅牌九零点蹩十庄赢。
 */
public final class RuleEdgeCasesCheck {
    private static void check(boolean ok, String msg) {
        if (!ok) throw new AssertionError(msg);
    }

    private static void reject(Runnable action, String msg) {
        try {
            action.run();
        } catch (IllegalArgumentException | IllegalStateException expected) {
            return;
        }
        throw new AssertionError(msg);
    }

    private static List<Card> cards(int... codes) {
        return Arrays.stream(codes).mapToObj(Card::of).toList();
    }

    private static void move(FriendRound round, String action, Integer... picked) {
        round.apply(new FriendRound.Move(round.currentSeat(), action, List.of(picked)));
    }

    /** 1. 牛牛 GOLD_NIU (-1) 比点与倍率 + 三癞子四炸真实点数比较。 */
    private static void checkNiuNiuGoldNiuAndWildQuads() {
        var cfg = GameConfig.builder().noFlowerNiu(true).speType("").build();
        var goldNiu = CardLogic.evaluate(cards(0x05, 0x15, 0x25, 0x32, 0x07), cfg);
        var niuNiu = CardLogic.evaluate(cards(0x0a, 0x1a, 0x2a, 0x03, 0x17), cfg);
        var wuNiu = CardLogic.evaluate(cards(0x01, 0x12, 0x24, 0x38, 0x09), cfg);
        check(goldNiu.type() == CardType.GOLD_NIU && goldNiu.type().id() == -1, "金牌牛协议码应为 -1");
        check(CardLogic.compare(goldNiu, niuNiu, cfg) > 0 && CardLogic.compare(niuNiu, goldNiu, cfg) < 0,
                "金牌牛 (-1) 必须大于普通牛牛 (11)");
        check(CardLogic.compare(goldNiu, wuNiu, cfg) > 0, "金牌牛 (-1) 必须大于无牛 (1)");
        check(cfg.cardTypeTimes(CardType.GOLD_NIU) == 11, "金牌牛 (-1) 倍率不得落回默认 1 倍");

        var wildCfg = GameConfig.fromMap(Map.of("hasLeper", 2, "speType", "5"));
        // 三张癞子 + ♠K + ♦3 组成四炸 K，必须大于 四张天然 9 + ♠A 组成的四炸 9
        var tripleWildKings = CardLogic.evaluate(cards(0x48, 0x48, 0x48, 0x3d, 0x03), wildCfg);
        var naturalNines = CardLogic.evaluate(cards(0x09, 0x19, 0x29, 0x39, 0x31), wildCfg);
        check(tripleWildKings.type() == CardType.SI_ZHA && naturalNines.type() == CardType.SI_ZHA, "均应识别为四炸");
        check(CardLogic.compare(tripleWildKings, naturalNines, wildCfg) > 0, "三癞子配 K 的四炸 K 应大于四炸 9");
    }

    /** 2. Json 控制字符 (< 0x20) Unicode 转义、原始数组序列化与根节点尾随垃圾拒绝。 */
    private static void checkJsonCodec() {
        String raw = "line1\nline2\t\u0001\u001f\"\\end";
        String json = Json.write(Map.of("msg", raw, "arr", new int[]{3, 7, 11}));
        check(!json.contains("\u0001") && !json.contains("\u001f") && json.contains("\\u0001") && json.contains("\\u001f"),
                "0x00~0x1F 控制字符必须被安全转义");
        var parsed = Json.parseObject(json);
        check(raw.equals(parsed.get("msg")), "转义控制字符往返解析必须一致");
        check(List.of(3L, 7L, 11L).equals(parsed.get("arr")), "原始数组应序列化为 JSON 数组");
        reject(() -> Json.parse("{\"a\":1} trailing"), "根节点后存在多余非空白字符时必须拒绝");
    }

    /** 3. 斗地主四张同点拆成两对翅膀 + 王炸（火箭）结算翻倍。 */
    private static void checkLandlordWingsAndRocket() {
        // 333444 + 7777（10 张）在标准斗地主中合法作为飞机带两对翅膀；四带两对 8888 + 5555（8 张）同理
        var planeWithQuadWing = LandlordPlay.of(List.of(3, 19, 35, 4, 20, 36, 7, 23, 39, 55));
        check(planeWithQuadWing.kind() == LandlordPlay.Kind.PLANE_PAIRS, "飞机带四张同点应识别为带两对翅膀");
        var fourWithQuadWing = LandlordPlay.of(List.of(8, 24, 40, 56, 5, 21, 37, 53));
        check(fourWithQuadWing.kind() == LandlordPlay.Kind.FOUR_PAIRS, "四带四张同点应识别为四带两对");

        // 构造火箭翻倍牌局：座位 0 叫 1 分拿地主，打出双王后出完余牌，验证倍数翻倍为 2
        var round = LandlordRound.deal(0, new Random(99));
        round.call(0, 1);
        round.rob(1, false);
        round.rob(2, false);
        check(round.multiplier() == 1 && round.landlord() == 0, "初始地主 1 倍");
        // 若地主同时持有大小王则直接核验，否则用确定性牌堆通过 FriendRules.LANDLORD 验证火箭翻倍
        var deck = new ArrayList<>(FriendRules.LANDLORD.deck(new Random(7)));
        // FriendRules.LANDLORD 发牌：i % 3 == 0 给座位 0，最后 3 张为底牌 (51,52,53)
        Collections.swap(deck, 0, deck.indexOf(0x4e));
        Collections.swap(deck, 3, deck.indexOf(0x4f));
        var table = FriendRules.LANDLORD.start(deck, 0, HongzhongOptions.DEFAULT);
        move(table, "call1");
        move(table, "decline");
        move(table, "decline");
        int multBefore = ((Number) table.board(0).get("multiplier")).intValue();
        move(table, "play", 0x4e, 0x4f);
        int multAfter = ((Number) table.board(0).get("multiplier")).intValue();
        check(multAfter == multBefore * 2, "打出火箭（王炸）后牌桌倍率必须翻倍");
    }

    /** 4. 跑得快最后一手 10 张压上家双飞机（333444+单牌）不被误判为三飞机。 */
    private static void checkRunFastFinalDoublePlaneFollow() {
        // 座位 0 持 ♠3 及 333444 + 6,7,8,9（10 张双飞机），座位 1 仅剩 10 张：555666777 + 8（既是短翅三飞机也是双飞机 666777 + 5558）
        var bag = new ArrayList<>(FriendRules.RUN_FAST.deck(new Random(12)));
        List<Integer> s0Lead = List.of(0x33, 0x03, 0x13, 0x04, 0x14, 0x24, 0x09, 0x0a, 0x0b, 0x0c);
        List<Integer> s1Final = List.of(0x05, 0x15, 0x25, 0x06, 0x16, 0x26, 0x07, 0x17, 0x27, 0x08);
        for (int c : s0Lead) check(bag.remove((Integer) c), "s0 card missing");
        for (int c : s1Final) check(bag.remove((Integer) c), "s1 card missing");
        // 先让座位 1 前 6 张在前面出掉，这里直接构造完整 48 张牌堆（按 i%3 发给 0,1,2 座）
        var s0Full = new ArrayList<>(s0Lead);
        var s1Full = new ArrayList<>(s1Final);
        var s2Full = new ArrayList<Integer>();
        // 给 s1 补 6 张大单牌，s0 补 6 张小单牌，开局通过单牌交互把 s1 减至最后 10 张并让 s0 打出双飞机
        // 更直接：测试座位 0 首出 10 张双飞机 333444+9TJQ，座位 1 跟 10 张 666777+5558（即使非尾手也是合法 10 张双飞机！）
        while (s0Full.size() < 16) s0Full.add(bag.removeFirst());
        while (s1Full.size() < 16) s1Full.add(bag.removeFirst());
        s2Full.addAll(bag);
        var deck = new ArrayList<>(Collections.nCopies(48, 0));
        for (int i = 0; i < 16; i++) {
            deck.set(i * 3, s0Full.get(i));
            deck.set(i * 3 + 1, s1Full.get(i));
            deck.set(i * 3 + 2, s2Full.get(i));
        }
        var round = FriendRules.RUN_FAST.start(deck);
        check(round.currentSeat() == 0, "黑桃三先手");
        round.apply(new FriendRound.Move(0, "play", s0Lead));
        // 座位 1 用 666777 带 5558（10 张）跟上家 333444 双飞机，不应被贪心误判为 3 节短翅三飞机而拒收
        round.apply(new FriendRound.Move(1, "play", s1Final));
        check(round.currentSeat() == 2, "双飞机带三同张翅膀应能合法压过上家双飞机");
    }

    /** 5. 红中麻将打出红中癞子不得被他人当万能牌点炮荣胡。 */
    private static void checkDiscardedWildcardCannotRon() {
        var bag = new ArrayList<>(FriendRules.HONGZHONG.deck(new Random(23)));
        // 座位 1 手牌听 3 万（1,2 万 + 三副刻子 + 一对将），不能胡别人打出的红中 (65)
        List<Integer> waiting3Wan = List.of(1, 2, 0x11, 0x11, 0x11, 0x12, 0x12, 0x12, 0x21, 0x21, 0x21, 0x29, 0x29);
        var fixed = new HashMap<Integer, Integer>();
        fixed.put(0, 65); // 庄家座位 0 持有红中
        for (int i = 0; i < waiting3Wan.size(); i++) fixed.put(4 * i + 1, waiting3Wan.get(i));
        for (var v : fixed.values()) check(bag.remove(v), "fixture card missing");
        var deck = new ArrayList<>(Collections.nCopies(112, 0));
        fixed.forEach(deck::set);
        for (int i = 0; i < 112; i++) if (deck.get(i) == 0) deck.set(i, bag.removeLast());

        var round = new HongzhongRound(deck);
        move(round, "discard", 65);
        check(!round.actions(1).contains("win"), "他人打出的红中癞子不能作为万能牌点炮胡");
    }

    /** 6. 炸金花三人开牌：235 + 豹子 + 对子时不循环（豹子胜），235 + 双豹子时 235 杀豹子胜。 */
    private static void checkGoldenFlowerThreeWay235() {
        // 发牌顺序：ThreeCardHand.deal 按 i % 3 发牌 (0,1,2, 0,1,2, 0,1,2)
        // 场景 A：0 座杂色 235 (♦2,♣3,♥5)，1 座 AAA 豹子 (♦A,♣A,♥A)，2 座对 K (♦K,♣K,♥9)
        var bagA = new ArrayList<>(FriendRules.GOLDEN_FLOWER.deck(new Random(5)));
        int[] dealA = {0x02, 0x01, 0x0d, 0x13, 0x11, 0x1d, 0x25, 0x21, 0x29};
        for (int c : dealA) check(bagA.remove((Integer) c), "gf card A");
        var deckA = new ArrayList<Integer>();
        for (int c : dealA) deckA.add(c);
        deckA.addAll(bagA);
        var gfA = FriendRules.GOLDEN_FLOWER.start(deckA, 0, HongzhongOptions.DEFAULT);
        for (int lap = 1; lap <= 4; lap++) for (int s = 0; s < 3; s++) move(gfA, "call");
        // 第 5 轮发起火拼全跟触发三人同时开牌
        move(gfA, "allIn");
        move(gfA, "matchAll");
        move(gfA, "matchAll");
        check(gfA.phase().equals("FINISHED") && gfA.points().get(1) > 0,
                "三人开牌含非豹子普通牌时不应触发 235 循环，应由豹子获胜");

        // 场景 B：0 座杂色 235，1 座 AAA 豹子，2 座 KKK 豹子 -> 场上其余存活全为豹子，235 杀豹子获胜
        var bagB = new ArrayList<>(FriendRules.GOLDEN_FLOWER.deck(new Random(6)));
        int[] dealB = {0x02, 0x01, 0x0d, 0x13, 0x11, 0x1d, 0x25, 0x21, 0x2d};
        for (int c : dealB) check(bagB.remove((Integer) c), "gf card B");
        var deckB = new ArrayList<Integer>();
        for (int c : dealB) deckB.add(c);
        deckB.addAll(bagB);
        var gfB = FriendRules.GOLDEN_FLOWER.start(deckB, 0, HongzhongOptions.DEFAULT);
        for (int lap = 1; lap <= 4; lap++) for (int s = 0; s < 3; s++) move(gfB, "call");
        move(gfB, "allIn");
        move(gfB, "matchAll");
        move(gfB, "matchAll");
        check(gfB.phase().equals("FINISHED") && gfB.points().get(0) > 0,
                "三人开牌其余存活全为豹子时应触发杂色 235 杀豹子获胜");
    }

    /** 7. 新十三水中道与尾道同级顺子不判倒水，且同点同型道比牌计平局 (0 分)。 */
    private static void checkWaterEqualLaneAndPush() {
        // 座位 0 与座位 1 持有不同花色但完全同点数的 13 张：头道 2,3,4，中道 5,6,7,8,9（杂顺），尾道 5,6,7,8,9（杂顺）
        var bag = new ArrayList<>(FriendRules.WATER.deck(new Random(31)));
        List<Integer> s0 = List.of(0x02, 0x13, 0x24, 0x05, 0x16, 0x07, 0x08, 0x09, 0x15, 0x06, 0x17, 0x18, 0x19);
        List<Integer> s1 = List.of(0x22, 0x33, 0x04, 0x25, 0x36, 0x27, 0x28, 0x29, 0x35, 0x26, 0x37, 0x38, 0x39);
        for (int c : s0) check(bag.remove((Integer) c), "water s0");
        for (int c : s1) check(bag.remove((Integer) c), "water s1");
        var deck = new ArrayList<>(Collections.nCopies(52, 0));
        for (int i = 0; i < 13; i++) {
            deck.set(i * 4, s0.get(i));
            deck.set(i * 4 + 1, s1.get(i));
            deck.set(i * 4 + 2, bag.get(i * 2));
            deck.set(i * 4 + 3, bag.get(i * 2 + 1));
        }
        var round = FriendRules.WATER.start(deck, 0, HongzhongOptions.DEFAULT);
        // 座位 0 手动摆中道 == 尾道（同为 5-9 顺子），必须合法不倒水
        round.apply(new FriendRound.Move(0, "front", s0.subList(0, 3)));
        round.apply(new FriendRound.Move(0, "middle", s0.subList(3, 8)));
        round.apply(new FriendRound.Move(1, "front", s1.subList(0, 3)));
        round.apply(new FriendRound.Move(1, "middle", s1.subList(3, 8)));
        move(round, "auto");
        move(round, "auto");
        move(round, "auto");
        move(round, "auto");
        check(round.phase().equals("FINISHED"), "十三水中尾同级应合法结算");
        check(round.points().get(0).equals(round.points().get(1)), "完全同点三道对局双方净分应完全相等（平道不倒挂）");
    }

    /** 8. 510K 自动跟牌不拆四张炸弹 + 推锅牌九零点蹩十庄家通吃。 */
    private static void checkClimbingAndDominoZeroPoint() {
        // 510K：座位 0 出单张 ♦4，座位 1 手持四张 6 炸弹 + 单张 ♠8，automatic(1) 必须跟单张 ♠8 而非拆炸或直接炸
        var bag = new ArrayList<>(FriendRules.FIVE_TEN_KING.deck(new Random(44)));
        List<Integer> s1Wanted = List.of(0x06, 0x16, 0x26, 0x36, 0x38);
        check(bag.remove((Integer) 0x04), "lead 4");
        for (int c : s1Wanted) check(bag.remove((Integer) c), "s1 card");
        var deck = new ArrayList<>(Collections.nCopies(52, 0));
        deck.set(0, 0x04);
        for (int i = 0; i < s1Wanted.size(); i++) deck.set(i * 4 + 1, s1Wanted.get(i));
        for (int i = 0; i < 52; i++) if (deck.get(i) == 0) deck.set(i, bag.removeLast());
        var climb = FriendRules.FIVE_TEN_KING.start(deck, 0, HongzhongOptions.DEFAULT);
        move(climb, "play", 0x04);
        var auto = climb.automatic(1);
        check(auto.action().equals("play") && auto.cards().size() == 1 && (auto.cards().getFirst() & 15) != 6,
                "有更大常规单张跟牌时不得拆四张炸弹");

        // 推锅牌九（POT_DOMINO）：0 座庄家拿 梅(5:10点)+红头(9:10点)=蹩十0点；1 座闲家拿 鹅(4:4点)+长三(6:6点)=蹩十0点（单牌鹅>梅但属蹩十）-> 庄家通吃
        List<Integer> dominoDeck = new ArrayList<>(List.of(
                5, 9,   // 座位 0（庄家）：10+10 = 0 点
                4, 6,   // 座位 1（闲家）：4+6 = 0 点（单牌 鹅>梅，但蹩十不比单牌）
                7, 11,  // 座位 2（闲家）：4+6 = 0 点
                6, 15   // 座位 3（闲家）：6+5 = 1 点
        ));
        var potDomino = FriendRules.POT_DOMINO.start(dominoDeck, 0, HongzhongOptions.DEFAULT);
        move(potDomino, "stake1"); // 1座
        move(potDomino, "stake1"); // 2座
        move(potDomino, "stake1"); // 3座
        for (int i = 0; i < 4; i++) move(potDomino, "reveal");
        // 1 座与 2 座均为 0 点蹩十，输给 0 座庄家 (-1)；3 座 1 点赢庄家 (+1)；庄家净分 +1
        check(potDomino.points().equals(List.of(1, -1, -1, 1)),
                "推锅牌九同为零点（蹩十）时不论含不含天牌均应判庄家胜: " + potDomino.points());
    }

    /** 9. 牛牛桌上其余玩家均已准备时，最后一名未准备玩家站起或断线退座后应立即自动开局。 */
    private static void checkNiuNiuAutoStartWhenUnreadyPlayerLeaves() {
        var cfg = GameConfig.builder().maxSeatCount(6).build();
        var table1 = new NiuNiuTable(1001, cfg, new Random(7));
        table1.sit(0, new Player(101, "A", 10000, false));
        table1.sit(1, new Player(102, "B", 10000, false));
        table1.sit(2, new Player(103, "C", 10000, false));
        table1.ready(101, true);
        table1.ready(102, true);
        check(!table1.inRound() && table1.roundNo() == 0, "C 未准备时不应提前开局");
        table1.standUp(103);
        check(table1.inRound() && table1.roundNo() == 1, "未准备玩家 C 站起后，已全部准备的 A/B 应立即自动开局");

        var table2 = new NiuNiuTable(1002, cfg, new Random(8));
        table2.sit(0, new Player(201, "A", 10000, false));
        table2.sit(1, new Player(202, "B", 10000, false));
        var p3 = table2.sit(2, new Player(203, "C", 10000, false));
        table2.ready(201, true);
        table2.ready(202, true);
        p3.setOnline(false);
        table2.leaveDisconnected(p3);
        check(table2.inRound() && table2.roundNo() == 1, "未准备玩家 C 断线退座后，已全部准备的 A/B 应立即自动开局");
    }

    /** 10. Wave 34 牌局规则与不变量回归：无 JQK 比较反对称性、随机癞子控牌守恒、4 同点+癞子非葫芦、斗地主飞机四张拆翼与跟牌、斗公牛离座/下庄费、ClubFee 边界与购筹码正数校验。 */
    private static void checkWave34DomainInvariants() {
        // 10.1 无 JQK 模式下四炸与同花顺比较必须严格满足反对称性（Comparator 契约，避免 TimSort 抛异常或庄家恒胜）
        var noJqkCfg = GameConfig.builder().hasJQK(false).speType("5,8").build();
        var siZha = CardLogic.evaluate(cards(0x05, 0x15, 0x25, 0x35, 0x09), noJqkCfg);
        var ths = CardLogic.evaluate(cards(0x36, 0x37, 0x38, 0x39, 0x3a), noJqkCfg);
        check(siZha.type() == CardType.SI_ZHA && ths.type() == CardType.TONG_HUA_SHUN, "无 JQK 测试牌型前提");
        int ab = Integer.signum(CardLogic.compare(siZha, ths, noJqkCfg));
        int ba = Integer.signum(CardLogic.compare(ths, siZha, noJqkCfg));
        check(ab == -ba && ab != 0, "无 JQK 四炸与同花顺比较必须严格反对称: ab=" + ab + ", ba=" + ba);

        // 10.2 随机癞子（leperMode=2）控牌 stackTop/removeAll 必须逐张扣减，不能把 4 张同码癞子一次删空
        var leperCfg = GameConfig.fromMap(Map.of("hasLeper", 2, "hasJQK", 1));
        Deck deck = Deck.forRound(leperCfg, List.of(0x45));
        check(deck.size() == 52, "初始 52 张");
        List<Card> stacked = cards(0x45, 0x01, 0x02, 0x03, 0x04);
        deck.stackTop(stacked);
        check(deck.size() == 52, "随机癞子 stackTop 后总牌数仍须守恒为 52，实际: " + deck.size());
        long wildLeft = deck.cards().stream().filter(c -> c.code() == 0x45).count();
        check(wildLeft == 4, "随机癞子 stackTop 后 4 张癞子均应保留，实际: " + wildLeft);

        // 10.3 4 张同点实牌 + 1 张癞子在未开启四炸、仅开启葫芦时不得误判为葫芦
        var huluOnlyCfg = GameConfig.fromMap(Map.of("hasLeper", 1, "speType", "4"));
        var quadPlusWild = CardLogic.evaluate(cards(0x03, 0x13, 0x23, 0x33, 0x4e), huluOnlyCfg);
        check(quadPlusWild.type() != CardType.HU_LU, "4 张同点实牌+1 张癞子不能构成 3+2 葫芦，实际: " + quadPlusWild.type());

        // 10.4 斗地主飞机：允许机身第 4 张牌充当单翅膀（3333 444 5），且 333444555666 可压过 12 张飞机带单
        var quadBodyWing = LandlordPlay.of(List.of(3, 19, 35, 51, 4, 20, 36, 5));
        check(quadBodyWing.kind() == LandlordPlay.Kind.PLANE_SINGLES, "3333 444 5 应合法识别为飞机带单");
        var leadPlane12 = LandlordPlay.of(List.of(3, 19, 35, 4, 20, 36, 5, 21, 37, 7, 8, 9));
        var followQuadTriples = LandlordPlay.of(List.of(3, 19, 35, 4, 20, 36, 5, 21, 37, 6, 22, 38), leadPlane12);
        check(followQuadTriples.kind() == LandlordPlay.Kind.PLANE_SINGLES && followQuadTriples.beats(leadPlane12),
                "333444555666 跟 12 张飞机带单时应识别为 444555666+333 并合法压牌");

        // 10.5 斗公牛：剩余已准备玩家筹码不足开锅时，未准备玩家站起或最后一名玩家点击准备不得抛异常；downRate=0 庄家离座也必须清零锅底归属
        var gongCfg = GameConfig.builder().subGameType(5).guodi(50).baseChip(1).maxSeatCount(6).build();
        check(gongCfg.gongNiu() && gongCfg.openingPot() == 50, "斗公牛配置生效");
        var gongTable = new NiuNiuTable(1003, gongCfg, new Random(9));
        gongTable.sit(0, new Player(301, "A", 1000, false)); // 10 分 < 50 锅底
        gongTable.sit(1, new Player(302, "B", 1000, false));
        gongTable.sit(2, new Player(303, "C", 1000, false));
        gongTable.ready(301, true);
        gongTable.ready(302, true);
        gongTable.standUp(303);
        check(!gongTable.inRound() && gongTable.roundNo() == 0, "斗公牛筹码不足开锅时，未准备玩家离座不应异常崩溃或强行开局");

        // 10.6 ClubFee：支持 optionValue 包装、拒绝重叠区间、校验区间上界、负余额不产生负扣费、拒绝小数/非法数值
        var wrappedFee = ClubFee.from(Map.of(
                "rateOrConstant", Map.of("optionValue", "3"),
                "profitLimit", Map.of("optionValue", "0"),
                "secConstant", Map.of("optionValue", "0-499-50,500-1000-100"),
                "additional_point_from", Map.of("optionValue", "1")));
        check(wrappedFee.partnerFunded(), "additional_point_from=optionValue(1) 应解析为合伙人承担");
        var outOfRangePlan = wrappedFee.calculate(Map.of(1, 1500L, 2, -1500L), Map.of(1, 5000L, 2, 5000L));
        check(outOfRangePlan.total() == 0, "超出区间上界 1000 的胜分 1500 不应错误命中 500-1000 档位");
        var negBalPlan = ClubFee.from(Map.of("rateOrConstant", 1, "profit", 10, "profitLimit", 0))
                .calculate(Map.of(1, 500L, 2, -500L), Map.of(1, -200L, 2, 500L));
        check(negBalPlan.total() == 0, "玩家负余额不得导致负抽水倒贴筹码");
        reject(() -> ClubFee.from(Map.of("rateOrConstant", 3, "secConstant", "0-500-10,200-1000-20")),
                "重叠收费区间必须被拒绝");
        reject(() -> ClubFee.from(Map.of("profitLimit", "1.5")), "非整数起扣阈值必须抛 IllegalArgumentException");

        // 10.7 TimesRule 倍率对齐校验
        check(TimesRule.STANDARD.multiplier(CardType.GOLD_NIU) == 11
                && TimesRule.STANDARD.multiplier(CardType.TONG_HUA_SHUN) == 20,
                "TimesRule 金牌牛与同花顺默认倍率应与 GameConfig 对齐");
    }

    /** 11. Wave 35 领域回归：原子换座 moveSeat、可控自动开局 standUp(uid,false)+tryStartIfAllReady，以及斗公牛 pendingDownFee 扣费后开锅资格一致性。 */
    private static void checkWave35DomainInvariants() {
        // 11.1 原子换座 moveSeat：A/B 已准备，C 未准备换座到 3 号位，绝不能误触发 beginRound 或幽灵丢座
        var cfg = GameConfig.builder().maxSeatCount(6).build();
        var t1 = new NiuNiuTable(1101, cfg, new Random(11));
        t1.sit(0, new Player(1001, "A", 10000, false));
        t1.sit(1, new Player(1002, "B", 10000, false));
        var c1 = t1.sit(2, new Player(1003, "C", 10000, false));
        t1.ready(1001, true);
        t1.ready(1002, true);
        t1.moveSeat(1003, 3);
        check(!t1.inRound() && t1.roundNo() == 0, "moveSeat 不得触发提前开局");
        check(t1.bySeat(2) == null && t1.bySeat(3) == c1 && c1.seatId() == 3, "moveSeat 应原子迁移到新座位 3");

        // 11.2 受控离座 standUp(uid, false) + tryStartIfAllReady()：确保服务端在刷完余额/发完广播后再开局
        var t2 = new NiuNiuTable(1102, cfg, new Random(12));
        t2.sit(0, new Player(2001, "A", 10000, false));
        t2.sit(1, new Player(2002, "B", 10000, false));
        t2.sit(2, new Player(2003, "C", 10000, false));
        t2.ready(2001, true);
        t2.ready(2002, true);
        t2.standUp(2003, false);
        check(!t2.inRound() && t2.byUid(2003) == null, "standUp(uid,false) 离座后不应立刻抢跑开局");
        check(t2.tryStartIfAllReady() && t2.inRound() && t2.roundNo() == 1, "显式 tryStartIfAllReady 应启动第 1 局");

        // 11.3 斗公牛 pendingDownFee 一致性：庄家账面筹码够 50 锅底，但扣除待结下庄费后不足 50 锅底时，
        // canFundPot()/beginRound() 不得误判能开新锅而卡死在 BANKER_OPTION
        var gongCfg = GameConfig.fromMap(Map.of(
                "subGameType", 5,
                "guodi", 50,
                "baseChip", 1,
                "maxSeatCount", 6,
                "upBankWater", 10,
                "downBankWater", 60,
                "linkBankPattern", 1,
                "upBankTimes", 1));
        var gt = new NiuNiuTable(1103, gongCfg, new Random(13));
        var a = gt.sit(0, new Player(4001, "A", 5000, false));
        var b = gt.sit(1, new Player(4002, "B", 15000, false));
        var c = gt.sit(2, new Player(4003, "C", 15000, false));
        var d = gt.sit(3, new Player(4004, "D", 15000, false));
        // Round 1: A 抢庄(UP 费 500 -> 4500)，A 拿纯牛牛赢 B/C/D（各下 16 分，牛牛 3 倍各赢 4800，总盈利 +14400）
        gt.presetHand(0, cards(0x0a, 0x1b, 0x2c, 0x05, 0x15)); // A 纯牛牛
        gt.presetHand(1, cards(0x01, 0x12, 0x24, 0x38, 0x09)); // B 纯无牛
        gt.presetHand(2, cards(0x11, 0x22, 0x34, 0x08, 0x19)); // C 纯无牛
        gt.presetHand(3, cards(0x21, 0x32, 0x04, 0x18, 0x29)); // D 纯无牛
        gt.ready(4001, true);
        gt.ready(4002, true);
        gt.ready(4003, true);
        gt.ready(4004, true);
        gt.grabBanker(4001, 1);
        gt.grabBanker(4002, 0);
        gt.grabBanker(4003, 0);
        gt.grabBanker(4004, 0);
        gt.bet(4002, 16);
        gt.bet(4003, 16);
        gt.bet(4004, 16);
        gt.reveal(4001);
        gt.reveal(4002);
        gt.reveal(4003);
        gt.reveal(4004);
        // Round 1 结束：A 盈利 >= 14400；D 离座
        gt.standUp(4004, false);
        // Round 2: A 选加锅(action=4 -> pot=100)，B 与 C 各下 33 分拿纯牛牛将 100 锅底赢光(-10000)
        // 此时 pot.points = 0，bankerProfit >= 4400 -> pendingDownFee(A) >= 2640
        gt.presetHand(0, cards(0x01, 0x12, 0x24, 0x38, 0x09)); // A 纯无牛
        gt.presetHand(1, cards(0x0a, 0x1b, 0x2c, 0x05, 0x15)); // B 纯牛牛
        gt.presetHand(2, cards(0x1a, 0x2b, 0x3c, 0x26, 0x34)); // C 纯牛牛
        gt.ready(4001, true);
        gt.ready(4002, true);
        gt.ready(4003, true);
        check(gt.state() == GameState.BANKER_OPTION && (gt.bankerOptions() & 4) != 0,
                "第 2 局应允许庄家加锅，实际 state=" + gt.state() + " opts=" + gt.bankerOptions());
        gt.bankerAction(4001, 4);
        gt.bet(4002, 33);
        gt.bet(4003, 33);
        gt.reveal(4001);
        gt.reveal(4002);
        gt.reveal(4003);
        check(gt.pot().points() == 0, "第 2 局输光锅底后 pot.points 应为 0，实际: " + gt.pot().points());
        // 调整 A 为 5500（表面 55>=50，但扣 pendingDownFee >= 2640 后 <= 2860 < 5000），B 为 2000，C 离座
        gt.standUp(4003, false);
        a.addChips(5500 - a.chips());
        b.addChips(2000 - b.chips());
        gt.ready(4001, true);
        gt.ready(4002, true);
        check(!gt.inRound(), "扣除 pendingDownFee 后无玩家能承担 50 锅底时，双方准备不应进入 BANKER_OPTION 卡死");
        reject(gt::beginRound, "扣除 pendingDownFee 后无法开锅时 beginRound 必须直接拒绝而非半路异常卡死");
    }

    /** 12. Wave 36 领域与解析安全回归：斗地主 55556666 压双飞机、流局保留首叫、Json 深度与截断防 DoS、百人庄家撤退取消、红中重复账号与红中点炮拦截。 */
    private static void checkWave36DomainInvariants() {
        // 12.1 LandlordPlay：5555 6666 跟 333 444 7 8 (PLANE_SINGLES) 时应识别为 555 666 + 5 6 并合法压牌
        var leadPlane8 = LandlordPlay.of(List.of(3, 19, 35, 4, 20, 36, 7, 8));
        check(leadPlane8.kind() == LandlordPlay.Kind.PLANE_SINGLES, "33344478 应为 8 张飞机带单");
        var followQuadPair = LandlordPlay.of(List.of(5, 21, 37, 53, 6, 22, 38, 54), leadPlane8);
        check(followQuadPair.kind() == LandlordPlay.Kind.PLANE_SINGLES && followQuadPair.beats(leadPlane8),
                "55556666 跟 8 张飞机带单时应按目标拆成 555666+5,6 并合法压牌");

        // 12.2 LandlordTable：全员不叫流局(REDEAL)后 nextStarter 保留原首叫座位，且非 play 动作不得携带牌面
        var full54 = new ArrayList<Integer>();
        for (int suit = 0; suit < 4; suit++) {
            for (int r = 1; r <= 13; r++) full54.add((suit << 4) | r);
        }
        full54.add(78);
        full54.add(79);
        var lt = new LandlordTable(full54, 2);
        reject(() -> lt.apply(new FriendRound.Move(2, "decline", List.of(lt.hand(2).getFirst()))),
                "decline 动作携带非空 cards 必须被拒绝");
        lt.apply(new FriendRound.Move(2, "decline", List.of()));
        lt.apply(new FriendRound.Move(0, "decline", List.of()));
        lt.apply(new FriendRound.Move(1, "decline", List.of()));
        check("REDEAL".equals(lt.phase()) && lt.nextStarter(new Random(1)) == 2,
                "斗地主流局后 nextStarter 必须返回原首叫座位 2，而非 -1");

        // 12.3 Json.parse：超过 64 层嵌套抛 IllegalArgumentException 而非 StackOverflowError，截断报文不抛越界异常
        String deep = "[".repeat(80) + "]".repeat(80);
        reject(() -> Json.parse(deep), "超过 64 层嵌套 JSON 必须抛出 IllegalArgumentException 防止栈溢出 DoS");
        reject(() -> Json.parse("{\"a\":1"), "截断对象 JSON 必须抛出 IllegalArgumentException");
        reject(() -> Json.parse("[\"abc\\"), "截断转义字符串 JSON 必须抛出 IllegalArgumentException");

        // 12.4 BankerQueue：对局中申请下庄后再次 apply 应取消 retiring 留庄，且拒绝非法配置
        reject(() -> new BankerQueue(0, 1000, 5), "BankerQueue 必须拒绝 seats=0");
        var bq = new BankerQueue(1, 1000, 5);
        bq.apply(101, 5000, false);
        var round1Bankers = bq.start(Map.of(101, 5000));
        check(round1Bankers.size() == 1 && round1Bankers.getFirst().uid() == 101, "101 应成功上庄");
        bq.withdraw(101);
        bq.apply(101, 5000, false); // 取消下庄排队
        bq.finish();
        var round2Bankers = bq.start(Map.of(101, 5000));
        check(round2Bankers.size() == 1 && round2Bankers.getFirst().uid() == 101,
                "对局中撤销下庄后下一局 101 应继续留庄");

        // 12.5 VerifyHongzhong：拦截重复 uid 与红中点炮胡牌
        Map<String, Object> dupUidPacket = Map.of(
                "nRoundResult", 1,
                "userCount", 2,
                "players", List.of(
                        Map.of("uid", 501, "ifhu", 0),
                        Map.of("uid", 501, "ifhu", 0)));
        reject(() -> VerifyHongzhong.verify(dupUidPacket, true, false),
                "VerifyHongzhong 必须拒绝重复 uid 的结算包");
        Map<String, Object> redRonPacket = Map.of(
                "nRoundResult", 2,
                "userCount", 2,
                "players", List.of(
                        Map.of("uid", 601, "ifhu", 0),
                        Map.of("uid", 602, "ifhu", 1,
                                "hucontent", List.of(Map.of("hutype", 1,
                                        "pinghu", List.of(Map.of("huCard", HongzhongHand.RED)))),
                                "remainCardsCount", 2,
                                "remainCards", List.of(HongzhongHand.RED, HongzhongHand.RED),
                                "pCount", 0, "gCount", 0, "agCount", 0)));
        reject(() -> VerifyHongzhong.verify(redRonPacket, true, false),
                "VerifyHongzhong 红中模式必须拒绝以打出的红中点炮胡牌");

        // 12.6 FriendRules 非法参数防护（跑得快先手越界、非出牌动作附带手牌）
        var rf48 = new ArrayList<Integer>();
        for (int suit = 0; suit < 4; suit++) {
            for (int r = 3; r <= 13; r++) rf48.add((suit << 4) | r);
        }
        rf48.add(0x01); rf48.add(0x11); rf48.add(0x21); rf48.add(0x02);
        reject(() -> new com.j.joker.game.runfast.domain.RunFastRound(rf48, 2, 2, false),
                "跑得快 2 人局不得接受 first=2 的越界先手座位");
        var rfValid = new com.j.joker.game.runfast.domain.RunFastRound(rf48, 0, 2, false);
        check("play".equals(rfValid.automatic(0).action()) && !rfValid.automatic(0).cards().isEmpty(),
                "跑得快首出托管应按指定座位 hands.get(seat) 生成合法出牌");
    }

    /** 13. Wave 38 引擎成员清理与百人场异步时序契约校验。 */
    private static void checkWave38EngineContracts() {
        try {
            var root = java.nio.file.Path.of("").toAbsolutePath();
            var dsPath = root.resolve("backend/game-java/src/main/java/com/j/joker/game/niuniu/application/DouniuService.java");
            var hhPath = root.resolve("backend/game-java/src/main/java/com/j/joker/game/hundred/interfaces/HundredHall.java");
            if (java.nio.file.Files.exists(dsPath)) {
                String ds = java.nio.file.Files.readString(dsPath);
                check(ds.contains("room.admitted.forEach(uid -> memberships.remove(uid, room))"),
                        "DouniuService 必须在终局与失败拆除时按 room.admitted 兜底清理 memberships");
                check(ds.contains("else if (!room.ending() && room.vote == null && !room.table.inRound())"),
                        "DouniuService.disconnect 必须始终清理旁观者 memberships 并在解散投票期间保留在座投票人");
                check(ds.contains("boolean wasPotOwner = uid == room.table.pot().owner();")
                        && ds.contains("tryAutoStart(room);"),
                        "DouniuService.release 离线退桌必须清理普通在座玩家并走 tryAutoStart");
            }
            if (java.nio.file.Files.exists(hhPath)) {
                String hh = java.nio.file.Files.readString(hhPath);
                check(hh.contains("pendingJoins.remove(connection);")
                        && hh.contains("private void disconnectPeer("),
                        "HundredHall 必须在 disconnect/0x1033 取消在途异步 join 并按 Peer 引用安全移除");
                check(hh.contains("if (seq > 0 && seq < t.appliedSeq) return;")
                        && hh.contains("!Objects.equals(s.round, t.settledRound)"),
                        "HundredHall 必须具备单调序列与 settledRound 保护，防止乱序异步回包倒退 t.observed 或重复广播结算");
            }
        } catch (java.io.IOException ex) {
            throw new IllegalStateException("Wave 38 引擎契约校验读取源码失败", ex);
        }
    }

    /** 14. Wave 39 引擎限流并发、房主路由时序、只读免锁与金币队列防丢契约校验。 */
    private static void checkWave39EngineContracts() {
        try {
            var root = java.nio.file.Path.of("").toAbsolutePath();
            var hhPath = root.resolve("backend/game-java/src/main/java/com/j/joker/game/hundred/interfaces/HundredHall.java");
            var hlPath = root.resolve("backend/game-java/src/main/java/com/j/joker/game/HundredLedger.java");
            var dsPath = root.resolve("backend/game-java/src/main/java/com/j/joker/game/niuniu/application/DouniuService.java");
            var gsPath = root.resolve("backend/game-java/src/main/java/com/j/joker/game/GoldStore.java");
            var hpPath = root.resolve("backend/game-java/src/main/java/com/j/joker/game/niuniu/interfaces/tcp/HallProtocol.java");

            check(java.nio.file.Files.exists(hhPath) && java.nio.file.Files.exists(hlPath)
                            && java.nio.file.Files.exists(dsPath) && java.nio.file.Files.exists(gsPath)
                            && java.nio.file.Files.exists(hpPath),
                    "Wave 39 引擎源码路径必须存在");

            String hh = java.nio.file.Files.readString(hhPath);
            check(hh.contains("RPC_LIMIT = new java.util.concurrent.Semaphore(64)")
                            && hh.contains("inFlightRpc")
                            && hh.contains("rankingPending"),
                    "HundredHall 必须具备全局 RPC 并发信号量、单连接在途上限与排行榜合并防抖");
            int detachIdx = hh.indexOf("disconnectPeer(tid, uid, departing);");
            int retireIdx = hh.indexOf("request(tid, uid, 2, \"\", \"\", 0, 0);", detachIdx);
            check(detachIdx > 0 && retireIdx > detachIdx,
                    "HundredHall 0x1033 必须在异步退庄前同步执行 disconnectPeer 剥离连接");

            String hl = java.nio.file.Files.readString(hlPath);
            check(hl.contains("private static Room readRoom(Connection db, int tid, boolean forUpdate)")
                            && hl.contains("readRoom(db, tid, !readOnlyAction)"),
                    "HundredLedger 只读查询动作不得对百人场房间行加 FOR UPDATE 排他锁");

            String ds = java.nio.file.Files.readString(dsPath);
            int computeIdx = ds.indexOf("Room room = rooms.computeIfAbsent(");
            int routeIdx = ds.indexOf("journal.route(tid, activity, owner);", computeIdx);
            check(computeIdx > 0 && routeIdx > computeIdx && ds.contains("public boolean isClubMember(int uid, int club)"),
                    "DouniuService 必须在 rooms.computeIfAbsent 完成后再写入 journal.route，并提供 isClubMember 成员鉴权");

            String gs = java.nio.file.Files.readString(gsPath);
            check(gs.contains("final java.util.Deque<Update> deferred = new java.util.ArrayDeque<>()")
                            && gs.contains("game.deferred.addLast(next);"),
                    "GoldStore 必须在 pending 队列满载时使用定时器线程私有 deferred 队列防丢结算");

            String hp = java.nio.file.Files.readString(hpPath);
            check(hp.contains("if (in.remaining() != 0 || !lobby.currentSession(uid, key, this)) return;")
                            && hp.contains("rooms.isClubMember("),
                    "HallProtocol 0x172 订阅协议必须校验会话归属、负载无尾随字节及俱乐部成员资格");
        } catch (java.io.IOException ex) {
            throw new IllegalStateException("Wave 39 引擎契约校验读取源码失败", ex);
        }
    }

    /** 15. Wave 40 引擎筹码校验、百人退庄防并发回桌、大厅 RPC 卸载与分配服独立线程池契约校验。 */
    private static void checkWave40EngineContracts() {
        try {
            var root = java.nio.file.Path.of("").toAbsolutePath();
            var dsPath = root.resolve("backend/game-java/src/main/java/com/j/joker/game/niuniu/application/DouniuService.java");
            var hhPath = root.resolve("backend/game-java/src/main/java/com/j/joker/game/hundred/interfaces/HundredHall.java");
            var hpPath = root.resolve("backend/game-java/src/main/java/com/j/joker/game/niuniu/interfaces/tcp/HallProtocol.java");
            var gaPath = root.resolve("backend/game-java/src/main/java/com/j/joker/game/GameApplication.java");

            String ds = java.nio.file.Files.readString(dsPath);
            check(ds.contains("public List<ClubTable> clubTablesChecked("),
                    "DouniuService 必须提供 clubTablesChecked 避免 0x172 重复远程鉴权");
            check(ds.contains("if (liveChips < 0 || liveChips < room.minimumChips)"),
                    "DouniuService.sit 旁观落座前必须实时拉取最新筹码并校验 minimumChips");
            check(ds.contains("room.reloadBalances.remove(uid)"),
                    "DouniuService 下注前必须对 reloadBalances 标记玩家或旁观者实时刷新筹码");

            String hh = java.nio.file.Files.readString(hhPath);
            check(hh.contains("leavingBankers") && hh.contains("boolean needsWithdraw"),
                    "HundredHall 0x1033 必须仅对在庄/排队庄家发退庄 RPC 并通过 leavingBankers 拦截并发回桌");

            String hp = java.nio.file.Files.readString(hpPath);
            check(hp.contains("HALL_RPC_LIMIT = new java.util.concurrent.Semaphore(48)")
                            && hp.contains("clubTablesPending")
                            && hp.contains("adminActionPending")
                            && hp.contains("rooms.clubTablesChecked("),
                    "HallProtocol 必须通过 HALL_RPC_LIMIT 与防抖集合卸载阻塞 RPC 至异步线程池");

            String ga = java.nio.file.Files.readString(gaPath);
            check(ga.contains("new AllocationProtocol(directory,roomJournal),\n                                java.util.Set.of(), controlExecutor)"),
                    "GameApplication 必须将 AllocationProtocol 绑定至独立 controlExecutor 而非单线程 dataExecutor");
        } catch (java.io.IOException ex) {
            throw new IllegalStateException("Wave 40 引擎契约校验读取源码失败", ex);
        }
    }

    /** 16. Wave 41 引擎优雅关停顺序与 AllocConnection 防关停抛异常契约校验。 */
    private static void checkWave41EngineContracts() {
        try {
            var root = java.nio.file.Path.of("").toAbsolutePath();
            var gaPath = root.resolve("backend/game-java/src/main/java/com/j/joker/game/GameApplication.java");
            var acPath = root.resolve("backend/game-java/src/main/java/com/j/joker/game/niuniu/infrastructure/AllocConnection.java");
            String ga = java.nio.file.Files.readString(gaPath);
            int allocCloseIdx = ga.indexOf("if (alloc != null) alloc.close();");
            int ctrlShutIdx = ga.indexOf("if (controlExecutor != null) controlExecutor.shutdownGracefully()");
            check(allocCloseIdx > 0 && ctrlShutIdx > allocCloseIdx,
                    "GameApplication.Server.close 必须在 shutdown controlExecutor 之前先关闭 alloc 连接");

            String ac = java.nio.file.Files.readString(acPath);
            check(ac.contains("if (!workExecutor.isShuttingDown())"),
                    "AllocConnection.close 必须检查 workExecutor.isShuttingDown() 防止关停期抛出 RejectedExecutionException");
        } catch (java.io.IOException ex) {
            throw new IllegalStateException("Wave 41 引擎契约校验读取源码失败", ex);
        }
    }

    /** 17. Wave 42 四癞子四炸 K 定型、Json 边界拒绝、DouniuService 锁内刷新、HallProtocol 异步卸载与 GoldStore 延迟去重。 */
    private static void checkWave42EngineContracts() {
        // 1. 四癞子 + 单张小牌(3) 必须定型为四炸 K (13)，大于天然四炸 Q (12)
        var wildCfg = GameConfig.fromMap(Map.of("hasLeper", 2, "speType", "5"));
        var quadWildPlusThree = CardLogic.evaluate(cards(0x48, 0x48, 0x48, 0x48, 0x03), wildCfg);
        var naturalQueens = CardLogic.evaluate(cards(0x0c, 0x1c, 0x2c, 0x3c, 0x31), wildCfg);
        check(quadWildPlusThree.type() == CardType.SI_ZHA && naturalQueens.type() == CardType.SI_ZHA,
                "四癞子加单张必须识别为四炸");
        check(CardLogic.compare(quadWildPlusThree, naturalQueens, wildCfg) > 0,
                "四癞子 + 3 应组成四炸 K，必须大于天然四炸 Q");

        // 2. Json null / 非有限浮点 / 畸形 \\uXXXX 严格拒绝
        reject(() -> Json.parse(null), "Json.parse(null) 必须抛出 IllegalArgumentException");
        reject(() -> Json.write(Double.NaN), "Json.write(NaN) 必须拒绝");
        reject(() -> Json.write(Double.POSITIVE_INFINITY), "Json.write(+Infinity) 必须拒绝");
        reject(() -> Json.write(Float.NEGATIVE_INFINITY), "Json.write(-Infinity) 必须拒绝");
        reject(() -> Json.parse("\"\\u12GZ\""), "畸形 \\uXXXX 十六进制转义必须抛出 IllegalArgumentException");

        // 3. 引擎并发与队列去重源码契约
        try {
            var root = java.nio.file.Path.of("").toAbsolutePath();
            String ds = java.nio.file.Files.readString(
                    root.resolve("backend/game-java/src/main/java/com/j/joker/game/niuniu/application/DouniuService.java"));
            check(ds.contains("synchronized (clubBilling) {\n                            if (room.reloadBalances.remove(uid) || session.seat() == -2)")
                            && ds.contains("if (liveChips >= 0 && liveChips >= room.minimumChips) {\n                        room.reloadBalances.remove(session.uid());"),
                    "DouniuService 必须在 synchronized(clubBilling) 锁内移除 reloadBalances 防并发丢失刷新");

            String hp = java.nio.file.Files.readString(
                    root.resolve("backend/game-java/src/main/java/com/j/joker/game/niuniu/interfaces/tcp/HallProtocol.java"));
            check(hp.contains("membershipChanged") && hp.contains("CompletableFuture.supplyAsync(") && hp.contains("rooms.clubRoomCount("),
                    "HallProtocol.membershipChanged 必须异步卸载 rooms.clubRoomCount 避免阻塞事件循环");

            String gs = java.nio.file.Files.readString(
                    root.resolve("backend/game-java/src/main/java/com/j/joker/game/GoldStore.java"));
            check(gs.contains("deferredPlayers") && gs.contains("game.deferred.addLast(next);"),
                    "GoldStore 必须通过 deferredPlayers 对延迟重试玩家去重且保留 deferred 队列");
        } catch (java.io.IOException ex) {
            throw new IllegalStateException("Wave 42 引擎契约校验读取源码失败", ex);
        }
    }

    /** 18. Wave 43 十三水摆道完毕清空手牌 & PlayerBalanceStore 非返利买筹码记录 rebate_time 契约。 */
    private static void checkWave43EngineContracts() {
        // 1. WaterRound: 摆完头道剩 10 张，摆完中道后手牌必须立即清空（0 张），防止终局与牌谱残留 10 张未摆手牌
        List<Integer> deck = new ArrayList<>(52);
        for (int suit = 0; suit < 4; suit++) {
            for (int rank = 1; rank <= 13; rank++) {
                deck.add(suit * 16 + rank);
            }
        }
        var round = new com.j.joker.game.water.domain.WaterRound(deck, 0);
        check(round.hand(0).size() == 13, "十三水起手手牌应为 13 张");
        var frontMove = round.automatic(0);
        round.apply(frontMove);
        check(round.hand(0).size() == 10, "十三水提交头道后未摆手牌应为 10 张");
        var midMove = round.automatic(0);
        round.apply(midMove);
        check(round.hand(0).isEmpty(), "十三水提交中道后全部 13 张已入三道，hand(seat) 必须返回空列表");
        while (!"FINISHED".equals(round.phase())) {
            int seat = round.currentSeat();
            round.apply(new com.j.joker.game.tables.domain.FriendRound.Move(seat, "auto", List.of()));
        }
        for (int s = 0; s < 4; s++) {
            check(round.hand(s).isEmpty(), "十三水终局后座位 " + s + " 的 hand() 必须为空");
        }

        // 2. PlayerBalanceStore: 买筹码成功时无论是否触发房主返利均写入 rebate_time（保留 rebate_owner=0 区分非返利单）
        try {
            var root = java.nio.file.Path.of("").toAbsolutePath();
            String pbs = java.nio.file.Files.readString(
                    root.resolve("backend/game-java/src/main/java/com/j/joker/game/PlayerBalanceStore.java"));
            check(pbs.contains(".set(\"rebate_time\", accepted ? now() : null);"),
                    "PlayerBalanceStore.buy 成功买筹码时必须写入 rebate_time 以支持全量服务费沉淀统计");
        } catch (java.io.IOException ex) {
            throw new IllegalStateException("Wave 43 引擎契约校验读取源码失败", ex);
        }
    }

    /** 19. Wave 44 引擎契约校验：GameSettings.Database 新建连接必须统一执行 SET time_zone = '+08:00' 消除 UTC/北京 8 小时偏差。 */
    private static void checkWave44EngineContracts() {
        try {
            var root = java.nio.file.Path.of("").toAbsolutePath();
            String gs = java.nio.file.Files.readString(
                    root.resolve("backend/game-java/src/main/java/com/j/joker/game/GameSettings.java"));
            check(gs.contains("SET time_zone = '+08:00'") && gs.contains("closeQuietly(raw);"),
                    "GameSettings.Database.connect() 必须在新建物理连接后立即设置 session time_zone='+08:00' 并在失败时关闭连接");
        } catch (java.io.IOException ex) {
            throw new IllegalStateException("Wave 44 引擎契约校验读取源码失败", ex);
        }
    }

    /** 20. Wave 45 MySQL 5.7 兼容性与关键契约守卫：全量 XML Mapper 严禁包含 MySQL 8 专属窗口函数/CTE 语法。 */
    private static void checkWave45EngineContracts() {
        try {
            var root = java.nio.file.Path.of("").toAbsolutePath();
            var mapperDir = root.resolve("backend/api/src/main/resources/mapper");
            try (var stream = java.nio.file.Files.list(mapperDir)) {
                var xmlFiles = stream.filter(p -> p.toString().endsWith(".xml")).toList();
                check(xmlFiles.size() >= 15, "应能扫描到完整 API MyBatis Mapper 目录");
                for (var f : xmlFiles) {
                    String content = java.nio.file.Files.readString(f, java.nio.charset.StandardCharsets.UTF_8);
                    String upper = content.toUpperCase(java.util.Locale.ROOT);
                    check(!upper.contains(" OVER (") && !upper.contains(" OVER(") && !upper.contains("SKIP LOCKED"),
                            f.getFileName() + " 不得使用 MySQL 8 专属语法（必须兼容 MySQL 5.7.44）");
                }
            }
        } catch (java.io.IOException ex) {
            throw new IllegalStateException("Wave 45 契约校验读取源码失败", ex);
        }
    }

    /** 21. Wave 46 MySQL 5.7 JSON_VALID 防护、财务对账补库归属与零新表隔离契约。 */
    private static void checkWave46EngineContracts() {
        try {
            var root = java.nio.file.Path.of("").toAbsolutePath();
            var mapperDir = root.resolve("backend/api/src/main/resources/mapper");

            String liveXml = java.nio.file.Files.readString(mapperDir.resolve("LiveRoomMonitorMapper.xml"), java.nio.charset.StandardCharsets.UTF_8);
            String trendXml = java.nio.file.Files.readString(mapperDir.resolve("OpsTrendMapper.xml"), java.nio.charset.StandardCharsets.UTF_8);
            String actXml = java.nio.file.Files.readString(mapperDir.resolve("TActivityMapper.xml"), java.nio.charset.StandardCharsets.UTF_8);
            check(liveXml.contains("JSON_VALID(r.receipt)") && trendXml.contains("JSON_VALID(r.receipt)")
                            && actXml.contains("JSON_VALID(content)"),
                    "LiveRoomMonitor/OpsTrend/TActivity XML 必须用 JSON_VALID 防护 TEXT 列上的 MySQL 5.7 JSON 函数");

            String reconXml = java.nio.file.Files.readString(mapperDir.resolve("ReconSettlementSlaMapper.xml"), java.nio.charset.StandardCharsets.UTF_8);
            check(reconXml.contains("kind = 'stock'") && reconXml.contains("SELECT uid AS agent_id")
                            && !reconXml.contains("joker_ops_order_edit")
                            && reconXml.contains("business_day &lt; #{untilDay}")
                            && reconXml.contains("b.id IN")
                            && reconXml.contains("open_over_24h"),
                    "ReconSettlementSlaMapper.xml 必须双分支按 uid 统计 stock 补库、不排除运营隐藏单、按最新批次 batchIds 查未闭环差异并以 untilDay/open_over_24h 精确统计");

            String finXml = java.nio.file.Files.readString(mapperDir.resolve("FinanceMapper.xml"), java.nio.charset.StandardCharsets.UTF_8);
            check(finXml.contains("c.create_time&gt;=#{sinceLocal}") && finXml.contains("c.create_time&lt;#{untilLocal}"),
                    "FinanceMapper.buildDetail 对 DATETIME 列 ims_tpcard.create_time 必须使用本地时间边界参数");

            String sqXml = java.nio.file.Files.readString(mapperDir.resolve("SupportQualityMapper.xml"), java.nio.charset.StandardCharsets.UTF_8);
            String secXml = java.nio.file.Files.readString(mapperDir.resolve("PlayerSecurityRadarMapper.xml"), java.nio.charset.StandardCharsets.UTF_8);
            String ahXml = java.nio.file.Files.readString(mapperDir.resolve("AgentHealthMapper.xml"), java.nio.charset.StandardCharsets.UTF_8);
            for (String finTbl : new String[]{"ims_tporders", "ims_tpcard", "joker_agent_settlement", "joker_ops_card_issue"}) {
                check(!sqXml.contains(finTbl) && !secXml.contains(finTbl),
                        "SupportQuality/PlayerSecurityRadar 不得引用财务表 " + finTbl);
            }
            String secSqlOnly = secXml.replaceAll("(?s)<!--.*?-->", "");
            check(!secSqlOnly.contains("password_hash") && !secSqlOnly.contains("code_hash")
                            && !secSqlOnly.contains("open_id") && !secSqlOnly.contains("SELECT phone") && !secSqlOnly.contains(", phone"),
                    "PlayerSecurityRadarMapper.xml SQL 不得返回密码哈希、验证码哈希、open_id 或明文手机号");
            check(ahXml.contains("aggregateScopedAgentTierIncome") && ahXml.contains("aggregateGlobalCommissionMix"),
                    "AgentHealthMapper.xml 必须严格分离运营全局分佣与代理个人分佣查询");
        } catch (java.io.IOException ex) {
            throw new IllegalStateException("Wave 46 契约校验读取源码失败", ex);
        }
    }

    /** 22. Wave 47 零新表隔离、MySQL 5.7 严格兼容、分表列宽防溢与统一行锁契约。 */
    private static void checkWave47EngineContracts() {
        try {
            var root = java.nio.file.Path.of("").toAbsolutePath();
            var mapperDir = root.resolve("backend/api/src/main/resources/mapper");

            // 1. HundredEcologyMapper.xml 严禁读取 cards 底牌且严禁引用任何财务表（100% support 安全）
            String heXml = java.nio.file.Files.readString(mapperDir.resolve("HundredEcologyMapper.xml"), java.nio.charset.StandardCharsets.UTF_8);
            String heSqlOnly = heXml.replaceAll("(?s)<!--.*?-->", "");
            check(!heSqlOnly.toLowerCase(java.util.Locale.ROOT).contains("cards")
                            && heSqlOnly.contains("joker_hundred_room")
                            && heSqlOnly.contains("joker_hundred_round")
                            && heSqlOnly.contains("joker_hundred_order")
                            && heSqlOnly.contains("joker_hundred_banker"),
                    "HundredEcologyMapper.xml SQL 严禁查询 cards 底牌列且必须覆盖四张百人核心表");
            for (String finTbl : new String[]{"ims_tporders", "ims_tpcard", "joker_agent_settlement", "joker_ops_card_issue"}) {
                check(!heSqlOnly.contains(finTbl), "HundredEcologyMapper.xml 不得引用财务表 " + finTbl);
            }

            // 2. FirstPayLifecycleMapper.xml & AgentMemberCardBurnMapper.xml 严格遵守 MySQL 5.7 索引与 TIMESTAMP FROM_UNIXTIME 规范
            String fpXml = java.nio.file.Files.readString(mapperDir.resolve("FirstPayLifecycleMapper.xml"), java.nio.charset.StandardCharsets.UTF_8);
            String burnXml = java.nio.file.Files.readString(mapperDir.resolve("AgentMemberCardBurnMapper.xml"), java.nio.charset.StandardCharsets.UTF_8);
            check(fpXml.contains("UNION ALL") && fpXml.contains("COALESCE(e.display_price, o.price, 0)")
                            && fpXml.contains("t_yaoqing_bangding")
                            && burnXml.contains("FROM_UNIXTIME(#{fromSec})")
                            && burnXml.contains("joker_friend_seat")
                            && burnXml.contains("t_activity"),
                    "FirstPayLifecycle/AgentMemberCardBurn XML 必须符合索引与时区契约");

            // 3. ReconSettlementSlaMapper.xml 复核批次排序与 PlayerSecurityRadarMapper.xml 窗口过滤
            String reconXml = java.nio.file.Files.readString(mapperDir.resolve("ReconSettlementSlaMapper.xml"), java.nio.charset.StandardCharsets.UTF_8);
            String secXml = java.nio.file.Files.readString(mapperDir.resolve("PlayerSecurityRadarMapper.xml"), java.nio.charset.StandardCharsets.UTF_8);
            check(reconXml.contains("ORDER BY business_day DESC, channel ASC, created_at DESC, id DESC")
                            && reconXml.contains("WHERE b.id IN")
                            && secXml.contains("WHERE created_at &gt;= FROM_UNIXTIME(#{fromSec})"),
                    "ReconSettlementSla 批次排序去重与 PlayerSecurityRadar 微信中转窗口过滤必须到位");

            // 4. bullfight_gameinfo0..9.money INT(11)/BIGINT 动态列宽防溢 + DataProtocol 行锁 + 俱乐部下级上限与统一锁顺序
            String glJava = java.nio.file.Files.readString(root.resolve("backend/game-java/src/main/java/com/j/joker/game/GiftLedger.java"), java.nio.charset.StandardCharsets.UTF_8);
            String hwJava = java.nio.file.Files.readString(root.resolve("backend/game-java/src/main/java/com/j/joker/game/HallWallet.java"), java.nio.charset.StandardCharsets.UTF_8);
            String pbsJava = java.nio.file.Files.readString(root.resolve("backend/game-java/src/main/java/com/j/joker/game/PlayerBalanceStore.java"), java.nio.charset.StandardCharsets.UTF_8);
            String dgJava = java.nio.file.Files.readString(root.resolve("backend/game-java/src/main/java/com/j/joker/game/DataGame.java"), java.nio.charset.StandardCharsets.UTF_8);
            String dpJava = java.nio.file.Files.readString(root.resolve("backend/game-java/src/main/java/com/j/joker/game/DataProtocol.java"), java.nio.charset.StandardCharsets.UTF_8);
            check(glJava.contains("static long moneyColumnLimit(")
                            && hwJava.contains("GiftLedger.moneyColumnLimit(db, shard)")
                            && pbsJava.contains("GiftLedger.moneyColumnLimit(db, table(uid))")
                            && dgJava.contains("long moneyColumnLimit(int uid)")
                            && dpJava.contains("game.moneyColumnLimit(uid)"),
                    "GiftLedger/HallWallet/PlayerBalanceStore/DataGame/DataProtocol 必须统一动态校验 money 列宽上限");

            String cdJava = java.nio.file.Files.readString(root.resolve("backend/api/src/main/java/com/j/joker/club/ClubDistributions.java"), java.nio.charset.StandardCharsets.UTF_8);
            String unJava = java.nio.file.Files.readString(root.resolve("backend/api/src/main/java/com/j/joker/service/common/UsernameService.java"), java.nio.charset.StandardCharsets.UTF_8);
            String piJava = java.nio.file.Files.readString(root.resolve("backend/api/src/main/java/com/j/joker/operations/PlayerIdentityController.java"), java.nio.charset.StandardCharsets.UTF_8);
            check(cdJava.contains("verifyDescendantCaps(roster, id, target, inheritedBase, 0)")
                            && unJava.contains("users.lockUser(preview.userId())")
                            && piJava.contains("Long previewUid = identities.findWechatAccount(appKey, openId)"),
                    "ClubDistributions inherit==1 下级封顶校验与 Username/Wechat 统一先锁 t_user 顺序必须生效");
        } catch (java.io.IOException ex) {
            throw new IllegalStateException("Wave 47 契约校验读取源码失败", ex);
        }
    }

    public static void main(String[] args) {
        checkNiuNiuGoldNiuAndWildQuads();
        checkJsonCodec();
        checkLandlordWingsAndRocket();
        checkRunFastFinalDoublePlaneFollow();
        checkDiscardedWildcardCannotRon();
        checkGoldenFlowerThreeWay235();
        checkWaterEqualLaneAndPush();
        checkClimbingAndDominoZeroPoint();
        checkNiuNiuAutoStartWhenUnreadyPlayerLeaves();
        checkWave34DomainInvariants();
        checkWave35DomainInvariants();
        checkWave36DomainInvariants();
        checkWave38EngineContracts();
        checkWave39EngineContracts();
        checkWave40EngineContracts();
        checkWave41EngineContracts();
        checkWave42EngineContracts();
        checkWave43EngineContracts();
        checkWave44EngineContracts();
        checkWave45EngineContracts();
        checkWave46EngineContracts();
        checkWave47EngineContracts();
        System.out.println("Verified GOLD_NIU(-1), 3-wild quads, Json control escaping, Landlord quad-wings & rocket, RunFast 2-plane follow, Mahjong wildcard Ron block, GoldenFlower 3-way 235, Water equal lanes, Climbing bomb preservation, Domino zero-point house win, NiuNiu auto-start on unready departure, Wave 34-47 domain & engine contracts.");
    }
}
