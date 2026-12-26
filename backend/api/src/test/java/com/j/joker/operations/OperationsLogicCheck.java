package com.j.joker.operations;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.j.joker.controller.roomcard.RoomCardController;
import com.j.joker.game.wallet.RoomOwnerRebate;
import com.j.joker.service.common.BaseDataService;
import com.j.joker.service.player.PlayerService;
import com.j.joker.utils.InfServerException;
import com.j.joker.utils.OSSUtil;
import jakarta.servlet.http.HttpServletRequest;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.web.server.ResponseStatusException;

/**
 * 运营后台核心业务逻辑纯单元测试（无需外部 MySQL/Redis 容器，随镜像构建自动执行）：
 * 1. 百人场日报过滤系统庄家 (999_999_999) 空转局与畸形回执标记；
 * 2. 牌面格式化、牛牛五花金牛 (-1) 标签、百人场全区域名称（含百家乐 9103 1=庄/2=闲/3=和/4=庄对/5=闲对）与第三张补牌开牌解析；
 * 3. 购买筹码向上取整扣费防零手续费拆单套利；
 * 4. CSV UTF-8 BOM 导出与表格公式注入防护（保留正常负数金额）；
 * 5. 无后缀文件名 OSS Content-Type 安全兜底与头像魔数（PNG/JPG/GIF/WEBP）严格校验。
 */
public final class OperationsLogicCheck {
    private static final ObjectMapper JSON = new ObjectMapper();

    private static void expect(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }

    private static void verifyHundredActivityFiltering() throws Exception {
        // 仅含系统庄家 999999999 的空转局（t_hundred_round.receipt 列存储 JSON 数组）：必须返回 false（不计入真实活跃牌局与人数）且不标记畸形
        Set<Long> players1 = new LinkedHashSet<>();
        boolean[] malformed1 = {false};
        var idleRound = JSON.readTree("[{\"uid\":999999999,\"turnBlc\":0}]");
        expect(!GameActivityReports.collectHundredReceipt(idleRound, players1, malformed1), "系统庄家空转局不应计入日报局数");
        expect(players1.isEmpty() && !malformed1[0], "系统庄家 UID 不应计入真实活跃玩家");

        // 含真人下注 + 系统坐庄的真实对局：计入局数，且仅收集真人 UID
        Set<Long> players2 = new LinkedHashSet<>();
        boolean[] malformed2 = {false};
        var activeRound = JSON.readTree("[{\"uid\":999999999,\"turnBlc\":-200},{\"uid\":10086,\"turnBlc\":200}]");
        expect(GameActivityReports.collectHundredReceipt(activeRound, players2, malformed2), "有真人参与的百人局必须计入日报");
        expect(players2.equals(Set.of(10086L)) && !malformed2[0], "真实玩家集合应仅包含真人 UID");

        // 畸形 receipt 结构（非数组或缺少合法 uid）：标记 malformedOut[0] = true 并保留在异常统计中不静默漏记
        Set<Long> players3 = new LinkedHashSet<>();
        boolean[] malformed3 = {false};
        var brokenRound = JSON.readTree("{\"not\":\"an-array\"}");
        expect(GameActivityReports.collectHundredReceipt(brokenRound, players3, malformed3) && malformed3[0],
                "损坏的百人场 receipt 必须触发畸形告警标记");
    }

    private static void verifyRoomDecodingAndAreaLabels() throws Exception {
        expect("♦A".equals(OperationsRooms.formatCard(0x01))
                && "♠K".equals(OperationsRooms.formatCard(0x3d))
                && "小王".equals(OperationsRooms.formatCard(78))
                && "大王".equals(OperationsRooms.formatCard(79)), "扑克物理牌码格式化");
        expect("金牌牛".equals(OperationsRooms.douniuCardTypeLabel(-1))
                && "牛牛".equals(OperationsRooms.douniuCardTypeLabel(11))
                && "无牛".equals(OperationsRooms.douniuCardTypeLabel(1)), "牛牛牌型标签（含 -1 金牌牛）");

        // 严格对齐 Baccarat.java: 1=庄, 2=闲, 3=和, 4=庄对, 5=闲对
        expect("庄".equals(OperationsRooms.hundredAreaLabel(9103, 1))
                && "闲".equals(OperationsRooms.hundredAreaLabel(9103, 2))
                && "和".equals(OperationsRooms.hundredAreaLabel(9103, 3))
                && "庄对".equals(OperationsRooms.hundredAreaLabel(9103, 4))
                && "闲对".equals(OperationsRooms.hundredAreaLabel(9103, 5)), "百家乐押注区域映射");
        expect("龙".equals(OperationsRooms.hundredAreaLabel(101, 1))
                && "玄武".equals(OperationsRooms.hundredAreaLabel(102, 4)), "龙虎与神兽区域映射");

        // 龙虎斗开牌解析：♦K vs ♠8 -> 龙赢
        Map<String, Object> dt = OperationsRooms.decodeHundredDeal(101, JSON.readTree("[13, 56]"));
        expect("龙赢".equals(dt.get("verdict")), "龙虎开牌胜负解析");

        // 百人神兽开牌解析：庄 ♦9(9)，青龙 ♠9(57 胜)，白虎 ♦8(8 负)，朱雀 ♥10(42 胜)，玄武 ♣9(25 胜)
        Map<String, Object> beasts = OperationsRooms.decodeHundredDeal(102, JSON.readTree("[9, 57, 8, 42, 25]"));
        expect(String.valueOf(beasts.get("summary")).contains("青龙 ♠9(胜)")
                && String.valueOf(beasts.get("summary")).contains("白虎 ♦8(负)"), "百人神兽同点比花色开牌解析");

        // 百家乐第三张补牌解析：[闲1=2, 庄1=1, 闲2=3, 庄2=18(♣2), 闲3=8, 庄不补(庄3点遇闲第3张8停牌)]
        Map<String, Object> bacStop = OperationsRooms.decodeHundredDeal(9103, JSON.readTree("[2, 1, 3, 18, 8, 4]"));
        expect(String.valueOf(bacStop.get("banker_cards")).endsWith("（3点）")
                && String.valueOf(bacStop.get("player_cards")).endsWith("（3点）")
                && "和局".equals(bacStop.get("verdict")), "百家乐庄3点遇闲补8应停牌判3:3和局");
    }

    private static void verifyRebateCeilingAndCsvAndUploadSafety() throws Exception {
        // 筹码购入向上取整：1 筹码扣 2 金币（杜绝 1 筹码仅扣 1 金币的零手续费拆单漏洞），5 筹码扣 6 金币，1000 筹码扣 1200 金币
        expect(RoomOwnerRebate.purchaseCost(1) == 2L
                && RoomOwnerRebate.purchaseCost(4) == 5L
                && RoomOwnerRebate.purchaseCost(5) == 6L
                && RoomOwnerRebate.purchaseCost(1000) == 1200L, "筹码购入扣金向上取整");

        // CSV 公式注入防御与正常负数保留
        expect("'=CMD()".equals(CsvExport.escapeCell("=CMD()"))
                && "'+1+1".equals(CsvExport.escapeCell("+1+1"))
                && "'@SUM(A1)".equals(CsvExport.escapeCell("@SUM(A1)"))
                && "'-cmd".equals(CsvExport.escapeCell("-cmd"))
                && "\"'\n=cmd\"".equals(CsvExport.escapeCell("\n=cmd"))
                && "-128.50".equals(CsvExport.escapeCell("-128.50")), "CSV 公式注入转义与负数金额保留");
        var buf = new java.io.ByteArrayOutputStream();
        CsvExport.writeRow(buf, "=1+1", "-50", "含,逗号与\"引号\"");
        String csvText = buf.toString(StandardCharsets.UTF_8);
        expect("'=1+1,-50,\"含,逗号与\"\"引号\"\"\"\r\n".equals(csvText), "CSV RFC-4180 行编码: " + csvText);

        // 无扩展名文件名 OSS Content-Type 不抛 StringIndexOutOfBoundsException
        expect("application/octet-stream".equals(OSSUtil.getContentType("avatar_no_ext"))
                && "application/octet-stream".equals(OSSUtil.getContentType(null))
                && "image/png".equals(OSSUtil.getContentType("head.PNG"))
                && "image/webp".equals(OSSUtil.getContentType("head.webp")), "OSS Content-Type 无后缀安全解析");

        // 头像魔数检测
        byte[] png = {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0};
        byte[] jpg = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 0x10, 0x4A, 0x46, 0x49, 0x46, 0, 1};
        byte[] gif = {'G', 'I', 'F', '8', '9', 'a', 1, 0, 1, 0, 0, 0};
        byte[] webp = {'R', 'I', 'F', 'F', 0x24, 0, 0, 0, 'W', 'E', 'B', 'P'};
        byte[] html = "<html><script>alert(1)</script></html>".getBytes(StandardCharsets.UTF_8);
        expect(".png".equals(PlayerService.detectImageExtension(png))
                && ".jpg".equals(PlayerService.detectImageExtension(jpg))
                && ".gif".equals(PlayerService.detectImageExtension(gif))
                && ".webp".equals(PlayerService.detectImageExtension(webp))
                && PlayerService.detectImageExtension(html) == null
                && PlayerService.detectImageExtension(new byte[]{1, 2, 3}) == null, "头像上传魔数白名单校验");

        // PBKDF2 慢哈希生成、校验与不存在账号的恒定时间占位哈希校验
        expect(OperatorAccounts.DUMMY_HASH != null && OperatorAccounts.DUMMY_HASH.contains(":"), "DUMMY_HASH 初始化非空");
        String freshEncoded = OperatorAccounts.encode("Ag3nt#StrongPass!");
        expect(OperatorAccounts.matches("Ag3nt#StrongPass!", freshEncoded)
                && !OperatorAccounts.matches("Ag3nt#WrongPass!", freshEncoded)
                && OperatorAccounts.matches("dummy-timing-guard-placeholder", OperatorAccounts.DUMMY_HASH)
                && !OperatorAccounts.matches("wrong-password", OperatorAccounts.DUMMY_HASH)
                && !OperatorAccounts.matches(null, OperatorAccounts.DUMMY_HASH), "OperatorAccounts PBKDF2 生成与恒定时间比对");

        // 牛牛结算台账余额快照可读摘要格式化
        String summary = OperationsController.formatSettlementBalances("10001:5000:5450,10002:3200:2750");
        expect("UID 10001 (5000→5450, +450)；UID 10002 (3200→2750, -450)".equals(summary),
                "牛牛结算余额快照格式化: " + summary);
        expect("".equals(OperationsController.formatSettlementBalances(null))
                && "legacy-raw".equals(OperationsController.formatSettlementBalances("legacy-raw")),
                "牛牛结算异常快照容错");
    }

    private static HttpServletRequest mockRequest(String remoteAddr, String localAddr, Map<String, String> headers) {
        return (HttpServletRequest) Proxy.newProxyInstance(
                OperationsLogicCheck.class.getClassLoader(),
                new Class<?>[]{HttpServletRequest.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getRemoteAddr" -> remoteAddr;
                    case "getLocalAddr" -> localAddr;
                    case "getHeader" -> {
                        String needle = String.valueOf(args[0]);
                        for (var e : headers.entrySet()) {
                            if (e.getKey().equalsIgnoreCase(needle)) yield e.getValue();
                        }
                        yield null;
                    }
                    default -> null;
                });
    }

    private static void verifyLoopbackGuardHundredSpecAndConfigAllowlist() {
        // 1. 回环直连校验：真实 127.0.0.1 直连放行，任何携带反向代理头的请求或非回环源地址一律拒绝
        expect(RoomCardController.isDirectLoopback(mockRequest("127.0.0.1", "127.0.0.1", Map.of())),
                "真实本机回环请求应放行");
        expect(!RoomCardController.isDirectLoopback(mockRequest("127.0.0.1", "127.0.0.1",
                Map.of("X-Forwarded-For", "127.0.0.1"))),
                "携带 X-Forwarded-For 的反代伪造回环必须拒绝");
        expect(!RoomCardController.isDirectLoopback(mockRequest("127.0.0.1", "127.0.0.1",
                Map.of("X-Real-IP", "203.0.113.8"))),
                "携带 X-Real-IP 的反代请求必须拒绝");
        expect(!RoomCardController.isDirectLoopback(mockRequest("172.18.0.5", "172.18.0.2", Map.of())),
                "容器跨网段非回环地址必须拒绝");

        // 2. 百人场桌台参数在线调优校验：经典桌 (tid & 65535 == 1) 固定 1 庄席，拼庄桌 (tid & 65535 == 2) 须 2..6 庄席且限额整百
        int classicTid = (101 << 16) + 1;
        int pooledTid = (101 << 16) + 2;
        OperationsGameCatalog.validateHundredSpec(classicTid,
                new OperationsGameCatalog.HundredRoomSpec(1, 10000, 10, 5000, 20));
        OperationsGameCatalog.validateHundredSpec(pooledTid,
                new OperationsGameCatalog.HundredRoomSpec(4, 20000, 15, 10000, 25));
        boolean classicMultiSeatBlocked = false;
        try {
            OperationsGameCatalog.validateHundredSpec(classicTid,
                    new OperationsGameCatalog.HundredRoomSpec(2, 10000, 10, 5000, 20));
        } catch (ResponseStatusException expected) {
            classicMultiSeatBlocked = true;
        }
        expect(classicMultiSeatBlocked, "经典桌庄家席数超过 1 必须拒绝");

        boolean oddChipBlocked = false;
        try {
            OperationsGameCatalog.validateHundredSpec(pooledTid,
                    new OperationsGameCatalog.HundredRoomSpec(3, 10050, 10, 5000, 20));
        } catch (ResponseStatusException expected) {
            oddChipBlocked = true;
        }
        expect(oddChipBlocked, "非 100 整数倍的上庄门槛必须拒绝");

        // 3. 客户端公开配置白名单：敏感内部配置键在进入缓存前即拦截并返回空串，不触发数据库/缓存读取
        var baseDataService = new BaseDataService();
        expect("".equals(baseDataService.queryConfig("weixin.appsecret"))
                && "".equals(baseDataService.queryConfig("jdbc.password"))
                && "".equals(baseDataService.queryConfig("  "))
                && "".equals(baseDataService.queryConfig(null)),
                "非公开白名单配置键必须直接返回空串且不访问后端存储");
    }

    private static void verifyAgencyQueriesAndStaleRouteDetection() {
        // 1. 代理分佣与待审结算聚合查询：验证 MyBatis-Flex QueryWrapper 参数化构建不抛安全列名异常，且生成 COALESCE(SUM(...), 0)
        for (String[] pair : new String[][]{
                {"agentid", "agentincome"},
                {"parentid", "parentincome"},
                {"grandparentid", "grandparentincome"}
        }) {
            String sql = AgencyController.buildCardIncomeSumQuery(7321001L, pair[0], pair[1]).toSQL();
            String upper = sql.toUpperCase( java.util.Locale.ROOT);
            expect(upper.contains("COALESCE(SUM(") && upper.contains("IMS_TPCARD") && upper.contains("TOTAL_CENTS"),
                    "代理三级分佣聚合 SQL 构建异常: " + sql);
        }
        String pendingSql = AgencyController.buildPendingSettlementSumQuery(7321001L).toSQL();
        String pendingUpper = pendingSql.toUpperCase(java.util.Locale.ROOT);
        expect(pendingUpper.contains("COALESCE(SUM(")
                        && pendingUpper.contains("JOKER_AGENT_SETTLEMENT")
                        && pendingUpper.contains("PENDING_CENTS"),
                "代理待审冻结结算聚合 SQL 构建异常: " + pendingSql);

        // 2. 踢下线时的僵死房间路由判定（OperationsController.isStaleGameRoute）：
        // - 牛牛 (level=302) 候局 ("0") 与进行中 ("1") 必须保留，仅已结束 ("2") 或活动不存在 (null) 才清理
        expect(!OperationsController.isStaleGameRoute("302_12_9001", "0"),
                "候局中的牛牛路由 (status=0) 绝不可被误判为残留清理");
        expect(!OperationsController.isStaleGameRoute("302_12_9001", "1"),
                "进行中的牛牛路由 (status=1) 绝不可被误判为残留清理");
        expect(OperationsController.isStaleGameRoute("302_12_9001", "2"),
                "已结束的牛牛路由 (status=2) 必须判定为残留清理");
        expect(OperationsController.isStaleGameRoute("302_12_9001", null),
                "缺少 t_activity 记录的牛牛路由必须判定为残留清理");

        // - 非 302 原生金币场/好友桌路由：无 t_activity 记录时保留实时路由，若有记录且 status=2 则清理
        expect(!OperationsController.isStaleGameRoute("324_8_500", null),
                "无 t_activity 记录的非 302 原生房间路由应予保留");
        expect(OperationsController.isStaleGameRoute("324_8_500", "2"),
                "关联活动已结束 (status=2) 的非 302 房间路由应判定为残留清理");

        // - 畸形、零值或 32 位整型溢出的脏路由一律判定为残留清理
        expect(OperationsController.isStaleGameRoute("0_0", null)
                        && OperationsController.isStaleGameRoute("0_1_9", "0")
                        && OperationsController.isStaleGameRoute("302_12_9999999999999", "0")
                        && OperationsController.isStaleGameRoute("garbage", null)
                        && OperationsController.isStaleGameRoute("  ", null)
                        && OperationsController.isStaleGameRoute(null, null),
                "非法格式或整型溢出的脏路由必须判定为残留清理");

        // 3. 客服快捷话术按适用场景分级字数限制：case/both 严格上限 500 字（对齐工单 VARCHAR(500)），chat 允许 1000 字
        expect(OperationsRecords.maxQuickReplyLength("chat") == 1000
                        && OperationsRecords.maxQuickReplyLength("case") == 500
                        && OperationsRecords.maxQuickReplyLength("both") == 500,
                "快捷回复场景字数上限分级异常");
        expect(SupportText.cleanMessage("话".repeat(500), 1, OperationsRecords.maxQuickReplyLength("case")) != null
                        && SupportText.cleanMessage("话".repeat(501), 1, OperationsRecords.maxQuickReplyLength("case")) == null
                        && SupportText.cleanMessage("话".repeat(1000), 1, OperationsRecords.maxQuickReplyLength("chat")) != null,
                "快捷回复超长文本拦截校验异常");
    }

    private static void verifyWave33AuditSanitizationAndPasswordGuards() {
        // 1. 操作审计九大业务分类覆盖校验
        for (String cat : java.util.List.of("auth_access", "players", "cards", "orders_finance",
                "tickets_chat", "agents", "clubs_rooms", "content_settings", "system")) {
            var actions = AuditHistory.ACTION_CATEGORIES.get(cat);
            expect(actions != null && !actions.isEmpty(), "审计业务分类缺失或为空: " + cat);
        }
        expect("房卡直接派发".equals(AuditHistory.ISSUES.get("房卡direct"))
                        && "代理库存充值".equals(AuditHistory.ISSUES.get("房卡stock"))
                        && "从代理库存派发".equals(AuditHistory.ISSUES.get("房卡agent")),
                "AuditHistory.ISSUES 房卡派发类型翻译表必须包内可见且包含房卡direct/stock/agent");

        // 2. CommonUtil.BuildErrorResponse 异常脱敏校验：业务异常保留提示，未知运行期异常绝不透出内部堆栈/SQL
        var respBiz = new com.j.joker.vo.response.Response();
        com.j.joker.utils.CommonUtil.BuildErrorResponse(
                new com.j.joker.utils.InfServerException("1", "余额不足"), respBiz);
        expect("1".equals(respBiz.getReturnCode()) && "余额不足".equals(respBiz.getError()),
                "业务 InfServerException 提示必须原样透传");

        var respInternal = new com.j.joker.vo.response.Response();
        com.j.joker.utils.CommonUtil.BuildErrorResponse(
                new RuntimeException("SQLSyntaxErrorException: Unknown column 'secret'"), respInternal);
        expect("1".equals(respInternal.getReturnCode())
                        && "系统繁忙，请稍后再试".equals(respInternal.getError()),
                "未知内部异常必须脱敏为通用中文提示: " + respInternal.getError());

        // 3. 牛牛密码房解锁入口参数防御：非法 uid / activity / token 在触达 Redis 前立即拦截
        var called = new java.util.concurrent.atomic.AtomicBoolean(false);
        var svc = new com.j.joker.rooms.application.DouniuRoomPasswordService(
                new com.j.joker.rooms.application.RoomPasswords() {
                    @Override public String find(long activity) { called.set(true); return null; }
                    @Override public void insert(long activity, String hash) {}
                },
                new com.j.joker.rooms.application.RoomUnlocks() {
                    @Override public long attempt(long uid, String token, long activity) { called.set(true); return 1; }
                    @Override public boolean grant(long uid, String token, long activity) { called.set(true); return true; }
                },
                org.springframework.security.crypto.password.NoOpPasswordEncoder.getInstance(),
                true);
        for (long[] bad : new long[][]{{0, 100}, {-1, 100}, {1001, 0}, {1001, -9}}) {
            boolean rejected = false;
            try {
                svc.unlock(bad[0], "tok", bad[1], "123456");
            } catch (com.j.joker.utils.InfServerException expected) {
                rejected = true;
            }
            expect(rejected && !called.get(), "非法密码解锁参数必须被前置拒绝");
        }
    }

    private static void verifyWave34SecurityAndValidationGuards() {
        // 1. WeChat Relay SSRF 防护：默认拦截 HTTP、回环、云元数据与私网地址，同时兼容合法 HTTPS 域名与测试域名
        expect("https://callback.example.test".equals(WechatConfigStore.normalizeApiBase("https://callback.example.test/api/")),
                "合法 HTTPS 第三方回调根地址应正常归一化");
        expect("http://127.0.0.1:8080".equals(WechatConfigStore.normalizeApiBase("http://127.0.0.1:8080/", true)),
                "显式允许本地开发回环开关时才可接受 http://127.0.0.1");
        for (String badUrl : java.util.List.of(
                "http://127.0.0.1:8080",
                "http://localhost:8080",
                "https://localhost/cb",
                "https://127.0.0.1/cb",
                "https://169.254.169.254/latest/meta-data",
                "https://10.0.0.1/internal",
                "https://192.168.1.10/relay",
                "https://172.16.0.1/relay",
                "https://[::1]/relay",
                "https://service.internal/cb")) {
            boolean blocked = false;
            try {
                WechatConfigStore.normalizeApiBase(badUrl);
            } catch (org.springframework.web.server.ResponseStatusException expected) {
                blocked = expected.getStatusCode().value() == 400;
            }
            expect(blocked, "WeChat Relay SSRF 地址必须被拦截: " + badUrl);
        }

        // 2. 运营密码强度基线：拦截全空白 12 位密码与控制字符
        expect(!OperatorAccounts.isValidPassword("            "), "全空白 12 位密码必须被拒绝");
        expect(!OperatorAccounts.isValidPassword("ValidPass12\n3"), "含控制字符的密码必须被拒绝");
        expect(!OperatorAccounts.isValidPassword("short11char"), "少于 12 位的密码必须被拒绝");
        expect(OperatorAccounts.isValidPassword("StrongOps#2026!"), "合规 12+ 位密码应通过校验");

        // 3. 新增审计动作均已纳入 AuditHistory.ACTION_CATEGORIES
        expect(AuditHistory.ACTION_CATEGORIES.get("content_settings").contains("上下架内容")
                        && AuditHistory.ACTION_CATEGORIES.get("orders_finance").contains("导出未归属渠道订单")
                        && AuditHistory.ACTION_CATEGORIES.get("system").contains("校验数据库备份"),
                "Wave 34 新增审计动作必须归类到 ACTION_CATEGORIES");

        // 4. RoomOwnerRebate.purchaseCost 非正数输入防护
        for (int badChips : new int[]{0, -1, -100}) {
            boolean rejected = false;
            try {
                com.j.joker.game.wallet.RoomOwnerRebate.purchaseCost(badChips);
            } catch (IllegalArgumentException expected) {
                rejected = true;
            }
            expect(rejected, "purchaseCost(" + badChips + ") 必须拒绝非正筹码数");
        }
    }

    private static void verifyWave35ConcurrencyAndProtocolGuards() throws Exception {
        // 1. TxSync 常量时间摘要对比与无事务同步即刻执行
        expect(com.j.joker.utils.TxSync.constantTimeEqualsIgnoreCase("AbC123", "abc123"),
                "constantTimeEqualsIgnoreCase 应忽略大小写匹配");
        expect(!com.j.joker.utils.TxSync.constantTimeEqualsIgnoreCase("abc123", "abc124")
                        && !com.j.joker.utils.TxSync.constantTimeEqualsIgnoreCase(null, "abc")
                        && !com.j.joker.utils.TxSync.constantTimeEquals("Abc", "abc"),
                "TxSync 摘要比对必须拒绝空值与不匹配摘要");
        var ran = new java.util.concurrent.atomic.AtomicBoolean(false);
        com.j.joker.utils.TxSync.afterCommit(() -> ran.set(true));
        expect(ran.get(), "无活跃事务时 TxSync.afterCommit 应立即执行");

        // 2. 关键防爆破/并发锁方法事务注解契约校验
        var markUsedTx = com.j.joker.service.player.ImsMsgService.class
                .getMethod("markUsed", Integer.class)
                .getAnnotation(org.springframework.transaction.annotation.Transactional.class);
        expect(markUsedTx != null
                        && markUsedTx.propagation() == org.springframework.transaction.annotation.Propagation.REQUIRES_NEW,
                "ImsMsgService.markUsed 必须声明 REQUIRES_NEW 独立事务，防止调用方回滚撤销短信 5 次爆破锁定");

        var loginTx = com.j.joker.service.common.UserService.class
                .getMethod("login", String.class, String.class, String.class, Integer.class, String.class, String.class, String.class)
                .getAnnotation(org.springframework.transaction.annotation.Transactional.class);
        expect(loginTx != null, "UserService.login 必须声明 @Transactional 以保持 lockAccount 行锁");

        var addGroupTx = com.j.joker.service.groupunion.GroupUnionService.class
                .getMethod("addGroup", Integer.class, Integer.class, Integer.class, Double.class)
                .getAnnotation(org.springframework.transaction.annotation.Transactional.class);
        expect(addGroupTx != null, "GroupUnionService.addGroup 必须声明 @Transactional");

        var transferTx = com.j.joker.service.playerGroup.TGroupPlayerService.class
                .getMethod("transferClubOwner", Integer.class, Integer.class, Integer.class)
                .getAnnotation(org.springframework.transaction.annotation.Transactional.class);
        var applyJoinTx = com.j.joker.service.playerGroup.TGroupPlayerService.class
                .getMethod("applyForJoinPlayerGroup", Integer.class, Integer.class, Integer.class, String.class)
                .getAnnotation(org.springframework.transaction.annotation.Transactional.class);
        var setBonusTx = com.j.joker.service.playerGroup.TPlayerGroupService.class
                .getMethod("setBonus", Integer.class, Integer.class, Integer.class, Double.class)
                .getAnnotation(org.springframework.transaction.annotation.Transactional.class);
        expect(transferTx != null && applyJoinTx != null && setBonusTx != null,
                "俱乐部转让、入盟与分红变更必须声明 @Transactional");

        // 3. Mapper XML 关键安全不变量校验（KYC 不改绑未验证手机号、联盟导群 NOT EXISTS 去重、俱乐部锁与池底保护）
        String goldXml = new String(OperationsLogicCheck.class.getResourceAsStream("/mapper/GoldMapper.xml").readAllBytes(),
                java.nio.charset.StandardCharsets.UTF_8);
        int authStart = goldXml.indexOf("id=\"updateAuthIdCard\"");
        int authEnd = goldXml.indexOf("</update>", authStart);
        String authSql = goldXml.substring(authStart, authEnd);
        expect(!authSql.contains("phone=") && authSql.contains("identity is null or identity = ''"),
                "GoldMapper.updateAuthIdCard 严禁写入未验证 phone 且应阻止重复覆盖实名");

        String unionXml = new String(OperationsLogicCheck.class.getResourceAsStream("/mapper/TGroupUnionMemberMapper.xml").readAllBytes(),
                java.nio.charset.StandardCharsets.UTF_8);
        expect(unionXml.contains("NOT EXISTS"), "TGroupUnionMemberMapper.addUnoinMember4Group 必须包含 NOT EXISTS 去重");

        String clubXml = new String(OperationsLogicCheck.class.getResourceAsStream("/mapper/TGroupPlayerMapper.xml").readAllBytes(),
                java.nio.charset.StandardCharsets.UTF_8);
        expect(clubXml.contains("id=\"lockClub\"") && clubXml.contains("for update")
                        && clubXml.contains("GREATEST(0"),
                "TGroupPlayerMapper 必须包含 lockClub FOR UPDATE 与 updateCluPointPool 负底保护");
    }

    private static void verifyWave36SecurityAndExportGuards() throws Exception {
        // 1. XmlUtils.toMap 防护 XXE DOCTYPE 外部实体注入
        boolean xxeRejected = false;
        try {
            com.j.joker.utils.XmlUtils.toMap(
                    "<?xml version=\"1.0\"?><!DOCTYPE foo [<!ENTITY xxe SYSTEM \"file:///etc/passwd\">]><xml><a>&xxe;</a></xml>"
                            .getBytes(StandardCharsets.UTF_8),
                    "UTF-8");
        } catch (Exception expected) {
            xxeRejected = true;
        }
        expect(xxeRejected, "XmlUtils.toMap 必须禁用 DOCTYPE 拒绝 XXE 载荷");

        // 2. OperatorAccounts.matches 面对损坏 Base64 或空哈希不得抛异常
        expect(!OperatorAccounts.matches("anyPass", "scrypt$16384$8$1$***not_base64***$***")
                        && !OperatorAccounts.matches("anyPass", "")
                        && !OperatorAccounts.matches("anyPass", null)
                        && !OperatorAccounts.matches(null, "scrypt$16384$8$1$AAAA$BBBB"),
                "OperatorAccounts.matches 遇到畸形哈希或空输入应安全返回 false");

        // 3. RedisLock 实现 AutoCloseable 以便 try-with-resources 精准释放当前令牌
        expect(AutoCloseable.class.isAssignableFrom(com.j.joker.cache.redis.RedisLock.class),
                "RedisLock 必须实现 AutoCloseable 以防止注册邀请码并发死锁");

        // 4. Mapper XML 安全与参数化不变量：TUserMapper 零值级 ${...}、updateBiqiCard 改为 <update>+status=0、TPlayerMapper.isAgent Integer、RoomOwnerRebate 169h 窗口
        String userXml = new String(OperationsLogicCheck.class.getResourceAsStream("/mapper/TUserMapper.xml").readAllBytes(),
                StandardCharsets.UTF_8);
        expect(!userXml.contains("${users}") && !userXml.contains("${cardNum}")
                        && !userXml.contains("${agentId}") && !userXml.contains("${userId}")
                        && userXml.contains("<update id=\"updateBiqiCard\"")
                        && userXml.contains("AND status=0"),
                "TUserMapper.xml 必须消除 ${...} SQL 注入点并使用 <update> 原子更新 updateBiqiCard");

        String playerXml = new String(OperationsLogicCheck.class.getResourceAsStream("/mapper/TPlayerMapper.xml").readAllBytes(),
                StandardCharsets.UTF_8);
        int isAgentIdx = playerXml.indexOf("id=\"isAgent\"");
        expect(isAgentIdx > 0 && playerXml.substring(isAgentIdx, Math.min(playerXml.length(), isAgentIdx + 120))
                        .contains("java.lang.Integer"),
                "TPlayerMapper.isAgent 必须返回 java.lang.Integer 以防非代理用户 NPE");

        // 5. Mapper 返回影响行数契约（pickUpGold / updateMoneyRepository 均返回 int，杜绝静默 0 行更新）
        expect(com.j.joker.mapper.TUserMapper.class.getMethod("pickUpGold", Long.class, Long.class).getReturnType() == int.class
                        && com.j.joker.mapper.GoldMapper.class.getMethod("updateMoneyRepository", long.class, Long.class, Long.class, Long.class).getReturnType() == int.class,
                "TUserMapper.pickUpGold 与 GoldMapper.updateMoneyRepository 必须返回受影响行数 int");

        // 6. RoomOwnerRebate.xml 169 小时窗口与 webapp 安全清理检查
        java.nio.file.Path repoRoot = java.nio.file.Path.of("").toAbsolutePath();
        if (repoRoot.endsWith("api")) repoRoot = repoRoot.getParent().getParent();
        java.nio.file.Path rebateXml = repoRoot.resolve("backend/table-rules/src/main/resources/mapper/RoomOwnerRebate.xml");
        if (java.nio.file.Files.exists(rebateXml)) {
            String rebateText = java.nio.file.Files.readString(rebateXml, StandardCharsets.UTF_8);
            expect(rebateText.contains("INTERVAL 169 HOUR"), "RoomOwnerRebate.xml 必须限定 169 小时查询窗口");
        }
        java.nio.file.Path webappDir = repoRoot.resolve("backend/api/src/main/webapp");
        if (java.nio.file.Files.isDirectory(webappDir)) {
            expect(java.nio.file.Files.exists(webappDir.resolve("WEB-INF/views/checkout.jsp")),
                    "checkout.jsp 必须置于 WEB-INF/views 下禁止外部直访");
            expect(!java.nio.file.Files.exists(webappDir.resolve("views/mazhifu.jsp"))
                            && !java.nio.file.Files.exists(webappDir.resolve("swagger-ui.js")),
                    "旧版反射 XSS JSP 与 Swagger UI 2.x 静态文件必须彻底移除");
        }
    }

    private static void verifyWave37HardeningAndFeatures() throws Exception {
        // 1. FileHelper.uploadFile 目录穿越防护（在读取外部配置前先阻断非法目录名）
        boolean traversalBlocked = false;
        try {
            com.j.joker.core.util.FileHelper.uploadFile("AAAA", "../etc");
        } catch (IllegalArgumentException expected) {
            traversalBlocked = true;
        }
        expect(traversalBlocked, "FileHelper.uploadFile 必须拒绝包含 .. 或路径分隔符的目录类型");

        // 2. OSSUtil.getContentType 防存储型 XSS (.html -> octet-stream) 及 .pptx/.docx 修正
        expect("application/octet-stream".equals(OSSUtil.getContentType("evil.html"))
                        && "application/octet-stream".equals(OSSUtil.getContentType("unknown.xyz"))
                        && "application/vnd.ms-powerpoint".equals(OSSUtil.getContentType("deck.pptx"))
                        && "application/msword".equals(OSSUtil.getContentType("spec.docx")),
                "OSSUtil.getContentType 必须禁止 .html 映射为 text/html 并正确识别 .pptx/.docx");

        // 3. RateLimiter 滑动窗口限流验证
        String rlKey = "wave37:unit:" + System.nanoTime();
        expect(com.j.joker.utils.RateLimiter.tryAcquire(rlKey, 2, 10_000L)
                        && com.j.joker.utils.RateLimiter.tryAcquire(rlKey, 2, 10_000L)
                        && !com.j.joker.utils.RateLimiter.tryAcquire(rlKey, 2, 10_000L),
                "RateLimiter 滑动窗口应放行配额内请求并拦截超额突发");

        // 4. 慢速外部网络/缓存读取脱离全局长事务契约
        var uploadTx = PlayerService.class.getMethod("uploadPhoto", org.springframework.web.multipart.MultipartFile.class)
                .getAnnotation(org.springframework.transaction.annotation.Transactional.class);
        var smsTx = PlayerService.class.getMethod("sendSMS4bindPhone", Integer.class, String.class)
                .getAnnotation(org.springframework.transaction.annotation.Transactional.class);
        var verTx = com.j.joker.service.common.VersionService.class
                .getMethod("queryNewestVersion", String.class, String.class, String.class)
                .getAnnotation(org.springframework.transaction.annotation.Transactional.class);
        expect(uploadTx != null && uploadTx.propagation() == org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED
                        && smsTx != null && smsTx.propagation() == org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED
                        && verTx != null && verTx.propagation() == org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED,
                "uploadPhoto、sendSMS4bindPhone 与 queryNewestVersion 必须声明 Propagation.NOT_SUPPORTED 避免长事务占用连接池");

        // 5. AuditHistory 六大高危虚拟分类 + AgentLeaderboardService 参数校验
        for (String k : java.util.List.of("high_risk", "money_assets", "order_tamper", "account_security", "db_danger", "data_exports")) {
            expect(AuditHistory.ACTION_CATEGORIES.containsKey(k) && !AuditHistory.ACTION_CATEGORIES.get(k).isEmpty(),
                    "AuditHistory 必须包含高危虚拟分类: " + k);
        }
        expect(AuditHistory.ACTION_CATEGORIES.get("orders_finance").contains("导出代理排行榜")
                        && AuditHistory.ACTION_CATEGORIES.get("orders_finance").contains("导出下级业绩排行"),
                "orders_finance 分类应覆盖新增的代理排行榜 CSV 导出审计动作");
        AgentLeaderboardService.validateWindow(7, "gmv");
        AgentLeaderboardService.validateWindow(30, "conversion");
        boolean badWinRejected = false;
        try {
            AgentLeaderboardService.validateWindow(15, "gmv");
        } catch (ResponseStatusException expected) {
            badWinRejected = true;
        }
        expect(badWinRejected, "AgentLeaderboardService 必须拒绝非 7/30 天的窗口参数");

        // 6. 源码安全与协议契约检查：零 NoopHostnameVerifier、GameServerUtil UTF-8 长度与 readFramedResponse、BaseChargeService 低 16 位 writeShort
        java.nio.file.Path repoRoot = java.nio.file.Path.of("").toAbsolutePath();
        if (repoRoot.endsWith("api")) repoRoot = repoRoot.getParent().getParent();
        for (String helperRel : java.util.List.of(
                "backend/api/src/main/java/com/j/joker/service/charge/sfHttp/HttpHelper.java",
                "backend/api/src/main/java/com/j/joker/core/rfUtil/HttpHelper.java")) {
            java.nio.file.Path p = repoRoot.resolve(helperRel);
            if (java.nio.file.Files.exists(p)) {
                String src = java.nio.file.Files.readString(p, StandardCharsets.UTF_8);
                expect(!src.contains("NoopHostnameVerifier"), helperRel + " 严禁使用 NoopHostnameVerifier 跳过 TLS 主机名校验");
            }
        }
        java.nio.file.Path gsu = repoRoot.resolve("backend/api/src/main/java/com/j/joker/utils/GameServerUtil.java");
        if (java.nio.file.Files.exists(gsu)) {
            String src = java.nio.file.Files.readString(gsu, StandardCharsets.UTF_8);
            expect(src.contains("StandardCharsets.UTF_8") && src.contains("readFramedResponse("),
                    "GameServerUtil 必须按 UTF-8 字节长度编码字符串并采用 readFramedResponse 完整帧读取");
        }
        java.nio.file.Path bcs = repoRoot.resolve("backend/api/src/main/java/com/j/joker/service/charge/BaseChargeService.java");
        if (java.nio.file.Files.exists(bcs)) {
            String src = java.nio.file.Files.readString(bcs, StandardCharsets.UTF_8);
            expect(src.contains("(byte) ((value >> 8) & 0xFF)"),
                    "BaseChargeService.writeShort 必须写入低 16 位而非高 16 位");
        }
    }

    private static void verifyWave38BusinessAndSecurity() throws Exception {
        // 1. 合伙人分佣单调递增封顶：60% -> 40% -> 80% 链条应分别分得 60%、0%、20%（合计 80%，绝不因非单调超付 100%），负利润分得 0
        int eff1 = com.j.joker.service.schedule.scheduleJifenProfitService.nextEffectiveCommission(0, 60);
        int inc1 = com.j.joker.service.schedule.scheduleJifenProfitService.computePartnerIncome(1000, 0, eff1);
        int eff2 = com.j.joker.service.schedule.scheduleJifenProfitService.nextEffectiveCommission(eff1, 40);
        int inc2 = com.j.joker.service.schedule.scheduleJifenProfitService.computePartnerIncome(1000, eff1, eff2);
        int eff3 = com.j.joker.service.schedule.scheduleJifenProfitService.nextEffectiveCommission(eff2, 80);
        int inc3 = com.j.joker.service.schedule.scheduleJifenProfitService.computePartnerIncome(1000, eff2, eff3);
        int negInc = com.j.joker.service.schedule.scheduleJifenProfitService.computePartnerIncome(-500, 0, 50);
        expect(eff1 == 60 && inc1 == 600 && eff2 == 60 && inc2 == 0 && eff3 == 80 && inc3 == 200 && negInc == 0,
                "合伙人多级分佣必须单调封顶且屏蔽负利润: inc=" + inc1 + "," + inc2 + "," + inc3 + ",neg=" + negInc);

        // 2. VIP 流失预警参数白名单与风险分层
        VipChurnService.validateParams(7, 10000L, 90, "normal", 50, 200);
        VipChurnService.validateParams(30, 500000L, 365, "all", 200, 500);
        boolean badInactiveRejected = false;
        try {
            VipChurnService.validateParams(15, 10000L, 365, "normal", 50, 200);
        } catch (ResponseStatusException expected) {
            badInactiveRejected = true;
        }
        expect(badInactiveRejected, "VipChurnService 必须拒绝非 7/14/30 天的沉默天数");
        expect("high".equals(VipChurnService.classifyRisk(30, java.math.BigDecimal.valueOf(100)))
                        && "high".equals(VipChurnService.classifyRisk(7, java.math.BigDecimal.valueOf(1500)))
                        && "warn".equals(VipChurnService.classifyRisk(14, java.math.BigDecimal.valueOf(200)))
                        && "watch".equals(VipChurnService.classifyRisk(7, java.math.BigDecimal.valueOf(200))),
                "VipChurnService.classifyRisk 必须准确区分 high/warn/watch");

        // 3. 俱乐部健康度评判规则与参数白名单
        ClubLeaderboardService.validateParams(7, "revenue", "all", "", 50, 200);
        ClubLeaderboardService.validateParams(30, "tables", "anomaly", "测试", 100, 500);
        var anomalyOwner = ClubLeaderboardService.evaluateHealth(7, true, 12, 4, 1200, 5.0, 1000, 0, 20);
        var anomalyZeroFee = ClubLeaderboardService.evaluateHealth(7, false, 15, 3, 0, 5.0, 1000, 0, 20);
        var anomalyNegPool = ClubLeaderboardService.evaluateHealth(7, false, 5, 1, 100, 5.0, -50, 0, 10);
        var healthyActive = ClubLeaderboardService.evaluateHealth(7, false, 12, 4, 800, 5.0, 5000, 1000, 25);
        var lowSleep = ClubLeaderboardService.evaluateHealth(7, false, 0, 0, 0, 5.0, 0, 0, 5);
        expect("anomaly".equals(anomalyOwner.status())
                        && "anomaly".equals(anomalyZeroFee.status())
                        && "anomaly".equals(anomalyNegPool.status())
                        && "active".equals(healthyActive.status())
                        && "low".equals(lowSleep.status()),
                "ClubLeaderboardService.evaluateHealth 必须正确识别异常预警、活跃与低活跃俱乐部");

        // 4. 风控雷达 IP 筛选白名单校验
        expect(RiskRadarController.isValidIpFilter("192.168.1.100")
                        && RiskRadarController.isValidIpFilter("2409:8a55:1::1")
                        && !RiskRadarController.isValidIpFilter("")
                        && !RiskRadarController.isValidIpFilter("192.168.%")
                        && !RiskRadarController.isValidIpFilter("1.1.1.1' OR '1'='1"),
                "RiskRadarController.isValidIpFilter 必须仅放行合法 IPv4/IPv6 字面量");

        // 5. 工单分类与新增导出审计动作注册完备性
        expect(OperationsRecords.CASE_CATEGORIES.contains("VIP回访"),
                "OperationsRecords.CASE_CATEGORIES 必须包含 VIP回访 分类");
        expect(AuditHistory.ACTION_CATEGORIES.get("orders_finance").contains("导出VIP流失预警名单")
                        && AuditHistory.ACTION_CATEGORIES.get("players").contains("导出VIP流失预警名单")
                        && AuditHistory.ACTION_CATEGORIES.get("data_exports").contains("导出VIP流失预警名单")
                        && AuditHistory.ACTION_CATEGORIES.get("clubs_rooms").contains("导出俱乐部健康榜")
                        && AuditHistory.ACTION_CATEGORIES.get("data_exports").contains("导出俱乐部健康榜"),
                "AuditHistory 必须登记导出VIP流失预警名单与导出俱乐部健康榜");

        // 6. 源码并发与调度契约校验
        java.nio.file.Path repoRoot = java.nio.file.Path.of("").toAbsolutePath();
        if (repoRoot.endsWith("api")) repoRoot = repoRoot.getParent().getParent();
        java.nio.file.Path initResit = repoRoot.resolve("backend/api/src/main/java/com/j/joker/service/initService/InitResitService.java");
        if (java.nio.file.Files.exists(initResit)) {
            String src = java.nio.file.Files.readString(initResit, StandardCharsets.UTF_8);
            expect(!src.contains("del(\"WAIT_CLOSE_GROUP_LOCK\")") && !src.contains("del(\"JIFENPROFIT_LOCK\")"),
                    "InitResitService 启动时严禁无条件 DEL 在线分布式调度锁");
        }
        java.nio.file.Path tgp = repoRoot.resolve("backend/api/src/main/java/com/j/joker/service/playerGroup/TGroupPlayerService.java");
        if (java.nio.file.Files.exists(tgp)) {
            String src = java.nio.file.Files.readString(tgp, StandardCharsets.UTF_8);
            expect(src.contains("rebuildJoinGameLimitSets(") && src.contains("distinct.size() > 20"),
                    "TGroupPlayerService 必须限制单组同桌互斥上限并按全量规则重建互斥集合");
        }
        java.nio.file.Path msgXml = repoRoot.resolve("backend/api/src/main/resources/mapper/TMsgPlayerGroupMapper.xml");
        if (java.nio.file.Files.exists(msgXml)) {
            String src = java.nio.file.Files.readString(msgXml, StandardCharsets.UTF_8);
            expect(src.contains("ORDER BY id DESC") && src.contains("LIMIT 200"),
                    "TMsgPlayerGroupMapper.getMsg 必须带 ORDER BY id DESC LIMIT 200 上界");
        }
    }

    /** Wave 39: 多日趋势看板、代理三级拓扑树、积分核销时效分析、后端并发与前端运行期契约验证。 */
    private static void verifyWave39FeaturesAndHardening() throws Exception {
        // 1. OpsTrendService 周期校验、角色权限隔离与指标汇总计算
        OpsTrendService.validateDays(7);
        OpsTrendService.validateDays(14);
        OpsTrendService.validateDays(30);
        boolean badTrendDays = false;
        try {
            OpsTrendService.validateDays(15);
        } catch (ResponseStatusException expected) {
            badTrendDays = true;
        }
        expect(badTrendDays, "OpsTrendService 必须拒绝非 7/14/30 的周期参数");

        var supportScopes = OpsTrendService.resolveScopes(Set.of("players", "tickets"));
        expect(!supportScopes.revenue() && supportScopes.players() && !supportScopes.activity() && supportScopes.tickets(),
                "客服岗位权限绝不可获得营收趋势字段");
        var financeScopes = OpsTrendService.resolveScopes(Set.of("ledger"));
        expect(financeScopes.revenue() && !financeScopes.players() && !financeScopes.tickets(),
                "纯账务权限应仅包含营收维度趋势");

        var axis = OpsTrendService.buildDateAxis(java.time.LocalDate.of(2026, 12, 20), 7);
        expect(axis.size() == 7 && "2026-12-26".equals(axis.getLast().toString()),
                "OpsTrendService 日期轴必须零缺口覆盖完整窗口");
        var sampleSeries = List.<Map<String, Object>>of(
                Map.of("day", "2026-12-24", "paid_amount_yuan", "100.00"),
                Map.of("day", "2026-12-25", "paid_amount_yuan", "200.00"),
                Map.of("day", "2026-12-26", "paid_amount_yuan", "250.00")
        );
        var revSummary = OpsTrendService.summarizeMetric(sampleSeries, "paid_amount_yuan", true);
        expect("550.00".equals(revSummary.get("total"))
                        && "250.00".equals(revSummary.get("peakValue"))
                        && "2026-12-26".equals(revSummary.get("peakDay"))
                        && Double.valueOf(25.0).equals(revSummary.get("deltaPct")),
                "OpsTrendService.summarizeMetric 必须准确计算合计、峰值与环比: " + revSummary);
        expect(OpsTrendService.computeDeltaPct(java.math.BigDecimal.TEN, java.math.BigDecimal.ZERO) == null,
                "昨日为 0 时环比 deltaPct 必须返回 null");

        // 2. AgentTreeService 窗口校验、可结余额核算与自底向上汇总
        AgentTreeService.validateDays(7);
        AgentTreeService.validateDays(30);
        boolean badTreeDays = false;
        try {
            AgentTreeService.validateDays(14);
        } catch (ResponseStatusException expected) {
            badTreeDays = true;
        }
        expect(badTreeDays, "AgentTreeService 必须拒绝非 7/30 的统计窗口");
        expect(AgentTreeService.computeAvailableCommissionCents(100, 200, 300, 800, 250) == 550L
                        && AgentTreeService.computeAvailableCommissionCents(100, 0, 0, 50, 999) == 0L,
                "AgentTreeService.computeAvailableCommissionCents 必须取最大累计并下限归零");

        Map<String, Object> rootRow = Map.of("id", 10L, "username", "rootA", "userid", 1001L, "parentid", 1L, "status", 1, "cardcount", 50L, "discount", 80L);
        Map<String, Object> l1Row = Map.of("id", 20L, "username", "subL1", "userid", 1002L, "parentid", 10L, "status", 1, "cardcount", 30L, "discount", 90L);
        Map<String, Object> l2Row = Map.of("id", 30L, "username", "subL2", "userid", 1003L, "parentid", 20L, "status", 1, "cardcount", 20L, "discount", 100L);
        Map<Long, AgentTreeService.NodeMetrics> metrics = Map.of(
                10L, new AgentTreeService.NodeMetrics(5, 2, new java.math.BigDecimal("100.00"), 2, 1000, 0, 5000, 1),
                20L, new AgentTreeService.NodeMetrics(8, 3, new java.math.BigDecimal("200.50"), 3, 2000, 500, 3000, 1),
                30L, new AgentTreeService.NodeMetrics(4, 1, new java.math.BigDecimal("50.25"), 1, 500, 0, 1000, 0)
        );
        Map<String, Object> assembled = AgentTreeService.assembleTree(rootRow, List.of(l1Row), List.of(l2Row), metrics);
        @SuppressWarnings("unchecked")
        Map<String, Object> rootSub = (Map<String, Object>) assembled.get("subtree");
        expect(Long.valueOf(2L).equals(rootSub.get("descendantAgents"))
                        && Long.valueOf(17L).equals(rootSub.get("boundPlayers"))
                        && Long.valueOf(6L).equals(rootSub.get("paidOrders"))
                        && "350.75".equals(rootSub.get("paidGmv"))
                        && Long.valueOf(3500L).equals(rootSub.get("windowCommissionCents"))
                        && Long.valueOf(100L).equals(rootSub.get("cardCount")),
                "AgentTreeService.assembleTree 必须准确汇总三级伞下人数、GMV、分佣与房卡: " + rootSub);

        // 3. RewardOperations 核销 SLA 计算与分析周期校验（并保持已发记录 pendingHours=null 不破坏并发核销契约）
        RewardOperations.validateAnalyticsDays(7);
        RewardOperations.validateAnalyticsDays(30);
        boolean badAnalyticsDays = false;
        try {
            RewardOperations.validateAnalyticsDays(90);
        } catch (ResponseStatusException expected) {
            badAnalyticsDays = true;
        }
        expect(badAnalyticsDays, "RewardOperations 必须拒绝非 7/30 的分析周期");
        var nowTime = java.time.LocalDateTime.of(2026, 12, 26, 12, 0);
        Long h30 = RewardOperations.computePendingHours(0, nowTime.minusHours(30), nowTime);
        Long h5 = RewardOperations.computePendingHours(0, nowTime.minusHours(5), nowTime);
        Long hFulfilled = RewardOperations.computePendingHours(1, nowTime.minusHours(48), nowTime);
        expect(Long.valueOf(30L).equals(h30) && RewardOperations.isOverdue24h(h30)
                        && Long.valueOf(5L).equals(h5) && !RewardOperations.isOverdue24h(h5)
                        && hFulfilled == null && !RewardOperations.isOverdue24h(hFulfilled),
                "RewardOperations 待发时长与 24h 逾期判定必须准确且对已核销记录保持 null/false");

        // 4. 审计导出动作登记完整性
        var exportActions = AuditHistory.ACTION_CATEGORIES.get("data_exports");
        for (String act : List.of("导出运营趋势数据", "导出代理团队架构", "导出积分兑换分析", "导出积分兑换台账", "导出奖池报名名单")) {
            expect(exportActions != null && exportActions.contains(act),
                    "AuditHistory data_exports 必须包含导出动作: " + act);
        }

        // 5. 源码加固契约校验（续局防并发重放、金币榜防崩溃死循环、工单并发锁、兑换商品删除分类约束、导出截断头前置、前端报错清零）
        java.nio.file.Path repoRoot = java.nio.file.Path.of("").toAbsolutePath();
        if (repoRoot.endsWith("api")) repoRoot = repoRoot.getParent().getParent();

        java.nio.file.Path freeGame = repoRoot.resolve("backend/api/src/main/java/com/j/joker/service/freeGame/FreeGameService.java");
        if (java.nio.file.Files.exists(freeGame)) {
            String src = java.nio.file.Files.readString(freeGame, StandardCharsets.UTF_8);
            expect(src.contains("findLatestExtended(activityId)")
                            && src.contains("@Transactional(rollbackFor = Exception.class)\n    public Integer A2IcreateFreeGame("),
                    "FreeGameService 必须在行锁内查库校验续局幂等并为 A2IcreateFreeGame 声明事务");
        }
        java.nio.file.Path goldSvc = repoRoot.resolve("backend/api/src/main/java/com/j/joker/service/gold/GoldService.java");
        if (java.nio.file.Files.exists(goldSvc)) {
            String src = java.nio.file.Files.readString(goldSvc, StandardCharsets.UTF_8);
            expect(src.contains("rankingRebuilding") && src.contains("Long.parseLong")
                            && !src.contains("Thread.sleep("),
                    "GoldService 金币榜重建必须单飞互斥、使用 Long.parseLong 防溢出且禁止 Thread.sleep");
        }
        java.nio.file.Path ticketSvc = repoRoot.resolve("backend/api/src/main/java/com/j/joker/operations/PlayerTicketService.java");
        if (java.nio.file.Files.exists(ticketSvc)) {
            String src = java.nio.file.Files.readString(ticketSvc, StandardCharsets.UTF_8);
            expect(src.contains("select(\"t_user\", \"userid\").where(field(\"userid\").eq(uid)).forUpdate()"),
                    "PlayerTicketService.createTicket 必须先锁 t_user 行再检查未完结工单上限");
        }
        java.nio.file.Path opsRec = repoRoot.resolve("backend/api/src/main/java/com/j/joker/operations/OperationsRecords.java");
        if (java.nio.file.Files.exists(opsRec)) {
            String src = java.nio.file.Files.readString(opsRec, StandardCharsets.UTF_8);
            expect(src.contains("kind.equals(\"exchanges\") && !\"1\".equals(String.valueOf(previous.getFirst().get(\"category_type\")))"),
                    "OperationsRecords.deleteContent 删除积分商品时必须限定 category_type = 1");
        }
        java.nio.file.Path finJsx = repoRoot.resolve("client/ops/src/Finance.jsx");
        if (java.nio.file.Files.exists(finJsx)) {
            String src = java.nio.file.Files.readString(finJsx, StandardCharsets.UTF_8);
            expect(src.contains("import { Dialog, Form, Report, SelectView, Tabs,"),
                    "Finance.jsx 必须导入 Tabs 防止 AgentLeaderboard 渲染时 ReferenceError");
        }
        java.nio.file.Path comJsx = repoRoot.resolve("client/ops/src/Commerce.jsx");
        if (java.nio.file.Files.exists(comJsx)) {
            String src = java.nio.file.Files.readString(comJsx, StandardCharsets.UTF_8);
            expect(!src.contains("sync.message || (notice && { text: notice })"),
                    "Commerce.jsx 不得引用未定义变量 notice");
        }
    }

    /** Wave 40 回归：实时牌桌监控/支付转化漏斗/客服SLA效能、手工建单修复、限流防清零、时序侧信道、俱乐部越权与前端14项缺陷清零。 */
    private static void verifyWave40HardeningAndFeatures() throws Exception {
        // 1. LiveRoomMonitorService 参数校验与卡局判定（>15s 且未封盘）
        LiveRoomMonitorService.validateParams("all", 101, 50);
        LiveRoomMonitorService.validateParams("ACTIVE", null, 100);
        LiveRoomMonitorService.validateCsvSection("hundred");
        LiveRoomMonitorService.validateCsvSection("friend");
        LiveRoomMonitorService.validateCsvSection("douniu");
        boolean badPhase = false;
        try {
            LiveRoomMonitorService.validateParams("INVALID", null, 50);
        } catch (ResponseStatusException expected) {
            badPhase = true;
        }
        expect(badPhase, "LiveRoomMonitorService 必须拒绝非法 phase 参数");
        boolean badSec = false;
        try {
            LiveRoomMonitorService.validateCsvSection("orders");
        } catch (ResponseStatusException expected) {
            badSec = true;
        }
        expect(badSec, "LiveRoomMonitorService 必须拒绝非法导出分区");
        long now = 1_700_000_000_000L;
        expect(LiveRoomMonitorService.isRoundStuck(null, now - 16_000L, now),
                "超过截止时间 15s 且未封盘应触发卡局预警");
        expect(!LiveRoomMonitorService.isRoundStuck(null, now - 10_000L, now),
                "超时不足 15s 不应误报卡局");
        expect(!LiveRoomMonitorService.isRoundStuck(now - 1_000L, now - 60_000L, now),
                "已封盘局次不应误报卡局");

        // 2. PaymentFunnelService 参数校验、转化率计算与渠道健康度分级
        expect("".equals(PaymentFunnelService.validateParams(7, "", 30)), "PaymentFunnelService 合法参数必须通过");
        expect("unassigned".equals(PaymentFunnelService.validateParams(30, "unassigned", 60)), "PaymentFunnelService 支持 unassigned 渠道");
        PaymentFunnelService.validateCsvSection("channels");
        PaymentFunnelService.validateCsvSection("stale");
        boolean badDays = false;
        try {
            PaymentFunnelService.validateParams(90, "", 30);
        } catch (ResponseStatusException expected) {
            badDays = true;
        }
        expect(badDays, "PaymentFunnelService 必须拒绝非 1/7/14/30 的窗口");
        expect(PaymentFunnelService.computeRatePct(3, 4) == 75.0 && PaymentFunnelService.computeRatePct(0, 0) == 0.0,
                "PaymentFunnelService 转化率计算须保留 1 位小数并防除零");
        expect("critical".equals(PaymentFunnelService.classifyChannelHealth(5, 0)),
                "通道 >=5 单零成功必须判定 critical");
        expect("degraded".equals(PaymentFunnelService.classifyChannelHealth(10, 4)),
                "通道 >=10 单成功率 <50% 必须判定 degraded");
        expect("healthy".equals(PaymentFunnelService.classifyChannelHealth(10, 6)),
                "通道 >=10 单成功率 >=50% 必须判定 healthy");

        // 3. RateLimiter 行为测试：不同 key 隔离、超过上限拒绝且绝不清零其他活跃窗口
        String k1 = "wave40-test-k1-" + System.nanoTime();
        String k2 = "wave40-test-k2-" + System.nanoTime();
        expect(com.j.joker.utils.RateLimiter.allow("w40", null, k1, 0, 2, 60_000L), "第1次请求应放行");
        expect(com.j.joker.utils.RateLimiter.allow("w40", null, k1, 0, 2, 60_000L), "第2次请求应放行");
        expect(!com.j.joker.utils.RateLimiter.allow("w40", null, k1, 0, 2, 60_000L), "第3次请求必须被限流");
        expect(com.j.joker.utils.RateLimiter.allow("w40", null, k2, 0, 1, 60_000L), "独立 key 不受影响");
        expect(!com.j.joker.utils.RateLimiter.allow("w40", null, k1, 0, 2, 60_000L), "k1 窗口必须保持生效");

        // 4. 审计导出动作登记完整性
        var exportActions = AuditHistory.ACTION_CATEGORIES.get("data_exports");
        for (String act : List.of("导出实时牌桌监控", "导出支付转化与掉单诊断", "导出客服SLA效能报表")) {
            expect(exportActions != null && exportActions.contains(act),
                    "AuditHistory data_exports 必须包含 Wave 40 导出动作: " + act);
        }

        // 5. 后端安全、SQL 隐私隔离与前端 14 项修复源码契约校验
        java.nio.file.Path repoRoot = java.nio.file.Path.of("").toAbsolutePath();
        if (repoRoot.endsWith("api")) repoRoot = repoRoot.getParent().getParent();

        String monitorXml = java.nio.file.Files.readString(
                repoRoot.resolve("backend/api/src/main/resources/mapper/LiveRoomMonitorMapper.xml"), StandardCharsets.UTF_8);
        int hrStart = monitorXml.indexOf("id=\"listHundredRoundsByIds\"");
        int hrEnd = monitorXml.indexOf("</select>", hrStart);
        expect(hrStart > 0 && hrEnd > hrStart
                        && !monitorXml.substring(hrStart, hrEnd).toLowerCase(java.util.Locale.ROOT).contains("cards"),
                "LiveRoomMonitorMapper.xml listHundredRoundsByIds 严禁查询 joker_hundred_round.cards 未开奖牌面");
        String dutyXml = java.nio.file.Files.readString(
                repoRoot.resolve("backend/api/src/main/resources/mapper/DutyMapper.xml"), StandardCharsets.UTF_8);
        expect(dutyXml.contains("LIMIT 20000") && dutyXml.contains("LIMIT 50000")
                        && dutyXml.contains("#{cutoff30m}") && dutyXml.contains("#{nowLocal}"),
                "DutyMapper.xml 必须采用 PK 有界裁剪并全部使用 Java 北京时间参数");
        String wbSrc = java.nio.file.Files.readString(
                repoRoot.resolve("backend/api/src/main/java/com/j/joker/operations/WorkbenchActions.java"), StandardCharsets.UTF_8);
        expect(wbSrc.contains("\"cardnum\"") && wbSrc.contains("\"parentid\"") && !wbSrc.contains("\"parent_id\""),
                "WorkbenchActions.createOrder 必须使用真实列名 cardnum 与 parentid");
        String rlSrc = java.nio.file.Files.readString(
                repoRoot.resolve("backend/api/src/main/java/com/j/joker/utils/RateLimiter.java"), StandardCharsets.UTF_8);
        expect(!rlSrc.contains("BUCKETS.clear()") && rlSrc.contains("pruneExpired"),
                "RateLimiter 禁止全局 BUCKETS.clear()，必须按过期窗口裁剪并满容 fail-closed");
        String pay980Src = java.nio.file.Files.readString(
                repoRoot.resolve("backend/api/src/main/java/com/j/joker/controller/charge/PayBy980Controller.java"), StandardCharsets.UTF_8);
        expect(!pay980Src.contains("orderRateBuckets.clear()") && pay980Src.contains("RateLimiter.check(") && pay980Src.contains("\"pay:order\""),
                "PayBy980Controller 必须复用 RateLimiter 替代全局 clear");
        String opsCtrlSrc = java.nio.file.Files.readString(
                repoRoot.resolve("backend/api/src/main/java/com/j/joker/operations/OperationsController.java"), StandardCharsets.UTF_8);
        String agCtrlSrc = java.nio.file.Files.readString(
                repoRoot.resolve("backend/api/src/main/java/com/j/joker/operations/AgencyController.java"), StandardCharsets.UTF_8);
        expect(opsCtrlSrc.contains("ip@") && opsCtrlSrc.contains("DUMMY_HASH")
                        && agCtrlSrc.contains("ipThrottleKey") && agCtrlSrc.contains("DUMMY_HASH"),
                "OperationsController 与 AgencyController 登录限流必须包含 IP 维度与恒定耗时 PBKDF2 防时序侧信道");
        String clubCtrlSrc = java.nio.file.Files.readString(
                repoRoot.resolve("backend/api/src/main/java/com/j/joker/club/ClubManagementController.java"), StandardCharsets.UTF_8);
        expect(clubCtrlSrc.contains("verifySubtreeCapsUnderParent"),
                "ClubManagementController 变更上级必须校验整个迁移子树合伙人抽水上限");
        String freeGameSrc = java.nio.file.Files.readString(
                repoRoot.resolve("backend/api/src/main/java/com/j/joker/service/game/FreeGameService.java"), StandardCharsets.UTF_8);
        expect(freeGameSrc.contains("joinGamePoint") && freeGameSrc.contains("gameconfigService.selectAll(groupId, level, null)"),
                "FreeGameService 必须强制套用模板 joinGamePoint 并阻断省略 configId 绕过俱乐部 302 收费模板");
        String userSvcSrc = java.nio.file.Files.readString(
                repoRoot.resolve("backend/api/src/main/java/com/j/joker/service/common/UserService.java"), StandardCharsets.UTF_8);
        expect(userSvcSrc.contains("PhonePasswords.encode(\"dummy-phone-login-guard\")"),
                "UserService 必须使用合法 PBKDF2 占位哈希消除手机登录用户枚举时序侧信道");
        String pidSrc = java.nio.file.Files.readString(
                repoRoot.resolve("backend/api/src/main/java/com/j/joker/operations/PlayerIdentityController.java"), StandardCharsets.UTF_8);
        expect(pidSrc.contains("\"id:wxlogin\"") && pidSrc.contains("\"id:relaycb\"")
                        && pidSrc.contains("\"id:relaypoll\"") && pidSrc.contains("\"id:relayqr\""),
                "PlayerIdentityController 微信登录与中继端点必须启用分级限流");
        String agRegSrc = java.nio.file.Files.readString(
                repoRoot.resolve("backend/api/src/main/java/com/j/joker/service/player/AgentRegistration.java"), StandardCharsets.UTF_8);
        expect(agRegSrc.contains("LOGIN_LOCK_STRIPES") && agRegSrc.contains("\"pbkdf2:\" + com.j.joker.operations.OperatorAccounts.encode("),
                "AgentRegistration 必须使用分段锁防并发重名并采用 PBKDF2 哈希");

        // 前端关键缺陷修复校验
        String vipJsx = java.nio.file.Files.readString(repoRoot.resolve("client/ops/src/VipChurnRadar.jsx"), StandardCharsets.UTF_8);
        expect(vipJsx.contains("onSave={async (v) =>") && vipJsx.contains("type: \"textarea\"") && !vipJsx.contains("op-filters"),
                "VipChurnRadar.jsx 必须修复 Dialog onSave/close、textarea 与 op-filter 样式类");
        String uiJsx = java.nio.file.Files.readString(repoRoot.resolve("client/ops/src/ui.jsx"), StandardCharsets.UTF_8);
        expect(uiJsx.contains("htmlType={htmlType"), "ui.jsx Action 必须透传 htmlType 修复表单筛选提交");
        String dutyJsx = java.nio.file.Files.readString(repoRoot.resolve("client/ops/src/DutyDesk.jsx"), StandardCharsets.UTF_8);
        expect(dutyJsx.contains("row.businessDay ?? row.business_day") && dutyJsx.contains("row.billAmount ?? row.bill_amount"),
                "DutyDesk.jsx 必须兼容驼峰与下划线对账字段");
    }

    /** Wave 41 回归：虚拟经济产消、留存LTV队列、牌局洗分风控、新号积分防双倍、调度回滚隔离、邀请防劫持与前端19项缺陷修复。 */
    private static void verifyWave41FeaturesAndHardening() throws Exception {
        // 1. EconomyBalanceService 参数校验、分片列白名单与集中度核算
        expect("gold".equals(EconomyBalanceService.validateParams(7, "")), "默认大户口径应为 gold");
        expect("vault".equals(EconomyBalanceService.validateParams(30, "vault")), "支持 vault 口径");
        EconomyBalanceService.validateCsvSection("flows");
        EconomyBalanceService.validateCsvSection("whales");
        expect("money_repository".equals(EconomyBalanceService.shardColumnForWhaleKind("vault")), "vault 须映射到 money_repository");
        expect(EconomyBalanceService.computeConcentrationPct(500, 1000) == 50.0
                        && EconomyBalanceService.computeConcentrationPct(100, 0) == 0.0,
                "集中度百分比计算须防除零并保留两位小数");
        boolean badEcoDays = false;
        try {
            EconomyBalanceService.validateParams(14, "gold");
        } catch (ResponseStatusException expected) {
            badEcoDays = true;
        }
        expect(badEcoDays, "EconomyBalanceService 必须拒绝非 1/7/30 窗口");

        // 2. CohortAnalyticsService 参数校验与未满周期 null 语义
        expect("agent".equals(CohortAnalyticsService.validateParams(14, "agent", 10L)), "合法队列参数应通过");
        expect(CohortAnalyticsService.maturedRatePct(5, 10, 6, 7) == null, "未满 7 天队列 R7 必须返回 null");
        expect(Double.valueOf(50.0).equals(CohortAnalyticsService.maturedRatePct(5, 10, 7, 7)), "满 7 天队列 R7 应准确计算为 50.0");
        expect(CohortAnalyticsService.maturedLtv(new java.math.BigDecimal("100"), 10, 2, 7) == null, "未满周期 LTV 必须返回 null");
        expect("10.00".equals(CohortAnalyticsService.maturedLtv(new java.math.BigDecimal("100"), 10, 7, 7)), "满周期 LTV 应准确计算为 10.00");

        // 3. GameRiskService 窗口校验与风险分级逻辑
        GameRiskService.validateWindow(24);
        GameRiskService.validateWindow(168);
        GameRiskService.validateCsvSection("collusionPairs");
        GameRiskService.validateCsvSection("giftHubs");
        expect("high".equals(GameRiskService.classifyPnlSeverity(15, 76.0, 1000)), "高胜率大样本必须标 high");
        expect("high".equals(GameRiskService.classifyCollusionSeverity(3, 5000, true)), "同 IP 庄闲输血 >=3 局必须标 high");
        expect("medium".equals(GameRiskService.classifyCollusionSeverity(5, 1000, false)), "异 IP >=5 局应标 medium");
        expect("high".equals(GameRiskService.classifyGiftPairSeverity(4, 5000, 5000, false)), "双向互刷 >=4 笔必须标 high");
        expect("high".equals(GameRiskService.classifyGiftPairSeverity(3, 5000, 0, true)), "同 IP 互赠 >=3 笔必须标 high");

        // 4. 审计导出动作登记完整性
        var exportActions = AuditHistory.ACTION_CATEGORIES.get("data_exports");
        for (String act : List.of("导出虚拟经济产消报表", "导出玩家留存与转化队列", "导出牌局盈亏与洗分风控")) {
            expect(exportActions != null && exportActions.contains(act),
                    "AuditHistory data_exports 必须包含 Wave 41 导出动作: " + act);
        }

        // 5. 后端安全、零时区依赖、财务权限隔离与前端核心修复源码契约校验
        java.nio.file.Path repoRoot = java.nio.file.Path.of("").toAbsolutePath();
        if (repoRoot.endsWith("api")) repoRoot = repoRoot.getParent().getParent();

        String playerSvc = java.nio.file.Files.readString(
                repoRoot.resolve("backend/api/src/main/java/com/j/joker/service/player/PlayerService.java"), StandardCharsets.UTF_8);
        expect(!playerSvc.contains("freeGameTotalMapper.insert(freeGameTotal)"),
                "PlayerService 不得重复插入 t_free_game_total 导致新账号双倍积分与 uq_user_id 冲突");

        String closeSvc = java.nio.file.Files.readString(
                repoRoot.resolve("backend/api/src/main/java/com/j/joker/service/schedule/scheduleCloseGameService.java"), StandardCharsets.UTF_8);
        String jifenSvc = java.nio.file.Files.readString(
                repoRoot.resolve("backend/api/src/main/java/com/j/joker/service/schedule/scheduleJifenProfitService.java"), StandardCharsets.UTF_8);
        expect(closeSvc.contains("PROPAGATION_NESTED") && closeSvc.contains("TxSync.afterCommit")
                        && jifenSvc.contains("TxSync.afterCommit"),
                "scheduleCloseGameService 与 scheduleJifenProfitService 必须使用 TxSync.afterCommit 延迟 Redis 变更并隔离保存点");

        String gpSvc = java.nio.file.Files.readString(
                repoRoot.resolve("backend/api/src/main/java/com/j/joker/service/playerGroup/TGroupPlayerService.java"), StandardCharsets.UTF_8);
        expect(!gpSvc.contains("uplineMember = byCode;") && gpSvc.contains("Objects.equals(tpg.getUpPlayerId(), xyUid)"),
                "TGroupPlayerService 必须封堵 inviteCode 抽水劫持并防护 updateClubThresholdValue 空指针");

        String clXml = java.nio.file.Files.readString(
                repoRoot.resolve("backend/api/src/main/resources/mapper/ClubLeaderboardMapper.xml"), StandardCharsets.UTF_8);
        String rrXml = java.nio.file.Files.readString(
                repoRoot.resolve("backend/api/src/main/resources/mapper/RiskRadarMapper.xml"), StandardCharsets.UTF_8);
        expect(clXml.contains("LIKE CONCAT('%', #{key}, '%') ESCAPE") && rrXml.contains("LIKE CONCAT('%', #{likeKey}, '%') ESCAPE"),
                "ClubLeaderboardMapper 与 RiskRadarMapper LIKE 查询必须包含 % 通配符与 ESCAPE");

        String wbRep = java.nio.file.Files.readString(
                repoRoot.resolve("backend/api/src/main/java/com/j/joker/operations/WorkbenchReports.java"), StandardCharsets.UTF_8);
        expect(wbRep.contains("opsTrendMapper.dailyRevenue(sevenDayStart, tomorrowStart)")
                        && wbRep.contains("auth.permitAny(req, \"ledger\", \"system\")"),
                "WorkbenchReports overview 必须走 SQL 聚合且 game-risk 严格限定 ledger/system");

        String vipSvc = java.nio.file.Files.readString(
                repoRoot.resolve("backend/api/src/main/java/com/j/joker/operations/VipChurnService.java"), StandardCharsets.UTF_8);
        expect(vipSvc.contains("Math.floorMod(uid, 10)") && !vipSvc.contains("uid.intValue()"),
                "VipChurnService 分片取模不得截断 64 位 UID");

        String cohortXml = java.nio.file.Files.readString(
                repoRoot.resolve("backend/api/src/main/resources/mapper/CohortAnalyticsMapper.xml"), StandardCharsets.UTF_8);
        expect(!cohortXml.contains("CONVERT_TZ"),
                "CohortAnalyticsMapper.xml 不得依赖 MySQL CONVERT_TZ 时区表");

        String gameRiskXml = java.nio.file.Files.readString(
                repoRoot.resolve("backend/api/src/main/resources/mapper/GameRiskMapper.xml"), StandardCharsets.UTF_8);
        int grStart = gameRiskXml.indexOf("id=\"listClosedHundredRounds\"");
        int grEnd = gameRiskXml.indexOf("</select>", grStart);
        expect(grStart > 0 && grEnd > grStart && !gameRiskXml.substring(grStart, grEnd).toLowerCase(java.util.Locale.ROOT).contains("cards"),
                "GameRiskMapper.xml listClosedHundredRounds 严禁查询 joker_hundred_round.cards");

        String dutyWb = java.nio.file.Files.readString(
                repoRoot.resolve("backend/api/src/main/java/com/j/joker/operations/DutyWorkbench.java"), StandardCharsets.UTF_8);
        expect(dutyWb.contains("\"hourly\""), "DutyWorkbench.exportSlaCsv 必须支持 hourly 分区导出");

        // 前端核心修复契约
        String lrmJsx = java.nio.file.Files.readString(repoRoot.resolve("client/ops/src/LiveRoomMonitor.jsx"), StandardCharsets.UTF_8);
        expect(lrmJsx.contains("groupId={inspectClub}") && lrmJsx.contains("initial={{ kind: inspectRoom.kind")
                        && lrmJsx.contains("navigate(\"rooms\", { tab: \"games\" })") && lrmJsx.contains("resource.reload(true)"),
                "LiveRoomMonitor.jsx 必须修复 ClubOverview groupId、RoomLookup initial、调参跳转与静默轮询");
        String rrJsx = java.nio.file.Files.readString(repoRoot.resolve("client/ops/src/RiskRadar.jsx"), StandardCharsets.UTF_8);
        expect(rrJsx.contains("autoExpandedRef") && !rrJsx.contains("(expanded || highAlerts > 0)"),
                "RiskRadar.jsx 必须修复高危告警下折叠按钮失效缺陷");
        String cqJsx = java.nio.file.Files.readString(repoRoot.resolve("client/ops/src/CaseQueue.jsx"), StandardCharsets.UTF_8);
        expect(cqJsx.contains("key={props.initialId}") && cqJsx.contains("[initialCaseId, navSeq]"),
                "CaseQueue.jsx 必须为嵌入式工单台绑定 key 并响应 navSeq 重复跳转");
        String scJsx = java.nio.file.Files.readString(repoRoot.resolve("client/ops/src/SelectControl.jsx"), StandardCharsets.UTF_8);
        expect(scJsx.contains("aria-activedescendant="), "SelectControl.jsx 必须补齐 aria-activedescendant 无障碍属性");
    }

    /** Wave 42 回归：代理分佣瀑布对账与沉睡召回、玩法热度与解散诊断、全局跨实体秒查权限隔离、批量指派及支付/房卡/前端22项修复。 */
    private static void verifyWave42FeaturesAndHardening() throws Exception {
        // 1. AgencyStatementService 参数校验与层级标签
        var range = AgencyStatementService.normalizeDateRange(
                java.time.LocalDate.of(2026, 10, 1), java.time.LocalDate.of(2026, 12, 31));
        expect(range.length == 2 && range[0].equals(java.time.LocalDate.of(2026, 10, 1)),
                "92 天对账区间应通过");
        boolean badSpan = false;
        try {
            AgencyStatementService.normalizeDateRange(
                    java.time.LocalDate.of(2026, 1, 1), java.time.LocalDate.of(2026, 5, 1));
        } catch (ResponseStatusException expected) {
            badSpan = true;
        }
        expect(badSpan, "超过 93 天的对账区间必须被拒绝");
        expect("L1".equals(AgencyStatementService.validateTier("L1"))
                        && "直属一级".equals(AgencyStatementService.tierLabel("L1"))
                        && "三级分润".equals(AgencyStatementService.tierLabel("L3")),
                "代理分润层级校验与中文标签必须正确");
        AgencyStatementService.validateRecallParams(7, 5000L, 180, 100, 500);
        boolean badRecallDays = false;
        try {
            AgencyStatementService.validateRecallParams(15, 5000L, 180, 100, 500);
        } catch (ResponseStatusException expected) {
            badRecallDays = true;
        }
        expect(badRecallDays, "沉睡会员召回必须拒绝非 7/14/30 的沉默天数");

        // 2. PlaystyleDiagnosticsService 参数校验与环比/占比公式
        expect("friend".equals(PlaystyleDiagnosticsService.validateParams(7, "friend")), "合法玩法诊断参数应通过");
        PlaystyleDiagnosticsService.validateCsvSection("playstyles");
        PlaystyleDiagnosticsService.validateCsvSection("hourly");
        PlaystyleDiagnosticsService.validateCsvSection("anomalies");
        expect(Double.valueOf(50.0).equals(PlaystyleDiagnosticsService.growthDeltaPct(15, 10))
                        && Double.valueOf(100.0).equals(PlaystyleDiagnosticsService.growthDeltaPct(5, 0))
                        && Double.valueOf(0.0).equals(PlaystyleDiagnosticsService.growthDeltaPct(0, 0)),
                "玩法环比增长公式必须准确且防除零");
        expect(PlaystyleDiagnosticsService.pct(3, 10) == 30.0 && PlaystyleDiagnosticsService.ratio(5.0, 2) == 2.5,
                "玩法占比与桌均耗卡计算必须准确");

        // 3. QuickSearchService 严格岗位分桶隔离（support 绝不含 orders/agents，finance 绝不含 players/rooms/tickets/clubs）
        expect("10001".equals(QuickSearchService.validateQuery("  10001  ")), "QuickSearch 须裁剪关键词首尾空白");
        var supportBuckets = QuickSearchService.allowedBuckets(Set.of("players", "rooms", "tickets", "clubs", "promotion"));
        expect(supportBuckets.contains("players") && supportBuckets.contains("rooms")
                        && supportBuckets.contains("tickets") && supportBuckets.contains("clubs")
                        && !supportBuckets.contains("orders") && !supportBuckets.contains("agents")
                        && !supportBuckets.contains("redemptions"),
                "support 岗位全局秒查绝不得包含 orders/agents/redemptions 财务或代理分桶");
        var financeBuckets = QuickSearchService.allowedBuckets(Set.of("ledger", "orders", "financeWrite"));
        expect(financeBuckets.equals(Set.of("orders")),
                "finance 岗位全局秒查只能访问 orders 分桶，严禁穿透玩家/牌桌/工单/俱乐部");

        // 4. GameRiskService CSV 须同时包含最大单局赢与最大单局亏列
        var riskOut = new java.io.ByteArrayOutputStream();
        new GameRiskService(null, new com.fasterxml.jackson.databind.ObjectMapper())
                .writeCsv(riskOut, "hundredPnl", Map.of("topWinners", List.of(), "topLosers", List.of()));
        String riskCsvHeader = riskOut.toString(StandardCharsets.UTF_8);
        expect(riskCsvHeader.contains("最大单局赢") && riskCsvHeader.contains("最大单局亏"),
                "GameRiskService hundredPnl CSV 必须包含最大单局亏列");

        // 5. 审计动作登记完整性
        var exportActions = AuditHistory.ACTION_CATEGORIES.get("data_exports");
        for (String act : List.of("导出代理分佣对账明细", "导出代理沉睡会员召回", "导出玩法热度与解散诊断")) {
            expect(exportActions != null && exportActions.contains(act),
                    "AuditHistory data_exports 必须包含 Wave 42 导出动作: " + act);
        }
        var ticketActions = AuditHistory.ACTION_CATEGORIES.get("tickets_chat");
        expect(ticketActions != null && ticketActions.contains("批量指派工单"),
                "AuditHistory tickets_chat 必须包含 批量指派工单");

        // 6. 后端安全、零泄牌/零IDOR 与前端关键修复源码契约校验
        java.nio.file.Path repoRoot = java.nio.file.Path.of("").toAbsolutePath();
        if (repoRoot.endsWith("api")) repoRoot = repoRoot.getParent().getParent();

        String closeSvc = java.nio.file.Files.readString(
                repoRoot.resolve("backend/api/src/main/java/com/j/joker/service/schedule/scheduleCloseGameService.java"), StandardCharsets.UTF_8);
        expect(closeSvc.contains("Constants.curGroupMasterRoomCard") && closeSvc.contains("refundClubOwnerId > 0L"),
                "scheduleCloseGameService 必须从 baseCacheController 读取 curGroupMasterRoomCard 并严格校验 refundClubOwnerId > 0L");

        String pay980Ctrl = java.nio.file.Files.readString(
                repoRoot.resolve("backend/api/src/main/java/com/j/joker/controller/charge/PayBy980Controller.java"), StandardCharsets.UTF_8);
        String pay980Svc = java.nio.file.Files.readString(
                repoRoot.resolve("backend/api/src/main/java/com/j/joker/service/charge/PayBy980Service.java"), StandardCharsets.UTF_8);
        expect(pay980Svc.contains("\"biqi\".equals(order.getJokerChannel())")
                        && pay980Ctrl.contains("mazhifu.codepayId")
                        && pay980Ctrl.contains("shanyun.merchantId"),
                "PayBy980Controller/Service 必须加固 BiQi 签名/渠道/金额校验与 MaZhiFu/ShanYun 商户号校验");

        String agCtrl = java.nio.file.Files.readString(
                repoRoot.resolve("backend/api/src/main/java/com/j/joker/operations/AgencyController.java"), StandardCharsets.UTF_8);
        int lockIdx = agCtrl.indexOf(".where(field(\"id\").eq(agent.id())).and(field(\"status\").eq(1)).forUpdate()");
        int dupIdx = agCtrl.indexOf("select(\"joker_agent_settlement\",", lockIdx);
        expect(lockIdx > 0 && dupIdx > lockIdx && agCtrl.contains("@GetMapping(\"/statement\")")
                        && agCtrl.contains("@GetMapping(\"/member-recall\")"),
                "AgencyController createSettlement 必须先锁代理行再查 requestId 幂等，并暴露对账与召回端点");

        String pgSvc = java.nio.file.Files.readString(
                repoRoot.resolve("backend/api/src/main/java/com/j/joker/service/playerGroup/TPlayerGroupService.java"), StandardCharsets.UTF_8);
        String gpSvc = java.nio.file.Files.readString(
                repoRoot.resolve("backend/api/src/main/java/com/j/joker/service/playerGroup/TGroupPlayerService.java"), StandardCharsets.UTF_8);
        String gmCtrl = java.nio.file.Files.readString(
                repoRoot.resolve("backend/api/src/main/java/com/j/joker/controller/common/GameMessageController.java"), StandardCharsets.UTF_8);
        expect(pgSvc.contains("removeManager") && pgSvc.contains("removeRoleType")
                        && gpSvc.contains("lockClub(groupId)") && gmCtrl.contains("\"gm:upload\""),
                "俱乐部合伙人/管理员缓存撤销与 GameMessageController 上传限流必须到位");

        String diagXml = java.nio.file.Files.readString(
                repoRoot.resolve("backend/api/src/main/resources/mapper/PlaystyleDiagnosticsMapper.xml"), StandardCharsets.UTF_8);
        int pdStart = diagXml.indexOf("id=\"listClosedHundredRounds\"");
        int pdEnd = diagXml.indexOf("</select>", pdStart);
        expect(pdStart > 0 && pdEnd > pdStart && !diagXml.substring(pdStart, pdEnd).toLowerCase(java.util.Locale.ROOT).contains("cards"),
                "PlaystyleDiagnosticsMapper.xml 严禁查询 joker_hundred_round.cards");

        String stXml = java.nio.file.Files.readString(
                repoRoot.resolve("backend/api/src/main/resources/mapper/AgencyStatementMapper.xml"), StandardCharsets.UTF_8);
        expect(stXml.contains("u.agent_id = #{agentId}") && !stXml.contains("surplus"),
                "AgencyStatementMapper.xml 必须严格绑定 u.agent_id 防止跨代理越权且不泄露 surplus");

        // 前端第 42 轮关键特性与样式修复契约
        String styleCss = java.nio.file.Files.readString(repoRoot.resolve("client/ops/src/style.css"), StandardCharsets.UTF_8);
        String auditJsx = java.nio.file.Files.readString(repoRoot.resolve("client/ops/src/AuditHistory.jsx"), StandardCharsets.UTF_8);
        String ecoJsx = java.nio.file.Files.readString(repoRoot.resolve("client/ops/src/EconomyBalance.jsx"), StandardCharsets.UTF_8);
        String grJsx = java.nio.file.Files.readString(repoRoot.resolve("client/ops/src/GameRiskCenter.jsx"), StandardCharsets.UTF_8);
        String agJsx = java.nio.file.Files.readString(repoRoot.resolve("client/ops/src/Agency.jsx"), StandardCharsets.UTF_8);
        expect(styleCss.contains(".table-scroll .record-actions .op-action-danger")
                        && auditJsx.contains("PLAYER_UID_AUDIT_ACTIONS")
                        && ecoJsx.contains("openGameRisk") && ecoJsx.contains("op-num-bad")
                        && grJsx.contains("worstSingleLoss")
                        && agJsx.contains("AgencyStatement") && agJsx.contains("AgencyMemberRecall")
                        && java.nio.file.Files.exists(repoRoot.resolve("client/ops/src/CommandPalette.jsx"))
                        && java.nio.file.Files.exists(repoRoot.resolve("client/ops/src/PlaystyleDiagnostics.jsx")),
                "前端第 42 轮命令面板、玩法诊断、代理对账/召回与高优先级样式/数据修复必须全部落地");
    }

    /** Wave 43 回归验证：保险柜口径、时区与 SQL 边界修正、留存 30 日达标、异常签名聚类、推广漏斗财务隔离、玩家关联图谱隔离与前端修复。 */
    private static void verifyWave43FeaturesAndHardening() throws Exception {
        // 1. Safebox type 权威映射（0=存入保险柜, 1=取出至钱包, 3=提取房主收益）
        expect("存入保险柜".equals(PlayerServiceProfile.vaultTypeLabel(0))
                        && "取出至钱包".equals(PlayerServiceProfile.vaultTypeLabel(1))
                        && "提取房主收益".equals(PlayerServiceProfile.vaultTypeLabel(3)),
                "PlayerServiceProfile.vaultTypeLabel 必须匹配 repository_access_record 真实写入口径 0/1/3");

        // 2. LiveRoomMonitorService 场次名须与权威 FriendRules / OperationsGameCatalog 完全一致
        expect("跑得快".equals(LiveRoomMonitorService.levelLabel(325))
                        && "新十三水".equals(LiveRoomMonitorService.levelLabel(365))
                        && "欢乐金花".equals(LiveRoomMonitorService.levelLabel(317))
                        && "牌九".equals(LiveRoomMonitorService.levelLabel(315)),
                "LiveRoomMonitorService.levelLabel 必须与 OperationsGameCatalog 权威场次名一致");

        // 3. CohortAnalyticsService 30 日窗口必须覆盖 ageDays == 30，使 r30Pct 与 avgR30Pct 可达
        java.time.LocalDate today = java.time.LocalDate.now(AgentDailyReports.BUSINESS_ZONE);
        String d30Str = today.minusDays(30).toString();
        var cohortMapper = (com.j.joker.mapper.CohortAnalyticsMapper) java.lang.reflect.Proxy.newProxyInstance(
                OperationsLogicCheck.class.getClassLoader(),
                new Class<?>[]{com.j.joker.mapper.CohortAnalyticsMapper.class},
                (proxy, method, args) -> {
                    if ("cohortRetention".equals(method.getName())) {
                        return List.of(Map.of(
                                "cohort_day", d30Str,
                                "new_users", 20L,
                                "agent_users", 10L,
                                "organic_users", 10L,
                                "r1_cnt", 15L,
                                "r3_cnt", 12L,
                                "r7_cnt", 10L,
                                "r14_cnt", 8L,
                                "r30_cnt", 6L));
                    }
                    return List.of();
                });
        Map<String, Object> cohortRes = new CohortAnalyticsService(cohortMapper).analyze(30, "all", null, false);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> cohortRows = (List<Map<String, Object>>) cohortRes.get("rows");
        @SuppressWarnings("unchecked")
        Map<String, Object> cohortSum = (Map<String, Object>) cohortRes.get("summary");
        expect(cohortRows.size() == 31
                        && Long.valueOf(30L).equals(cohortRows.getLast().get("ageDays"))
                        && Double.valueOf(30.0).equals(cohortRows.getLast().get("r30Pct"))
                        && Double.valueOf(30.0).equals(cohortSum.get("avgR30Pct")),
                "CohortAnalyticsService 30 日窗口必须生成 31 行且 D-30 队列的 r30Pct/avgR30Pct 可达");

        // 4. CrashDiagnosticsService 签名归一化、环比激增判定与 CSV 导出
        String sigA = CrashDiagnosticsService.normalizeSignature(
                "stack traceback:\n2026-12-26 10:12:03 [ERR] uid=100861 table: 0x7f9a0123 ip 192.168.1.55 room=889911 nil value\nline2");
        String sigB = CrashDiagnosticsService.normalizeSignature(
                "2026-12-27 22:01:09 [ERR] uid=200999 table: 0x12ab9900 ip 10.0.0.8 room=112233 nil value");
        expect(sigA.equals(sigB) && sigA.contains("<TS>") && sigA.contains("<PTR>") && sigA.contains("<IP>"),
                "CrashDiagnosticsService.normalizeSignature 必须归一化时间戳、指针、IP 与 UID/房号为一致签名");
        expect("NEW".equals(CrashDiagnosticsService.classifySpikeBadge(5, 0, null))
                        && "SPIKE".equals(CrashDiagnosticsService.classifySpikeBadge(10, 4, 150.0))
                        && "RISING".equals(CrashDiagnosticsService.classifySpikeBadge(8, 5, 60.0))
                        && "STABLE".equals(CrashDiagnosticsService.classifySpikeBadge(2, 0, null)),
                "CrashDiagnosticsService 环比激增徽标分类必须准确");

        // 5. PromotionFunnelService: support (canRevenue=false) 绝不触碰 ims_tporders，绝不返回财务字段
        boolean[] orderQueryCalled = {false};
        var promoMapper = (com.j.joker.mapper.PromotionFunnelMapper) java.lang.reflect.Proxy.newProxyInstance(
                OperationsLogicCheck.class.getClassLoader(),
                new Class<?>[]{com.j.joker.mapper.PromotionFunnelMapper.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "listWindowPaidOrders" -> {
                        orderQueryCalled[0] = true;
                        yield List.of(Map.of("uid", 2001L, "order_count", 2L, "total_yuan", new java.math.BigDecimal("198.00")));
                    }
                    case "listRecentBindings" -> List.of(Map.of(
                            "id", 1L, "user_id", 2001L, "promoter_id", 1001L,
                            "promoter_name", "推广员A", "date", java.time.LocalDateTime.now(AgentDailyReports.BUSINESS_ZONE),
                            "is_getRoomcard", 1, "yaoqing_roomcards", 5));
                    case "lookupInviteeProfiles" -> List.of(Map.of(
                            "uid", 2001L, "nick_name", "新玩家", "state", "1", "client_ip", "1.2.3.4",
                            "last_login", java.time.LocalDateTime.now(AgentDailyReports.BUSINESS_ZONE).plusMinutes(10)));
                    case "lookupFriendPlayedUids" -> List.of(2001L);
                    default -> List.of();
                });
        var promoSvc = new PromotionFunnelService(promoMapper);
        Map<String, Object> supportPromo = promoSvc.analyze(30, "invites", "", true, false);
        expect(!orderQueryCalled[0] && Boolean.FALSE.equals(supportPromo.get("canViewRevenue")),
                "support 岗位查看推广漏斗绝不得调用 listWindowPaidOrders");
        @SuppressWarnings("unchecked")
        Map<String, Object> supportPromoSum = (Map<String, Object>) supportPromo.get("summary");
        expect(!supportPromoSum.containsKey("paidGmvYuan") && !supportPromoSum.containsKey("paidInvitees")
                        && !supportPromoSum.containsKey("arpuYuan"),
                "support 推广漏斗摘要绝不得暴露 paidGmvYuan/paidInvitees/arpuYuan");
        boolean rejectedPaidSort = false;
        try {
            PromotionFunnelService.validateParams(30, "paidGmv", false);
        } catch (ResponseStatusException expected) {
            rejectedPaidSort = expected.getStatusCode().value() == 400;
        }
        expect(rejectedPaidSort, "无财务权限调用 sort=paidGmv 必须拒绝");
        expect(!PromotionFunnelService.detectFarmingRisk(10, 10.0, 40.0, 60.0).isEmpty()
                        && PromotionFunnelService.detectFarmingRisk(3, 0.0, 0.0, 100.0).isEmpty(),
                "推广防刷识别规则必须正确识别高邀请低参玩/高封禁/同IP 异常");

        // 6. PlayerRelationService: support (canLedger=false) 绝不触碰资金表，严禁返回转赠/返利键，且排除系统庄
        boolean[] ledgerEdgeQueried = {false};
        var relMapper = (com.j.joker.mapper.PlayerRelationMapper) java.lang.reflect.Proxy.newProxyInstance(
                OperationsLogicCheck.class.getClassLoader(),
                new Class<?>[]{com.j.joker.mapper.PlayerRelationMapper.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "findAnchor" -> Map.of("uid", 5001L, "nick_name", "中心号", "state", "1", "agent_id", 0L,
                            "last_ip", "8.8.8.8", "register_ip", "8.8.8.8");
                    case "findSameIpAlts" -> List.of(
                            Map.of("uid", 5002L, "last_ip", "8.8.8.8", "register_ip", ""),
                            Map.of("uid", PlayerRelationService.SYSTEM_BANKER_UID, "last_ip", "8.8.8.8", "register_ip", ""));
                    case "listGiftOut", "listGiftIn", "listRebatePaidByBuyer", "listRebateReceivedByOwner" -> {
                        ledgerEdgeQueried[0] = true;
                        yield List.of();
                    }
                    case "lookupPeerProfiles" -> List.of(Map.of("uid", 5002L, "nick_name", "同IP小号", "state", "1", "last_ip", "8.8.8.8"));
                    default -> List.of();
                });
        var relSvc = new PlayerRelationService(relMapper, new com.fasterxml.jackson.databind.ObjectMapper());
        Map<String, Object> supportRel = relSvc.explore(5001L, Set.of("players", "rooms", "tickets", "clubs", "promotion"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> relPeers = (List<Map<String, Object>>) supportRel.get("peers");
        @SuppressWarnings("unchecked")
        Map<String, Object> relCaps = (Map<String, Object>) supportRel.get("capabilities");
        expect(!ledgerEdgeQueried[0]
                        && Boolean.FALSE.equals(relCaps.get("canLedger"))
                        && relPeers.size() == 1
                        && Long.valueOf(5002L).equals(relPeers.getFirst().get("uid"))
                        && !relPeers.getFirst().containsKey("giftOutAmount")
                        && !relPeers.getFirst().containsKey("rebateGold"),
                "support 玩家关联图谱绝不得查询资金表、绝不得包含 gift/rebate 字段，并须剔除系统庄 UID");
        expect(PlayerRelationService.computeRelationScore(true, 4, 5, 0, true, true, 3, true, 2) == 100
                        && "high".equals(PlayerRelationService.riskLevel(65, false, false)),
                "PlayerRelationService 关联评分与风险分层必须正确封顶并分级");

        // 7. 审计动作覆盖检查
        var exportActions = AuditHistory.ACTION_CATEGORIES.get("data_exports");
        for (String act : List.of("导出客户端异常聚类诊断", "导出推广归因与渠道漏斗", "导出玩家关联图谱")) {
            expect(exportActions != null && exportActions.contains(act),
                    "AuditHistory data_exports 必须包含 Wave 43 导出动作: " + act);
        }
        expect(AuditHistory.ACTION_CATEGORIES.get("tickets_chat").contains("批量异常日志转工单"),
                "AuditHistory tickets_chat 必须包含 批量异常日志转工单");

        // 8. 后端时区/SQL/索引修复与前端 16 项修复及 3 项新模块源码契约
        java.nio.file.Path repoRoot = java.nio.file.Path.of("").toAbsolutePath();
        if (repoRoot.endsWith("api")) repoRoot = repoRoot.getParent().getParent();

        String ecoXml = java.nio.file.Files.readString(repoRoot.resolve("backend/api/src/main/resources/mapper/EconomyBalanceMapper.xml"), StandardCharsets.UTF_8);
        expect(ecoXml.contains("WHERE g.type = 1")
                        && ecoXml.contains("FROM_UNIXTIME(#{fromSec})")
                        && ecoXml.contains("WHERE rebate_owner = 0")
                        && ecoXml.contains("WHERE rebate_owner &gt; 0"),
                "EconomyBalanceMapper.xml 必须过滤 type=1、对 TIMESTAMP/NOW() 列使用 FROM_UNIXTIME 并覆盖非返利买筹码");

        String grXml = java.nio.file.Files.readString(repoRoot.resolve("backend/api/src/main/resources/mapper/GameRiskMapper.xml"), StandardCharsets.UTF_8);
        String grSvcJava = java.nio.file.Files.readString(repoRoot.resolve("backend/api/src/main/java/com/j/joker/operations/GameRiskService.java"), StandardCharsets.UTF_8);
        expect(grXml.contains("type, roomcard_num") && grXml.contains("FROM_UNIXTIME(#{fromSec})")
                        && grSvcJava.contains("asLong(g.get(\"type\")) != 1L"),
                "GameRiskMapper/Service 必须读取并过滤 type=1 且对 TIMESTAMP 列使用 FROM_UNIXTIME 消除 UTC/+8 偏差");

        String dutyXml = java.nio.file.Files.readString(repoRoot.resolve("backend/api/src/main/resources/mapper/DutyMapper.xml"), StandardCharsets.UTF_8);
        expect(dutyXml.contains("TIMESTAMPADD(SECOND, UNIX_TIMESTAMP(c.created_at) + 28800, '1970-01-01 00:00:00')")
                        && dutyXml.contains("resolved_at &gt;= FROM_UNIXTIME(#{fromSec})")
                        && dutyXml.contains("cutoff24h"),
                "DutyMapper.xml 必须消除 UTC TIMESTAMP 与北京 DATETIME 混算偏差");

        String casesJava = java.nio.file.Files.readString(repoRoot.resolve("backend/api/src/main/java/com/j/joker/operations/SupportCases.java"), StandardCharsets.UTF_8);
        expect(casesJava.contains("t_free_game_activity") && casesJava.contains("/from-game-messages"),
                "SupportCases 必须通过 indexed t_free_game_activity 查邀请码并提供批量异常转工单接口");

        String uiJsx = java.nio.file.Files.readString(repoRoot.resolve("client/ops/src/ui.jsx"), StandardCharsets.UTF_8);
        String sdJsx = java.nio.file.Files.readString(repoRoot.resolve("client/ops/src/ServiceDesk.jsx"), StandardCharsets.UTF_8);
        String cmdJsx = java.nio.file.Files.readString(repoRoot.resolve("client/ops/src/CommandPalette.jsx"), StandardCharsets.UTF_8);
        String cqJsx = java.nio.file.Files.readString(repoRoot.resolve("client/ops/src/CaseQueue.jsx"), StandardCharsets.UTF_8);
        String agJsx = java.nio.file.Files.readString(repoRoot.resolve("client/ops/src/Agency.jsx"), StandardCharsets.UTF_8);
        String slaJsx = java.nio.file.Files.readString(repoRoot.resolve("client/ops/src/SlaMetrics.jsx"), StandardCharsets.UTF_8);
        String scJs = java.nio.file.Files.readString(repoRoot.resolve("client/ops/src/supportConstants.js"), StandardCharsets.UTF_8);
        String ctrlJsx = java.nio.file.Files.readString(repoRoot.resolve("client/ops/src/controls.jsx"), StandardCharsets.UTF_8);
        expect(uiJsx.contains("overridePathRef")
                        && sdJsx.contains("navSeq={navSeq}")
                        && cmdJsx.contains(".cs-workbench") && cmdJsx.contains("role=\"combobox\"")
                        && cqJsx.contains("<Message value={claimTask.message}")
                        && agJsx.contains("onClearPrefill")
                        && slaJsx.contains("chat_msg:")
                        && scJs.contains("Asia/Shanghai")
                        && ctrlJsx.contains("!dialog.open")
                        && java.nio.file.Files.exists(repoRoot.resolve("client/ops/src/CrashDiagnostics.jsx"))
                        && java.nio.file.Files.exists(repoRoot.resolve("client/ops/src/PromotionFunnel.jsx"))
                        && java.nio.file.Files.exists(repoRoot.resolve("client/ops/src/PlayerRelationGraph.jsx")),
                "前端第 43 轮三项新模块与 16 项高优先级缺陷修复必须全部落地");
    }

    /** Wave 44: 后端/引擎 10 项修复 + 三项零新表运营能力（商城洞察/俱乐部治理对账/安全治理态势）+ 前端三模块与 19 项修复全栈验证。 */
    private static void verifyWave44FeaturesAndHardening() throws Exception {
        // 1. Track A P1-3: PromotionFunnelService 重复绑定去重 + 最早绑定归属，防转化率 > 100% 及 GMV 双算
        var dupPromoMapper = (com.j.joker.mapper.PromotionFunnelMapper) java.lang.reflect.Proxy.newProxyInstance(
                OperationsLogicCheck.class.getClassLoader(),
                new Class<?>[]{com.j.joker.mapper.PromotionFunnelMapper.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "listRecentBindings" -> List.of(
                            // 故意倒序传入，验证服务按 id ASC 归属给最早绑定推广员 1001 且绝不双算
                            Map.of("id", 20L, "user_id", 9001L, "promoter_id", 1002L, "promoter_name", "后绑推广员",
                                    "date", java.time.LocalDateTime.now(AgentDailyReports.BUSINESS_ZONE),
                                    "is_getRoomcard", 1, "yaoqing_roomcards", 5),
                            Map.of("id", 10L, "user_id", 9001L, "promoter_id", 1001L, "promoter_name", "首绑推广员",
                                    "date", java.time.LocalDateTime.now(AgentDailyReports.BUSINESS_ZONE).minusHours(1),
                                    "is_getRoomcard", 1, "yaoqing_roomcards", 5));
                    case "lookupInviteeProfiles" -> List.of(Map.of(
                            "uid", 9001L, "nick_name", "重复绑定玩家", "state", "1", "client_ip", "9.9.9.9",
                            "last_login", java.time.LocalDateTime.now(AgentDailyReports.BUSINESS_ZONE).plusMinutes(5)));
                    case "lookupFriendPlayedUids" -> List.of(9001L);
                    case "listWindowPaidOrders" -> List.of(Map.of(
                            "uid", 9001L, "order_count", 1L, "total_yuan", new java.math.BigDecimal("100.00")));
                    default -> List.of();
                });
        var dupPromoSvc = new PromotionFunnelService(dupPromoMapper);
        Map<String, Object> dupRes = dupPromoSvc.analyze(30, "invites", "", true, true);
        @SuppressWarnings("unchecked")
        Map<String, Object> dupSum = (Map<String, Object>) dupRes.get("summary");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> dupPromoters = (List<Map<String, Object>>) dupRes.get("promoters");
        expect(Long.valueOf(1L).equals(dupSum.get("totalBindings"))
                        && ((Number) dupSum.get("playRatePct")).doubleValue() <= 100.0
                        && ((Number) dupSum.get("payConversionPct")).doubleValue() <= 100.0
                        && "100.00".equals(dupSum.get("paidGmvYuan"))
                        && dupPromoters.size() == 1
                        && Long.valueOf(1001L).equals(dupPromoters.getFirst().get("promoterId")),
                "PromotionFunnelService 对重复 user_id 必须归属最早绑定推广员、转化率 <= 100% 且 GMV 不双算");

        // 2. Feature 1: MallAnalyticsService 权限隔离（canViewRevenue=false 绝不查订单表）、复购与零动销预警 + CSV
        boolean[] rechargeSalesQueried = {false};
        var mallMapper = (com.j.joker.mapper.MallAnalyticsMapper) java.lang.reflect.Proxy.newProxyInstance(
                OperationsLogicCheck.class.getClassLoader(),
                new Class<?>[]{com.j.joker.mapper.MallAnalyticsMapper.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "listRechargeCatalog" -> List.of(
                            Map.of("goodsid", 101L, "goodsname", "房卡包A", "cardnum", 50, "goodsprice", new java.math.BigDecimal("50.00"),
                                    "goodsstatus", "1", "category_type", "1"),
                            Map.of("goodsid", 102L, "goodsname", "死货房卡包B", "cardnum", 100, "goodsprice", new java.math.BigDecimal("98.00"),
                                    "goodsstatus", "1", "category_type", "1"));
                    case "aggregateRechargeSkus" -> {
                        rechargeSalesQueried[0] = true;
                        yield List.of(Map.of("goodsid", 101L, "paid_orders", 3L, "unique_buyers", 2L,
                                "repeat_buyers", 1L, "paid_gmv", new java.math.BigDecimal("150.00"), "units_sold", 150L));
                    }
                    case "listPointsCatalog" -> List.of(
                            Map.of("goods_id", 201L, "name", "积分礼盒", "price", 100, "status", "1", "category_type", "1"),
                            Map.of("goods_id", 202L, "name", "零兑积分品", "price", 200, "status", "1", "category_type", "1"));
                    case "listRecentExchanges" -> List.of(
                            Map.of("id", 1L, "user_id", 3001L, "goods_id", 201L, "goods_name", "积分礼盒", "status", 1),
                            Map.of("id", 2L, "user_id", 3001L, "goods_id", 201L, "goods_name", "积分礼盒", "status", 0));
                    case "countPendingExchangesByGoods" -> List.of(Map.of("goods_id", 201L, "pending_count", 1L));
                    case "listAwardPools" -> List.of(
                            Map.of("id", 10L, "game_id", 302L, "game_name", "牛牛", "title", "周末奖池",
                                    "starts_at", java.time.LocalDateTime.now(AgentDailyReports.BUSINESS_ZONE).minusDays(1),
                                    "ends_at", java.time.LocalDateTime.now(AgentDailyReports.BUSINESS_ZONE).plusDays(2),
                                    "enabled", true));
                    case "aggregateAwardPoolEntries" -> List.of();
                    case "dailyAwardPoolSignups" -> List.of();
                    case "summarizeCrossPoolParticipants" -> Map.of("distinct_participants", 0L, "repeat_participants", 0L);
                    default -> List.of();
                });
        var mallSvc = new MallAnalyticsService(mallMapper);
        Map<String, Object> mallNoRev = mallSvc.analyze(30, "all", true, false);
        expect(!rechargeSalesQueried[0]
                        && !mallNoRev.containsKey("revenueSummary")
                        && !mallNoRev.containsKey("rechargeSkus"),
                "MallAnalyticsService 无财务权限时绝不得查询 ims_tporders 或返回营收字段");
        @SuppressWarnings("unchecked")
        Map<String, Object> mallSumNoRev = (Map<String, Object>) mallNoRev.get("summary");
        expect(Integer.valueOf(1).equals(mallSumNoRev.get("pointsZeroRedemptionSkus"))
                        && Integer.valueOf(1).equals(mallSumNoRev.get("zeroSignupLivePools")),
                "MallAnalyticsService 必须检出零兑换积分商品与零报名进行中奖池预警");

        Map<String, Object> mallRev = mallSvc.analyze(30, "all", true, true);
        @SuppressWarnings("unchecked")
        Map<String, Object> revSum = (Map<String, Object>) mallRev.get("revenueSummary");
        expect(rechargeSalesQueried[0]
                        && "150.00".equals(revSum.get("totalGmv"))
                        && "50.00".equals(revSum.get("overallAov"))
                        && Integer.valueOf(1).equals(revSum.get("zeroSaleActiveSkus")),
                "MallAnalyticsService 有财务权限时必须准确汇总 GMV、客单价与在售零销量 SKU 数");
        var mallCsv = new java.io.ByteArrayOutputStream();
        mallSvc.writeCsv(mallCsv, "recharge", mallRev);
        mallSvc.writeCsv(mallCsv, "points", mallRev);
        mallSvc.writeCsv(mallCsv, "pools", mallRev);
        expect(mallCsv.toString(StandardCharsets.UTF_8).contains("房卡包A")
                        && mallCsv.toString(StandardCharsets.UTF_8).contains("周末奖池"),
                "MallAnalyticsService 三类 CSV 导出必须输出真实数据行");

        // 3. Feature 2: ClubGovernanceService 合伙人树拓扑、环路/孤儿检测、固定分成越界与四方清分对账（零财务表）
        var clubGovMapper = (com.j.joker.mapper.ClubGovernanceMapper) java.lang.reflect.Proxy.newProxyInstance(
                OperationsLogicCheck.class.getClassLoader(),
                new Class<?>[]{com.j.joker.mapper.ClubGovernanceMapper.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "findClubMeta" -> Map.of("group_id", 88, "show_group_id", 8888, "group_name", "风控示范俱乐部",
                            "ower_id", 100L, "point_pool", 5000L, "profit_club_count", 200L, "choushui_count", 1000L);
                    case "listClubRoster" -> List.of(
                            Map.of("player_id", 100L, "up_player_id", 0L, "player_type", 0, "bonus", 100, "point_count", 1000L, "repository_point", 500L, "changci_count", 10L, "xiaohao_count", 0L, "tixian_count", 0L, "is_robot", 0),
                            Map.of("player_id", 200L, "up_player_id", 100L, "player_type", 2, "bonus", 60, "point_count", 200L, "repository_point", 300L, "changci_count", 5L, "xiaohao_count", 0L, "tixian_count", 0L, "is_robot", 0),
                            Map.of("player_id", 300L, "up_player_id", 200L, "player_type", 2, "bonus", 40, "point_count", 100L, "repository_point", 100L, "changci_count", 3L, "xiaohao_count", 0L, "tixian_count", 0L, "is_robot", 0),
                            Map.of("player_id", 400L, "up_player_id", 9999L, "player_type", 3, "bonus", 0, "point_count", 0L, "repository_point", 0L, "changci_count", 0L, "xiaohao_count", 0L, "tixian_count", 0L, "is_robot", 0),
                            Map.of("player_id", 501L, "up_player_id", 502L, "player_type", 2, "bonus", 50, "point_count", 0L, "repository_point", 0L, "changci_count", 0L, "xiaohao_count", 0L, "tixian_count", 0L, "is_robot", 0),
                            Map.of("player_id", 502L, "up_player_id", 501L, "player_type", 2, "bonus", 50, "point_count", 0L, "repository_point", 0L, "changci_count", 0L, "xiaohao_count", 0L, "tixian_count", 0L, "is_robot", 0));
                    case "lookupUserProfiles" -> List.of(
                            Map.of("userid", 100L, "nick_name", "盟主", "state", "1"),
                            Map.of("userid", 200L, "nick_name", "一级合伙人", "state", "1"),
                            Map.of("userid", 300L, "nick_name", "越界二级合伙人", "state", "1"));
                    case "listClubGameConfigs" -> List.of(Map.of("id", 7, "level", 302, "name", "牛牛固定抽水",
                            "config", "{\"rateOrConstant\":2,\"profit\":1,\"additionalPoint\":20}", "status", 1));
                    case "listClubDistributions" -> List.of(
                            Map.of("config_id", 7, "uid", 200L, "fixed_share", 50, "extra_share", 10),
                            Map.of("config_id", 7, "uid", 300L, "fixed_share", 80, "extra_share", 10));
                    case "summarizeWindowBills" -> Map.of("bill_count", 10L, "bill_fee_total", 1000L);
                    case "summarizeWindowDebits" -> Map.of("debit_count", 10L, "base_fee_total", 850L,
                            "additional_fee_total", 50L, "unprojected_count", 1L, "unprojected_fee", 100L);
                    case "aggregatePartnerProfit" -> List.of(Map.of("partner_uid", 200L, "profit_rows", 5L, "profit_total", 400L));
                    case "summarizeVaultReceipts" -> Map.of("receipt_count", 2L, "receipt_total", 500L);
                    case "summarizeVaultHistoryByType" -> List.of(
                            Map.of("handle_type", 3, "row_count", 2L, "point_total", 500L),
                            Map.of("handle_type", 2, "row_count", 1L, "point_total", 120L));
                    case "countVaultHistoryTail" -> 50L;
                    default -> List.of();
                });
        var clubGovSvc = new ClubGovernanceService(clubGovMapper);
        Map<String, Object> clubAudit = clubGovSvc.audit(88, 30);
        @SuppressWarnings("unchecked")
        Map<String, Object> clubAuditSum = (Map<String, Object>) clubAudit.get("summary");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> reconList = (List<Map<String, Object>>) clubAudit.get("reconciliation");
        expect(Integer.valueOf(1).equals(clubAuditSum.get("orphanCount"))
                        && ((Number) clubAuditSum.get("cycleCount")).intValue() >= 1
                        && Integer.valueOf(1).equals(clubAuditSum.get("capViolationCount"))
                        && "mismatch".equals(reconList.get(0).get("status"))
                        && "warn".equals(reconList.get(1).get("status"))
                        && "ok".equals(reconList.get(3).get("status"))
                        && "会长清分".equals(ClubGovernanceService.vaultHandleLabel(3))
                        && "提取百人奖池".equals(ClubGovernanceService.vaultHandleLabel(2)),
                "ClubGovernanceService 必须检出孤儿、环路、分成越界、账单扣费差额、未投影卡单并准确标注 4 类保险箱类型");
        var clubCsv = new java.io.ByteArrayOutputStream();
        clubGovSvc.writeCsv(clubCsv, "tree", clubAudit);
        clubGovSvc.writeCsv(clubCsv, "reconciliation", clubAudit);
        expect(clubCsv.toString(StandardCharsets.UTF_8).contains("越界二级合伙人"),
                "ClubGovernanceService CSV 导出必须包含合伙人树与对账行");

        // 4. Feature 3: OpsGovernanceService SoD 冲突、休眠账号卫生、凌晨高危与派卡复核橡皮图章检测
        long nowSec = java.time.Instant.now().getEpochSecond();
        var opsGovMapper = (com.j.joker.mapper.OpsGovernanceMapper) java.lang.reflect.Proxy.newProxyInstance(
                OperationsLogicCheck.class.getClassLoader(),
                new Class<?>[]{com.j.joker.mapper.OpsGovernanceMapper.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "listRoles" -> List.of(Map.of("id", 1L, "title", "高危全能岗", "permissions", "issue,issueReview,orderWrite,financeWrite"));
                    case "listAccounts" -> List.of(
                            Map.of("id", 11L, "login", "dormant_op", "role_id", 1L, "role_title", "高危全能岗",
                                    "role_permissions", "issue,issueReview,orderWrite,financeWrite", "enabled", true, "revision", 6L, "has_operator_key", 0),
                            Map.of("id", 12L, "login", "idle_op", "role_id", 1L, "role_title", "高危全能岗",
                                    "role_permissions", "issue,issueReview,orderWrite,financeWrite", "enabled", true, "revision", 1L, "has_operator_key", 1));
                    case "findLatestAuditIdsByOperators" -> List.of(Map.of("operator_name", "dormant_op", "max_id", 99L));
                    case "lookupAuditTimesByIds" -> List.of(Map.of("id", 99L, "operator_name", "dormant_op", "action", "登录", "created_sec", nowSec - 40L * 86400L));
                    case "aggregateOperatorAuditPosture" -> List.of(Map.of("operator_name", "night_op", "total_actions", 12L,
                            "login_count", 2L, "high_risk_count", 5L, "export_count", 1L, "off_hours_high_risk", 3L, "last_action_sec", nowSec - 600L));
                    case "readCardReviewThreshold" -> 0;
                    case "summarizePendingCardReviews" -> Map.of("pending_count", 2L, "pending_cards", 500L,
                            "pending_over_24h", 1L, "pending_over_72h", 0L, "oldest_pending_sec", nowSec - 100_000L);
                    case "listWindowCardIssues" -> List.of(
                            Map.of("request_id", "r1", "operator_name", "alice", "reviewer_name", "bob", "kind", "direct", "cards", 100, "review_state", "approved", "created_sec", nowSec - 300L, "review_latency_sec", 20L),
                            Map.of("request_id", "r2", "operator_name", "alice", "reviewer_name", "bob", "kind", "direct", "cards", 100, "review_state", "approved", "created_sec", nowSec - 200L, "review_latency_sec", 30L),
                            Map.of("request_id", "r3", "operator_name", "alice", "reviewer_name", "bob", "kind", "direct", "cards", 100, "review_state", "approved", "created_sec", nowSec - 100L, "review_latency_sec", 40L));
                    default -> List.of();
                });
        var opsGovSvc = new OpsGovernanceService(opsGovMapper);
        Map<String, Object> posture = opsGovSvc.posture(30, Set.of("access", "audit"));
        @SuppressWarnings("unchecked")
        Map<String, Object> govSum = (Map<String, Object>) posture.get("summary");
        @SuppressWarnings("unchecked")
        Map<String, Object> cardSla = (Map<String, Object>) posture.get("cardSla");
        expect(Integer.valueOf(2).equals(govSum.get("sodConflictCount"))
                        && Integer.valueOf(1).equals(govSum.get("dormant30d"))
                        && Integer.valueOf(1).equals(govSum.get("neverActive"))
                        && Integer.valueOf(1).equals(govSum.get("missingOperatorKey"))
                        && Long.valueOf(3L).equals(govSum.get("offHoursHighRiskActions"))
                        && Boolean.FALSE.equals(cardSla.get("dualReviewEnabled"))
                        && Integer.valueOf(1).equals(cardSla.get("rubberStampAlerts"))
                        && ((Number) govSum.get("postureScore")).intValue() < 85,
                "OpsGovernanceService 必须检出 SoD 冲突、休眠/从未活跃/缺 Key 账号、关闭双人复核、橡皮图章审批对与凌晨高危操作");
        var govCsv = new java.io.ByteArrayOutputStream();
        for (String sec : List.of("matrix", "accounts", "cardSla", "operators")) {
            opsGovSvc.writeCsv(govCsv, sec, posture);
        }
        expect(govCsv.toString(StandardCharsets.UTF_8).contains("dormant_op")
                        && govCsv.toString(StandardCharsets.UTF_8).contains("night_op"),
                "OpsGovernanceService 四类 CSV 导出必须完整输出");

        // 5. 审计动作与权限门禁及 Track A / Frontend Wave 44 源码契约校验
        var exportActions = AuditHistory.ACTION_CATEGORIES.get("data_exports");
        for (String act : List.of("导出商城与活动洞察", "导出俱乐部合伙人树与对账", "导出安全治理与权限态势")) {
            expect(exportActions != null && exportActions.contains(act),
                    "AuditHistory data_exports 必须包含 Wave 44 导出动作: " + act);
        }

        java.nio.file.Path repoRoot = java.nio.file.Path.of("").toAbsolutePath();
        if (repoRoot.endsWith("api")) repoRoot = repoRoot.getParent().getParent();

        String gameSettingsJava = java.nio.file.Files.readString(repoRoot.resolve("backend/game-java/src/main/java/com/j/joker/game/GameSettings.java"), StandardCharsets.UTF_8);
        String dutyXml = java.nio.file.Files.readString(repoRoot.resolve("backend/api/src/main/resources/mapper/DutyMapper.xml"), StandardCharsets.UTF_8);
        String casesJava = java.nio.file.Files.readString(repoRoot.resolve("backend/api/src/main/java/com/j/joker/operations/SupportCases.java"), StandardCharsets.UTF_8);
        String clubLbXml = java.nio.file.Files.readString(repoRoot.resolve("backend/api/src/main/resources/mapper/ClubLeaderboardMapper.xml"), StandardCharsets.UTF_8);
        String clubMgmtXml = java.nio.file.Files.readString(repoRoot.resolve("backend/api/src/main/resources/mapper/ClubManagementMapper.xml"), StandardCharsets.UTF_8);
        String legacyXml = java.nio.file.Files.readString(repoRoot.resolve("backend/api/src/main/resources/mapper/LegacyHallMapper.xml"), StandardCharsets.UTF_8);
        String liveMonXml = java.nio.file.Files.readString(repoRoot.resolve("backend/api/src/main/resources/mapper/LiveRoomMonitorMapper.xml"), StandardCharsets.UTF_8);
        String agStmtJava = java.nio.file.Files.readString(repoRoot.resolve("backend/api/src/main/java/com/j/joker/operations/AgencyStatementService.java"), StandardCharsets.UTF_8);
        String wbJava = java.nio.file.Files.readString(repoRoot.resolve("backend/api/src/main/java/com/j/joker/operations/WorkbenchReports.java"), StandardCharsets.UTF_8);
        String opAccJava = java.nio.file.Files.readString(repoRoot.resolve("backend/api/src/main/java/com/j/joker/operations/OperatorAccounts.java"), StandardCharsets.UTF_8);
        String finWbJava = java.nio.file.Files.readString(repoRoot.resolve("backend/api/src/main/java/com/j/joker/operations/FinanceWorkbench.java"), StandardCharsets.UTF_8);
        String opsRoomsJava = java.nio.file.Files.readString(repoRoot.resolve("backend/api/src/main/java/com/j/joker/operations/OperationsRooms.java"), StandardCharsets.UTF_8);
        String chatSvcJava = java.nio.file.Files.readString(repoRoot.resolve("backend/api/src/main/java/com/j/joker/operations/SupportChatService.java"), StandardCharsets.UTF_8);
        expect(gameSettingsJava.contains("SET time_zone = '+08:00'")
                        && dutyXml.contains("ev.created_at &gt;= #{sinceLocal}")
                        && casesJava.contains("else if (currentInvalid)")
                        && clubLbXml.contains("FROM_UNIXTIME(#{fromSec})")
                        && clubMgmtXml.contains("FROM_UNIXTIME(#{startSec})")
                        && legacyXml.contains("INNER JOIN t_activity a ON a.activity_id = f.activity_id")
                        && liveMonXml.contains("ORDER BY changed_utc DESC")
                        && agStmtJava.contains("\"receipt\".equals(sk)")
                        && wbJava.contains("case 3 -> \"会长清分\"")
                        && wbJava.contains("auth.permitAny(req, \"content\", \"orders\", \"ledger\", \"fulfill\")")
                        && opAccJava.contains("access.permitAny(req, \"access\", \"audit\")")
                        && finWbJava.contains("COALESCE(SUM(GREATEST(amount_cents, 0)), 0)")
                        && opsRoomsJava.contains("select(\"t_free_game_activity\", \"activity_id\")")
                        && chatSvcJava.contains("limit(20000).as(\"m\")"),
                "Wave 44 后端 10 项 P1/P2 修复与三项权限门禁必须全部生效");

        String pfJsx = java.nio.file.Files.readString(repoRoot.resolve("client/ops/src/PromotionFunnel.jsx"), StandardCharsets.UTF_8);
        String prgJsx = java.nio.file.Files.readString(repoRoot.resolve("client/ops/src/PlayerRelationGraph.jsx"), StandardCharsets.UTF_8);
        String uiJsx = java.nio.file.Files.readString(repoRoot.resolve("client/ops/src/ui.jsx"), StandardCharsets.UTF_8);
        String lrmJsx = java.nio.file.Files.readString(repoRoot.resolve("client/ops/src/LiveRoomMonitor.jsx"), StandardCharsets.UTF_8);
        String selJsx = java.nio.file.Files.readString(repoRoot.resolve("client/ops/src/SelectControl.jsx"), StandardCharsets.UTF_8);
        String cdwJsx = java.nio.file.Files.readString(repoRoot.resolve("client/ops/src/CaseDetailWorkbench.jsx"), StandardCharsets.UTF_8);
        String sdJsx = java.nio.file.Files.readString(repoRoot.resolve("client/ops/src/ServiceDesk.jsx"), StandardCharsets.UTF_8);
        String admJsx = java.nio.file.Files.readString(repoRoot.resolve("client/ops/src/Administration.jsx"), StandardCharsets.UTF_8);
        String cmdJsx = java.nio.file.Files.readString(repoRoot.resolve("client/ops/src/CommandPalette.jsx"), StandardCharsets.UTF_8);
        expect(pfJsx.contains("articleUrl(r.articleId, r.token)") && !pfJsx.contains("/article/${articleId}")
                        && prgJsx.contains("allowedLayers={availableLayerKeys}") && prgJsx.contains("tabIndex={0}")
                        && uiJsx.contains("timeZone: \"Asia/Shanghai\"")
                        && lrmJsx.contains("const friendLvl = targetSec === \"friend\" ? s : \"\"")
                        && selJsx.contains("dirtyRef")
                        && cdwJsx.contains("document.getElementById(`${composerId}-tab-${nextKey}`)?.focus()")
                        && sdJsx.contains("提取百人奖池") && sdJsx.contains("partnerAudit: \"合伙人树与对账\"")
                        && admJsx.contains("GovernancePosture") && admJsx.contains("initialTab")
                        && cmdJsx.contains("content-mall-intel") && cmdJsx.contains("clubs-partner-audit") && cmdJsx.contains("access-governance")
                        && java.nio.file.Files.exists(repoRoot.resolve("client/ops/src/MallIntelligence.jsx"))
                        && java.nio.file.Files.exists(repoRoot.resolve("client/ops/src/ClubPartnerAudit.jsx"))
                        && java.nio.file.Files.exists(repoRoot.resolve("client/ops/src/GovernancePosture.jsx")),
                "Wave 44 前端三项新模块与 19 项修复必须全部落地");
    }

    /** Wave 45：11 项后端 P1/P2 修复、3 项零新表运营能力运行时校验与前端 P0/P1/P2 回归防线。 */
    private static void verifyWave45FeaturesAndHardening() throws Exception {
        var cwd = java.nio.file.Path.of("").toAbsolutePath();
        var repoRoot = java.nio.file.Files.exists(cwd.resolve("backend/api"))
                ? cwd : cwd.getParent().getParent();

        // 1. P0-2 / P1-1 / P1-2: MallAnalyticsMapper & MallAnalyticsService 修复校验
        String mallXml = java.nio.file.Files.readString(
                repoRoot.resolve("backend/api/src/main/resources/mapper/MallAnalyticsMapper.xml"), StandardCharsets.UTF_8);
        expect(mallXml.contains("LEFT JOIN joker_ops_order_edit e ON e.order_id = o.orderid")
                        && !mallXml.contains("e.orderid = o.orderid")
                        && mallXml.contains("LEFT JOIN ims_tpgoods g ON g.goodsid = o.goodsid")
                        && mallXml.contains("COALESCE(o.count, 0) * COALESCE(g.cardnum, 1)")
                        && mallXml.contains("WHERE category_type = '1'"),
                "MallAnalyticsMapper.xml 必须修正 e.order_id 关联列、旧单 cardnum 乘数与积分商品 category_type='1' 过滤");

        expect("card".equals(MallAnalyticsService.classifyRechargeCategory("0"))
                        && "gold".equals(MallAnalyticsService.classifyRechargeCategory("1"))
                        && "other".equals(MallAnalyticsService.classifyRechargeCategory("3"))
                        && "other".equals(MallAnalyticsService.classifyPointsCategory("1", "周边", "鼠标垫"))
                        && "card".equals(MallAnalyticsService.classifyPointsCategory("1", "房卡专区", "10张房卡"))
                        && "gold".equals(MallAnalyticsService.classifyPointsCategory("1", "道具", "金币礼袋")),
                "MallAnalyticsService 必须区分充值商品(0=房卡/1=金币/3=代理礼包)与积分商品语义分类");

        boolean[] catalogQueried = {false};
        var mallFilterMapper = (com.j.joker.mapper.MallAnalyticsMapper) java.lang.reflect.Proxy.newProxyInstance(
                OperationsLogicCheck.class.getClassLoader(),
                new Class<?>[]{com.j.joker.mapper.MallAnalyticsMapper.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "listRechargeCatalog" -> { catalogQueried[0] = true; yield List.of(); }
                    case "listPointsCatalog" -> List.of(
                            Map.of("goods_id", 1L, "name", "房卡兑换券", "price", 50, "status", "1", "category_type", "1", "category_name", "房卡"),
                            Map.of("goods_id", 2L, "name", "周边水杯", "price", 100, "status", "1", "category_type", "1", "category_name", "周边"));
                    case "listRecentExchanges" -> List.of();
                    case "countPendingExchangesByGoods" -> List.of(
                            Map.of("goods_id", 1L, "pending_count", 2L),
                            Map.of("goods_id", 2L, "pending_count", 5L));
                    case "listAwardPools" -> List.of();
                    default -> List.of();
                });
        var mallFilterSvc = new MallAnalyticsService(mallFilterMapper);
        Map<String, Object> cardOnly = mallFilterSvc.analyze(30, "card", true, false);
        @SuppressWarnings("unchecked")
        Map<String, Object> cardSum = (Map<String, Object>) cardOnly.get("summary");
        expect(!catalogQueried[0] && Long.valueOf(2L).equals(cardSum.get("pendingExchanges")),
                "MallAnalyticsService 无营收权限不得查 ims_tpgoods，且分类筛选时 pendingExchanges 必须同步按分类过滤");

        // 2. P1-3 / P1-4 / P2-2: ClubGovernanceService 环路不连坐后代 + 百分比模板继承 extra=0 + PK 查模板
        boolean[] pkConfigCalled = {false};
        var clubW45Mapper = (com.j.joker.mapper.ClubGovernanceMapper) java.lang.reflect.Proxy.newProxyInstance(
                OperationsLogicCheck.class.getClassLoader(),
                new Class<?>[]{com.j.joker.mapper.ClubGovernanceMapper.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "findClubMeta" -> Map.of("group_id", 99, "show_group_id", 9999, "group_name", "环路与百分比测试群",
                            "ower_id", 100L, "point_pool", 1000L, "profit_club_count", 0L, "choushui_count", 0L);
                    case "listClubRoster" -> List.of(
                            Map.of("player_id", 100L, "up_player_id", 0L, "player_type", 0, "bonus", 100, "point_count", 0L, "repository_point", 0L, "changci_count", 0L, "xiaohao_count", 0L, "tixian_count", 0L, "is_robot", 0),
                            Map.of("player_id", 200L, "up_player_id", 100L, "player_type", 2, "bonus", 0, "point_count", 0L, "repository_point", 0L, "changci_count", 0L, "xiaohao_count", 0L, "tixian_count", 0L, "is_robot", 0),
                            Map.of("player_id", 201L, "up_player_id", 200L, "player_type", 2, "bonus", 50, "point_count", 0L, "repository_point", 0L, "changci_count", 0L, "xiaohao_count", 0L, "tixian_count", 0L, "is_robot", 0),
                            Map.of("player_id", 501L, "up_player_id", 502L, "player_type", 2, "bonus", 50, "point_count", 0L, "repository_point", 0L, "changci_count", 0L, "xiaohao_count", 0L, "tixian_count", 0L, "is_robot", 0),
                            Map.of("player_id", 502L, "up_player_id", 501L, "player_type", 2, "bonus", 50, "point_count", 0L, "repository_point", 0L, "changci_count", 0L, "xiaohao_count", 0L, "tixian_count", 0L, "is_robot", 0),
                            Map.of("player_id", 503L, "up_player_id", 501L, "player_type", 3, "bonus", 0, "point_count", 0L, "repository_point", 0L, "changci_count", 0L, "xiaohao_count", 0L, "tixian_count", 0L, "is_robot", 0));
                    case "lookupUserProfiles" -> List.of();
                    case "listClubDistributions" -> List.of(
                            Map.of("config_id", 12, "uid", 201L, "fixed_share", 10, "extra_share", 5));
                    case "lookupClubGameConfigsByIds" -> {
                        pkConfigCalled[0] = true;
                        yield List.of(Map.of("id", 12, "level", 302, "name", "百分比抽水模板",
                                "config", "{\"rateOrConstant\":1,\"additionalPoint\":20}", "status", 1));
                    }
                    case "summarizeWindowBills" -> Map.of("bill_count", 0L, "bill_fee_total", 0L);
                    case "summarizeWindowDebits" -> Map.of("debit_count", 0L, "base_fee_total", 0L, "additional_fee_total", 0L, "unprojected_count", 0L, "unprojected_fee", 0L);
                    case "aggregatePartnerProfit" -> List.of();
                    case "summarizeVaultReceipts" -> Map.of("receipt_count", 0L, "receipt_total", 0L);
                    case "summarizeVaultHistoryByType" -> List.of();
                    case "countVaultHistoryTail" -> 0L;
                    default -> List.of();
                });
        var clubW45Res = new ClubGovernanceService(clubW45Mapper).audit(99, 30);
        @SuppressWarnings("unchecked")
        Map<String, Object> clubW45Sum = (Map<String, Object>) clubW45Res.get("summary");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> clubW45Tree = (List<Map<String, Object>>) clubW45Res.get("treeRows");
        Map<String, Object> node503 = clubW45Tree.stream().filter(r -> Long.valueOf(503L).equals(r.get("uid"))).findFirst().orElse(Map.of());
        expect(pkConfigCalled[0]
                        && Integer.valueOf(1).equals(clubW45Sum.get("cycleCount"))
                        && Integer.valueOf(1).equals(clubW45Sum.get("capViolationCount"))
                        && "".equals(java.util.Objects.toString(node503.get("anomaly"), ""))
                        && ((Number) node503.get("depth")).intValue() == 1,
                "ClubGovernanceService 必须单点打断环路(cycleCount=1)且不连坐后代 503，并在 mode=1 模板下检出 0% 祖先下的分成与 extra_share 越界");

        // 3. P2-1: OpsGovernanceService NULL reviewed_at 不得注入伪 0 秒触发橡皮图章，且北京时间延迟计算正确
        long createdEpoch = java.time.LocalDateTime.of(2026, 6, 1, 10, 0, 0)
                .atZone(AgentDailyReports.BUSINESS_ZONE).toEpochSecond();
        long latValid = OpsGovernanceService.computeReviewLatencySec(Map.of(
                "created_sec", createdEpoch,
                "reviewed_at", java.time.LocalDateTime.of(2026, 6, 1, 10, 5, 0)));
        long latNull = OpsGovernanceService.computeReviewLatencySec(Map.of("created_sec", createdEpoch));
        expect(latValid == 300L && latNull == -1L,
                "OpsGovernanceService.computeReviewLatencySec 必须按北京时间计算耗时且对 NULL reviewed_at 返回 -1");

        var nullRevGovMapper = (com.j.joker.mapper.OpsGovernanceMapper) java.lang.reflect.Proxy.newProxyInstance(
                OperationsLogicCheck.class.getClassLoader(),
                new Class<?>[]{com.j.joker.mapper.OpsGovernanceMapper.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "listRoles" -> List.of();
                    case "listAccounts" -> List.of();
                    case "readCardReviewThreshold" -> 500;
                    case "summarizePendingCardReviews" -> Map.of("pending_count", 0L, "pending_cards", 0L, "pending_over_24h", 0L, "pending_over_72h", 0L);
                    case "listWindowCardIssues" -> List.of(
                            Map.of("request_id", "r1", "operator_name", "opA", "reviewer_name", "revB", "cards", 600L, "review_state", "approved", "created_sec", createdEpoch),
                            Map.of("request_id", "r2", "operator_name", "opA", "reviewer_name", "revB", "cards", 600L, "review_state", "approved", "created_sec", createdEpoch),
                            Map.of("request_id", "r3", "operator_name", "opA", "reviewer_name", "revB", "cards", 600L, "review_state", "approved", "created_sec", createdEpoch));
                    case "aggregateWindowAuditByOperator" -> List.of();
                    default -> List.of();
                });
        var nullRevRes = new OpsGovernanceService(nullRevGovMapper).posture(30, Set.of("access", "audit"));
        @SuppressWarnings("unchecked")
        Map<String, Object> nullCardSla = (Map<String, Object>) nullRevRes.get("cardSla");
        expect(Integer.valueOf(0).equals(nullCardSla.get("rubberStampAlerts")),
                "OpsGovernanceService 对 reviewed_at IS NULL 的审批记录绝不得伪造 0 秒延迟触发橡皮图章预警");

        // 4. Wave 45 Feature 1: ReconSettlementSlaService 运行时校验 + CSV + 400 参数边界
        long nowSec = java.time.Instant.now().getEpochSecond();
        java.time.LocalDate todayBj = java.time.LocalDate.now(AgentDailyReports.BUSINESS_ZONE);
        java.time.LocalDate d1 = todayBj.minusDays(14);
        java.time.LocalDate d2 = todayBj.minusDays(13);
        var reconSlaMapper = (com.j.joker.mapper.ReconSettlementSlaMapper) java.lang.reflect.Proxy.newProxyInstance(
                OperationsLogicCheck.class.getClassLoader(),
                new Class<?>[]{com.j.joker.mapper.ReconSettlementSlaMapper.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "listDailyChannelOrders" -> List.of(
                            Map.of("day_idx", 0L, "channel", "alipay", "paid_orders", 10L, "paid_amount", new java.math.BigDecimal("1000.00")),
                            Map.of("day_idx", 1L, "channel", "wechat", "paid_orders", 5L, "paid_amount", new java.math.BigDecimal("500.00")),
                            Map.of("day_idx", 1L, "channel", "unassigned", "paid_orders", 2L, "paid_amount", new java.math.BigDecimal("200.00")));
                    case "listReconBatches" -> List.of(
                            Map.of("id", "b1", "business_day", d1, "channel", "alipay", "imported", true, "bill_count", 10L, "issue_count", 1L, "created_by", "fin1", "created_sec", nowSec - 48L * 3600L));
                    case "summarizeReconItemsByBatches" -> List.of(
                            Map.of("batch_id", "b1", "total_items", 10L, "open_issues", 1L, "resolved_issues", 1L, "avg_resolve_hours", 4.5));
                    case "listOpenReconDiscrepancies" -> List.of(
                            Map.of("id", 71L, "batch_id", "b1", "business_day", d1, "channel", "alipay", "order_no", "ORD-71",
                                    "bill_amount", new java.math.BigDecimal("100.00"), "local_amount", new java.math.BigDecimal("90.00"),
                                    "result", "amount", "batch_created_sec", nowSec - 48L * 3600L));
                    case "summarizeSettlementPending" -> Map.of("pending_count", 1L, "pending_cents", 50000L, "over_24h_count", 1L, "over_72h_count", 0L,
                            "oldest_created_at", java.time.LocalDateTime.now(AgentDailyReports.BUSINESS_ZONE).minusHours(30));
                    case "summarizeSettlementWindow" -> List.of(
                            Map.of("state", "approved", "cnt", 4L, "total_cents", 120000L, "avg_review_hours", 3.2, "within_24h_cnt", 4L, "reviewed_with_time", 4L));
                    case "listPendingSettlements" -> List.of(
                            Map.of("id", 901L, "agent_id", 21L, "agent_username", "ag_hot", "agent_uid", 5001L, "request_id", "req-901",
                                    "amount_cents", 50000L, "settle_kind", "withdraw", "cards_granted", 0L, "payee_info", "支付宝尾号8888",
                                    "created_at", java.time.LocalDateTime.now(AgentDailyReports.BUSINESS_ZONE).minusHours(30)));
                    case "summarizePendingCardReviews" -> Map.of("pending_count", 1L, "pending_cards", 800L, "over_24h_count", 0L);
                    case "listActiveAgents" -> List.of(
                            Map.of("id", 21L, "username", "ag_hot", "userid", 5001L, "parentid", 1L, "cardcount", 20L, "settled_commission_cents", 0L),
                            Map.of("id", 22L, "username", "ag_dormant", "userid", 5002L, "parentid", 1L, "cardcount", 1000L, "settled_commission_cents", 0L));
                    case "aggregateAgentCardBurns" -> List.of(
                            Map.of("agent_id", 21L, "dispatch_count", 5L, "issued_from_stock", 140L, "restocked_cards", 0L));
                    case "aggregateAgentReportTotals" -> List.of(
                            Map.of("agent_id", 21L, "order_count", 8L, "paid_amount", new java.math.BigDecimal("800.00"), "commission_cents", 8000L));
                    default -> List.of();
                });
        var reconSvc = new ReconSettlementSlaService(reconSlaMapper);
        Map<String, Object> reconRes = reconSvc.analyze(14, "", true);
        @SuppressWarnings("unchecked")
        Map<String, Object> reconSum = (Map<String, Object>) reconRes.get("summary");
        expect(Integer.valueOf(2).equals(reconSum.get("expectedDayChannels"))
                        && Integer.valueOf(1).equals(reconSum.get("reconciledDayChannels"))
                        && Integer.valueOf(1).equals(reconSum.get("missingBatchCount"))
                        && Integer.valueOf(1).equals(reconSum.get("unattributedDayChannels"))
                        && Long.valueOf(1L).equals(reconSum.get("openDiscrepanciesOver24h"))
                        && Long.valueOf(1L).equals(reconSum.get("pendingSettlementOver24h"))
                        && Integer.valueOf(1).equals(reconSum.get("criticalStockAgents"))
                        && Integer.valueOf(1).equals(reconSum.get("dormantStockAgents")),
                "ReconSettlementSlaService 必须准确统计覆盖率、漏导批次、超24h差异/结算积压及断货/沉睡代理库存");
        var reconCsv = new java.io.ByteArrayOutputStream();
        reconSvc.writeCsv(reconCsv, "coverage", reconRes);
        reconSvc.writeCsv(reconCsv, "discrepancies", reconRes);
        reconSvc.writeCsv(reconCsv, "settlements", reconRes);
        reconSvc.writeCsv(reconCsv, "stockRunway", reconRes);
        String reconCsvText = reconCsv.toString(StandardCharsets.UTF_8);
        expect(reconCsvText.contains("ORD-71") && reconCsvText.contains("ag_hot") && reconCsvText.contains("断货告警(<3天)"),
                "ReconSettlementSlaService 四类 CSV 导出必须完整输出真实明细");
        boolean threwInvalidDays = false;
        try {
            reconSvc.analyze(10, "", true);
        } catch (org.springframework.web.server.ResponseStatusException ignored) {
            threwInvalidDays = true;
        }
        expect(threwInvalidDays, "ReconSettlementSlaService 必须拒绝非法统计窗口");

        // 5. Wave 45 Feature 2: RoomOwnerRebateService 运行时校验 + CSV + 400 参数边界
        var rebateMapper = (com.j.joker.mapper.RoomOwnerRebateMapper) java.lang.reflect.Proxy.newProxyInstance(
                OperationsLogicCheck.class.getClassLoader(),
                new Class<?>[]{com.j.joker.mapper.RoomOwnerRebateMapper.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "findPolicyRate" -> 30;
                    case "aggregateDailyChipPurchases" -> List.of(
                            Map.of("day_idx", 0L, "purchase_count", 4L, "rebate_eligible_count", 3L, "unique_buyers", 3L, "unique_owners", 1L,
                                    "chips_bought", 10000L, "fee_gold", 1000L, "rebate_gold", 300L, "expected_rebate_gold", 280L));
                    case "aggregateDailyChipRedemptions" -> List.of(
                            Map.of("day_idx", 0L, "redeem_count", 2L, "unique_redeemers", 2L, "chips_redeemed", 4000L, "gold_credited", 4000L));
                    case "aggregateDailyRebateClaims" -> List.of(
                            Map.of("day_idx", 0L, "claim_count", 1L, "unique_claimers", 1L, "claimed_gold", 150L));
                    case "aggregateTopRebateOwners" -> List.of(
                            Map.of("owner_uid", 7001L, "purchase_count", 3L, "unique_buyers", 3L, "room_count", 2L,
                                    "chips_bought", 8000L, "fee_gold", 1000L, "rebate_gold", 300L, "expected_rebate_gold", 280L,
                                    "last_rebate_at", java.time.LocalDateTime.now(AgentDailyReports.BUSINESS_ZONE)));
                    case "aggregateOwnerClaimsInWindow" -> List.of(Map.of("owner_uid", 7001L, "claim_count", 1L, "claimed_gold", 150L));
                    case "summarizeUnclaimedLiability" -> Map.of("unclaimed_owner_count", 2L, "total_unclaimed_gold", 15000L, "total_lifetime_rebate_gold", 40000L, "high_liability_owners", 1L);
                    case "listTopUnclaimedOwners" -> List.of(
                            Map.of("uid", 7001L, "nick_name", "金牌房主", "state", "1", "gift_gold", 12000L, "gift_gold_count", 30000L,
                                    "last_login", java.time.LocalDateTime.now(AgentDailyReports.BUSINESS_ZONE).minusDays(45)));
                    case "lookupOwnerProfiles" -> List.of(
                            Map.of("uid", 7001L, "nick_name", "金牌房主", "state", "1", "gift_gold", 12000L, "gift_gold_count", 30000L));
                    default -> List.of();
                });
        var rebateSvc = new RoomOwnerRebateService(rebateMapper);
        Map<String, Object> rebateRes = rebateSvc.analyze(30, true);
        @SuppressWarnings("unchecked")
        Map<String, Object> rebateSum = (Map<String, Object>) rebateRes.get("summary");
        expect(Integer.valueOf(30).equals(rebateSum.get("policyRatePercent"))
                        && Long.valueOf(6000L).equals(rebateSum.get("netRetainedChips"))
                        && Double.valueOf(60.0).equals(rebateSum.get("chipRetentionPct"))
                        && Long.valueOf(700L).equals(rebateSum.get("platformNetFeeGold"))
                        && Long.valueOf(20L).equals(rebateSum.get("rebateVarianceGold"))
                        && Long.valueOf(1L).equals(rebateSum.get("dormantLiabilityOwners")),
                "RoomOwnerRebateService 必须准确汇总留存筹码、平台净服务费、返利偏差与沉睡待领负债");
        var rebateCsv = new java.io.ByteArrayOutputStream();
        rebateSvc.writeCsv(rebateCsv, "daily", rebateRes);
        rebateSvc.writeCsv(rebateCsv, "owners", rebateRes);
        rebateSvc.writeCsv(rebateCsv, "unclaimed", rebateRes);
        expect(rebateCsv.toString(StandardCharsets.UTF_8).contains("金牌房主"),
                "RoomOwnerRebateService 三类 CSV 导出必须包含房主返利与未领负债数据");

        // 6. Wave 45 Feature 3: UnionCrossClubService 运行时校验 + CSV + 零财务表隔离红线
        var unionMapper = (com.j.joker.mapper.UnionCrossClubMapper) java.lang.reflect.Proxy.newProxyInstance(
                OperationsLogicCheck.class.getClassLoader(),
                new Class<?>[]{com.j.joker.mapper.UnionCrossClubMapper.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "listUnions" -> List.of(
                            Map.of("id", 1, "union_name", "神兽主盟", "cost_pattern", 1, "commission", new java.math.BigDecimal("5.00")),
                            Map.of("id", 2, "union_name", "空壳联盟", "cost_pattern", 1, "commission", new java.math.BigDecimal("0.00")));
                    case "listUnionClubAggregates" -> List.of(
                            Map.of("union_id", 1, "from_group_id", 10, "member_count", 25L, "partner_count", 3L, "owner_count", 1L));
                    case "listClubs" -> List.of(
                            Map.of("group_id", 10, "show_group_id", 1010L, "group_name", "活跃一队", "ower_id", 801L, "point_pool", 2000L),
                            Map.of("group_id", 11, "show_group_id", 1011L, "group_name", "换皮二队", "ower_id", 801L, "point_pool", 3000L));
                    case "aggregateClubMemberships" -> List.of(
                            Map.of("group_id", 10, "total_members", 10L, "real_members", 10L, "robot_members", 0L, "partner_count", 2L, "total_points", 500L, "total_vault_points", 200L),
                            Map.of("group_id", 11, "total_members", 6L, "real_members", 2L, "robot_members", 4L, "partner_count", 0L, "total_points", 500L, "total_vault_points", 0L));
                    case "listRecentRealMemberships" -> List.of(
                            Map.of("player_id", 9001L, "group_id", 10, "player_type", 3),
                            Map.of("player_id", 9001L, "group_id", 11, "player_type", 3),
                            Map.of("player_id", 9002L, "group_id", 10, "player_type", 3),
                            Map.of("player_id", 9002L, "group_id", 11, "player_type", 3));
                    case "aggregateClubRounds" -> List.of(Map.of("group_id", 10, "round_count", 50L));
                    case "aggregateClubBills" -> List.of(Map.of("group_id", 10, "bill_rounds", 50L, "fee_total", 1200L));
                    case "aggregateClubActivities" -> List.of(Map.of("group_id", 10, "room_count", 12L));
                    case "lookupUserIdentities" -> List.of(
                            Map.of("uid", 801L, "nick_name", "双群盟主", "state", "1"),
                            Map.of("uid", 9001L, "nick_name", "跨群玩家A", "state", "1"));
                    default -> List.of();
                });
        var unionSvc = new UnionCrossClubService(unionMapper);
        Map<String, Object> unionRes = unionSvc.analyze(30, 2, true);
        @SuppressWarnings("unchecked")
        Map<String, Object> unionSum = (Map<String, Object>) unionRes.get("summary");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> unionPairs = (List<Map<String, Object>>) unionRes.get("overlapPairs");
        expect(Integer.valueOf(1).equals(unionSum.get("activeUnions"))
                        && Integer.valueOf(1).equals(unionSum.get("emptyUnions"))
                        && Integer.valueOf(1).equals(unionSum.get("overlapPairCount"))
                        && Integer.valueOf(2).equals(unionSum.get("multiClubPlayerCount"))
                        && Integer.valueOf(1).equals(unionSum.get("highRobotClubs"))
                        && Integer.valueOf(1).equals(unionSum.get("dormantPoolClubs"))
                        && Boolean.TRUE.equals(unionPairs.getFirst().get("sameOwner")),
                "UnionCrossClubService 必须准确识别活跃/空联盟、跨群同盟主重合对、高机器人群与沉睡积分池俱乐部");
        var unionCsv = new java.io.ByteArrayOutputStream();
        unionSvc.writeCsv(unionCsv, "unions", unionRes);
        unionSvc.writeCsv(unionCsv, "overlap", unionRes);
        unionSvc.writeCsv(unionCsv, "ghosts", unionRes);
        expect(unionCsv.toString(StandardCharsets.UTF_8).contains("神兽主盟") && unionCsv.toString(StandardCharsets.UTF_8).contains("换皮二队"),
                "UnionCrossClubService 三类 CSV 导出必须包含联盟、重合对与僵尸俱乐部数据");

        String unionXml = java.nio.file.Files.readString(
                repoRoot.resolve("backend/api/src/main/resources/mapper/UnionCrossClubMapper.xml"), StandardCharsets.UTF_8);
        expect(!unionXml.contains("ims_tporders") && !unionXml.contains("ims_tpuser")
                        && !unionXml.contains("ims_tpcard") && !unionXml.contains("joker_agent_settlement"),
                "UnionCrossClubMapper.xml 严格禁止触碰任何财务订单或代理表（support 隔离红线）");

        // 7. 审计分类注册 + 权限门禁 + 其余 Track A P2 修复 + 前端 P0/P1/P2 修复与三模块挂载契约
        expect(AuditHistory.ACTION_CATEGORIES.get("orders_finance").contains("导出对账结算与库存周转报表")
                        && AuditHistory.ACTION_CATEGORIES.get("agents").contains("导出对账结算与库存周转报表")
                        && AuditHistory.ACTION_CATEGORIES.get("orders_finance").contains("导出房主返利与筹码留存报表")
                        && AuditHistory.ACTION_CATEGORIES.get("clubs_rooms").contains("导出联盟生态与跨俱乐部治理")
                        && AuditHistory.ACTION_CATEGORIES.get("data_exports").contains("导出对账结算与库存周转报表")
                        && AuditHistory.ACTION_CATEGORIES.get("data_exports").contains("导出房主返利与筹码留存报表")
                        && AuditHistory.ACTION_CATEGORIES.get("data_exports").contains("导出联盟生态与跨俱乐部治理"),
                "Wave 45 新增 3 项 CSV 导出动作必须全部注册到 AuditHistory.ACTION_CATEGORIES");

        String finJava = java.nio.file.Files.readString(repoRoot.resolve("backend/api/src/main/java/com/j/joker/operations/FinanceWorkbench.java"), StandardCharsets.UTF_8);
        String wbJava = java.nio.file.Files.readString(repoRoot.resolve("backend/api/src/main/java/com/j/joker/operations/WorkbenchReports.java"), StandardCharsets.UTF_8);
        String dutyXml = java.nio.file.Files.readString(repoRoot.resolve("backend/api/src/main/resources/mapper/DutyMapper.xml"), StandardCharsets.UTF_8);
        String promoXml = java.nio.file.Files.readString(repoRoot.resolve("backend/api/src/main/resources/mapper/PromotionFunnelMapper.xml"), StandardCharsets.UTF_8);
        String econXml = java.nio.file.Files.readString(repoRoot.resolve("backend/api/src/main/resources/mapper/EconomyBalanceMapper.xml"), StandardCharsets.UTF_8);
        String walletJava = java.nio.file.Files.readString(repoRoot.resolve("backend/api/src/main/java/com/j/joker/wallet/HallWalletController.java"), StandardCharsets.UTF_8);
        String opsCtrlJava = java.nio.file.Files.readString(repoRoot.resolve("backend/api/src/main/java/com/j/joker/operations/OperationsController.java"), StandardCharsets.UTF_8);
        expect(finJava.contains("@GetMapping(\"/recon-sla\")") && finJava.contains("@GetMapping(\"/rebate-yield\")")
                        && wbJava.contains("@GetMapping(\"/clubs/union-governance\")")
                        && dutyXml.contains("<when test=\"kind == 'cases'\">")
                        && promoXml.contains("COALESCE(e.display_price, o.price, 0)")
                        && econXml.contains("rebate_time &gt;= #{sinceLocal}")
                        && econXml.contains("created_at &gt;= #{sinceLocal}")
                        && walletJava.contains("field(\"player_id\").eq(uid)") && !walletJava.contains("limit(20000).as(\"r\")")
                        && opsCtrlJava.contains("queryDouniuSettlements(trimmed, id, maxLimit)"),
                "Wave 45 后端 3 项新接口、Duty/Promotion/Economy/Wallet/Ledger 索引与时区修复必须全部生效");

        String uiJsx = java.nio.file.Files.readString(repoRoot.resolve("client/ops/src/ui.jsx"), StandardCharsets.UTF_8);
        String mallJsx = java.nio.file.Files.readString(repoRoot.resolve("client/ops/src/MallIntelligence.jsx"), StandardCharsets.UTF_8);
        String cpaJsx = java.nio.file.Files.readString(repoRoot.resolve("client/ops/src/ClubPartnerAudit.jsx"), StandardCharsets.UTF_8);
        String govJsx = java.nio.file.Files.readString(repoRoot.resolve("client/ops/src/GovernancePosture.jsx"), StandardCharsets.UTF_8);
        String cmdJsx = java.nio.file.Files.readString(repoRoot.resolve("client/ops/src/CommandPalette.jsx"), StandardCharsets.UTF_8);
        String auditJsx = java.nio.file.Files.readString(repoRoot.resolve("client/ops/src/AuditHistory.jsx"), StandardCharsets.UTF_8);
        String comJsx = java.nio.file.Files.readString(repoRoot.resolve("client/ops/src/Commerce.jsx"), StandardCharsets.UTF_8);
        String sdJsx = java.nio.file.Files.readString(repoRoot.resolve("client/ops/src/ServiceDesk.jsx"), StandardCharsets.UTF_8);
        String selJsx = java.nio.file.Files.readString(repoRoot.resolve("client/ops/src/SelectControl.jsx"), StandardCharsets.UTF_8);
        String chatJsx = java.nio.file.Files.readString(repoRoot.resolve("client/ops/src/OnlineChatDesk.jsx"), StandardCharsets.UTF_8);
        expect(uiJsx.contains("if (React.isValidElement(value)) return value;")
                        && mallJsx.contains("renderers={{") && !mallJsx.contains("shelf_badge:") && !mallJsx.contains("lc_badge:")
                        && cpaJsx.contains("renderers={{") && !cpaJsx.contains("role_badge:") && !cpaJsx.contains("status_badge:")
                        && govJsx.contains("renderers={{") && !govJsx.contains("className=\"op-table\"") && govJsx.contains("className=\"table-scroll\"")
                        && cmdJsx.contains("perm: \"players\"") && cmdJsx.contains("ledger-recon-sla")
                        && cmdJsx.contains("ledger-rebate-yield") && cmdJsx.contains("clubs-union-governance")
                        && cmdJsx.contains("audit-governance")
                        && auditJsx.contains("GovernancePosture")
                        && comJsx.contains("ReconSettlementSla") && comJsx.contains("RoomOwnerRebateCenter")
                        && sdJsx.contains("UnionGovernance") && sdJsx.contains("initialTab !== \"partnerAudit\"")
                        && selJsx.contains("role=\"combobox\"")
                        && chatJsx.contains("{ctx.assets && (")
                        && java.nio.file.Files.exists(repoRoot.resolve("client/ops/src/ReconSettlementSla.jsx"))
                        && java.nio.file.Files.exists(repoRoot.resolve("client/ops/src/RoomOwnerRebateCenter.jsx"))
                        && java.nio.file.Files.exists(repoRoot.resolve("client/ops/src/UnionGovernance.jsx")),
                "Wave 45 前端 P0-1(React.isValidElement+renderers)、P1/P2 修复及三项新模块挂载必须全部到位");
    }

    /** Wave 46：三项零新表运营能力（客服质量/账号安全雷达/代理留存分佣）与 12 项后端及前端 P1/P2 缺陷回归验证。 */
    private static void verifyWave46FeaturesAndHardening() throws Exception {
        java.time.LocalDateTime nowBj = java.time.LocalDateTime.now(AgentDailyReports.BUSINESS_ZONE);
        long nowSec = java.time.Instant.now().getEpochSecond();

        // 1. SupportQualityService：FCR / 重开 / 乒乓转派 / 重复进线 / 反馈投诉漏斗 / 话术采纳率 + CSV
        var sqMapper = (com.j.joker.mapper.SupportQualityMapper) java.lang.reflect.Proxy.newProxyInstance(
                com.j.joker.mapper.SupportQualityMapper.class.getClassLoader(),
                new Class<?>[]{com.j.joker.mapper.SupportQualityMapper.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "listWindowCases" -> List.of(
                            Map.<String, Object>of("id", 501L, "uid", 10001L, "state", "resolved", "category", "账务争议", "source", "chat", "assignee", "cs1", "created_sec", nowSec - 7200),
                            Map.<String, Object>of("id", 502L, "uid", 10001L, "state", "open", "category", "账号问题", "source", "feedback", "assignee", "cs2", "created_sec", nowSec - 3600),
                            Map.<String, Object>of("id", 503L, "uid", 10002L, "state", "resolved", "category", "牌局核查", "source", "ticket", "assignee", "cs1", "created_sec", nowSec - 1800));
                    case "listWindowCaseEvents" -> List.of(
                            Map.<String, Object>of("id", 1L, "case_id", 501L, "action", "指派", "operator_name", "cs1", "detail", "指派给 cs1", "created_at", nowBj.minusHours(2)),
                            Map.<String, Object>of("id", 2L, "case_id", 501L, "action", "指派", "operator_name", "cs2", "detail", "转派给 cs2", "created_at", nowBj.minusHours(1)),
                            Map.<String, Object>of("id", 3L, "case_id", 501L, "action", "指派", "operator_name", "cs1", "detail", "转回 cs1", "created_at", nowBj.minusMinutes(40)),
                            Map.<String, Object>of("id", 4L, "case_id", 501L, "action", "重开工单", "operator_name", "cs1", "detail", "玩家复核重开", "created_at", nowBj.minusMinutes(20)),
                            Map.<String, Object>of("id", 5L, "case_id", 503L, "action", "客服回复", "operator_name", "cs1", "detail", "您好，已为您核实房卡订单，请稍后刷新查看。", "created_at", nowBj.minusMinutes(10)));
                    case "listRecentChatSessions" -> List.of(Map.<String, Object>of("uid", 10001L, "last_message_at", nowBj.minusMinutes(30)));
                    case "listRecentStaffChatMessages" -> List.of(
                            Map.<String, Object>of("sender_name", "cs1", "content", "您好，已为您核实房卡订单，请稍后刷新查看。", "created_at", nowBj.minusMinutes(15)));
                    case "listQuickReplies" -> List.of(
                            Map.<String, Object>of("id", 11L, "scope", "both", "category", "充值", "title", "订单核实回复", "content", "您好，已为您核实房卡订单，请稍后刷新查看。", "updated_by", "admin"),
                            Map.<String, Object>of("id", 12L, "scope", "chat", "category", "活动", "title", "未使用旧模板", "content", "活动暂未开启，请留意大厅公告通知。", "updated_by", "admin"));
                    case "listRecentFeedbackWithCases" -> List.of(
                            Map.<String, Object>of("id", 901L, "uid", 10001L, "content", "充值延迟", "created_at", nowBj.minusHours(3), "case_id", 502L, "case_state", "open"),
                            Map.<String, Object>of("id", 902L, "uid", 10003L, "content", "未转单反馈", "created_at", nowBj.minusHours(2), "case_id", 0L, "case_state", ""));
                    case "listRecentComplaintsWithCases" -> List.of(
                            Map.<String, Object>of("id", 951L, "uid", 10004L, "complaint_type", "卡顿", "content", "进房慢", "created_at", nowBj.minusHours(1), "case_id", 0L, "case_state", ""));
                    case "lookupUserIdentities" -> List.of(
                            Map.<String, Object>of("uid", 10001L, "nick_name", "高频玩家A"),
                            Map.<String, Object>of("uid", 10003L, "nick_name", "反馈玩家C"));
                    default -> List.of();
                });
        var sqSvc = new SupportQualityService(sqMapper);
        var sqData = sqSvc.analyze(14, true);
        @SuppressWarnings("unchecked")
        var sqSum = (Map<String, Object>) sqData.get("summary");
        expect(((Number) sqSum.get("reopenedCases")).longValue() == 1L
                        && ((Number) sqSum.get("pingPongCases")).longValue() == 1L
                        && ((Number) sqSum.get("fcrRatePct")).doubleValue() == 50.0
                        && ((Number) sqSum.get("feedbackConverted")).longValue() == 1L
                        && ((Number) sqSum.get("feedbackTotal")).longValue() == 2L
                        && ((Number) sqSum.get("zeroUseQuickReplies")).intValue() == 1,
                "SupportQualityService 必须准确计算 FCR/重开/乒乓转派/反馈转单漏斗及零采纳话术");
        for (String sec : List.of("rework", "repeatPlayers", "intake", "quickReplies")) {
            var csvOut = new java.io.ByteArrayOutputStream();
            sqSvc.writeCsv(csvOut, sec, sqData);
            expect(csvOut.toString(StandardCharsets.UTF_8).contains("\n"), "SupportQualityService CSV " + sec + " 应有内容");
        }

        // 2. PlayerSecurityRadarService：P1-5 精确计数(含零因子账号不压低 username_only_protected)、脱敏、多端异常与 CSV
        var secMapper = (com.j.joker.mapper.PlayerSecurityRadarMapper) java.lang.reflect.Proxy.newProxyInstance(
                com.j.joker.mapper.PlayerSecurityRadarMapper.class.getClassLoader(),
                new Class<?>[]{com.j.joker.mapper.PlayerSecurityRadarMapper.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "listRecentLoginHistory" -> {
                        List<Map<String, Object>> logs = new java.util.ArrayList<>();
                        for (int i = 0; i < 21; i++) {
                            logs.add(Map.of("uid", 20001L, "device", (i % 2 == 0) ? 1 : 2, "login_time", nowBj.minusMinutes(i + 1)));
                        }
                        yield logs;
                    }
                    case "listRecentRegisteredUids" -> List.of(20001L, 20002L, 20003L, 20004L);
                    case "lookupPlayerSecurityProfiles" -> List.of(
                            Map.<String, Object>ofEntries(
                                    Map.entry("uid", 20001L), Map.entry("nick_name", "受保护用户名"), Map.entry("state", "1"), Map.entry("is_robot", 0), Map.entry("deprecated", 0),
                                    Map.entry("has_username", 1), Map.entry("has_recovery_code", 1), Map.entry("phone_bound", 0), Map.entry("wechat_bound", 0), Map.entry("register_ip", "1.1.1.1"), Map.entry("last_logon_ip", "2.2.2.2")),
                            Map.<String, Object>ofEntries(
                                    Map.entry("uid", 20002L), Map.entry("nick_name", "无恢复码单因子"), Map.entry("state", "1"), Map.entry("is_robot", 0), Map.entry("deprecated", 0),
                                    Map.entry("has_username", 1), Map.entry("has_recovery_code", 0), Map.entry("phone_bound", 0), Map.entry("wechat_bound", 0), Map.entry("register_ip", "1.1.1.2"), Map.entry("last_logon_ip", "1.1.1.2")),
                            Map.<String, Object>ofEntries(
                                    Map.entry("uid", 20003L), Map.entry("nick_name", "零因子老号"), Map.entry("state", "1"), Map.entry("is_robot", 0), Map.entry("deprecated", 0),
                                    Map.entry("has_username", 0), Map.entry("has_recovery_code", 0), Map.entry("phone_bound", 0), Map.entry("wechat_bound", 0), Map.entry("register_ip", "1.1.1.3"), Map.entry("last_logon_ip", "1.1.1.3")),
                            Map.<String, Object>ofEntries(
                                    Map.entry("uid", 20004L), Map.entry("nick_name", "多因子安全号"), Map.entry("state", "1"), Map.entry("is_robot", 0), Map.entry("deprecated", 0),
                                    Map.entry("has_username", 1), Map.entry("has_recovery_code", 1), Map.entry("phone_bound", 1), Map.entry("wechat_bound", 1), Map.entry("register_ip", "1.1.1.4"), Map.entry("last_logon_ip", "1.1.1.4")));
                    case "summarizeWechatAccounts" -> Map.<String, Object>of("bound_accounts", 10L, "orphan_reservations", 1L);
                    case "listWechatRelayFlows" -> List.of(
                            Map.<String, Object>of("status", "failed", "purpose", "login", "error_message", "wx_timeout", "created_sec", nowSec - 600, "expires_at", nowBj.minusMinutes(5)));
                    case "listActivePhoneChallenges" -> List.of(
                            Map.<String, Object>of("uid", 20002L, "failures", 5, "issued_at", nowBj.minusMinutes(3)));
                    case "listPlayerSecurityAuditEvents" -> List.of(
                            Map.<String, Object>of("operator_name", "ops1", "action", "重置密码与恢复码", "subject", "20001", "created_sec", nowSec - 600),
                            Map.<String, Object>of("operator_name", "ops1", "action", "强制玩家下线", "subject", "20001", "created_sec", nowSec - 300));
                    default -> List.of();
                });
        var secSvc = new PlayerSecurityRadarService(secMapper);
        var secData = secSvc.analyze(14, true);
        @SuppressWarnings("unchecked")
        var hygieneRows = (List<Map<String, Object>>) secData.get("hygiene");
        long protectedUserOnly = hygieneRows.stream()
                .filter(r -> "username_only_protected".equals(r.get("key")))
                .mapToLong(r -> ((Number) r.get("playerCount")).longValue()).findFirst().orElse(-1L);
        long unprotectedSingle = hygieneRows.stream()
                .filter(r -> "unprotected_single".equals(r.get("key")))
                .mapToLong(r -> ((Number) r.get("playerCount")).longValue()).findFirst().orElse(-1L);
        expect(protectedUserOnly == 1L && unprotectedSingle == 2L,
                "P1-5: 存在零因子老号时 username_only_protected 必须精准为 1 且 unprotected_single 为 2，实得 " + protectedUserOnly + "/" + unprotectedSingle);
        String secJson = JSON.writeValueAsString(secData);
        expect(!secJson.contains("password_hash") && !secJson.contains("recovery_code_hash") && !secJson.contains("code_hash"),
                "PlayerSecurityRadarService 输出严禁包含敏感哈希字段");
        var secCsv = new java.io.ByteArrayOutputStream();
        secSvc.writeCsv(secCsv, "loginAnomalies", secData);
        expect(secCsv.toString(StandardCharsets.UTF_8).contains("20001"), "PlayerSecurityRadarService CSV 应包含异常登录玩家");

        // 3. AgentHealthService：ops 模式含 platformSurplusYuan，agency 模式严禁泄露任何平台留存字段
        var ahMapper = (com.j.joker.mapper.AgentHealthMapper) java.lang.reflect.Proxy.newProxyInstance(
                com.j.joker.mapper.AgentHealthMapper.class.getClassLoader(),
                new Class<?>[]{com.j.joker.mapper.AgentHealthMapper.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "listActiveAgents" -> List.of(
                            Map.<String, Object>of("id", 301L, "username", "ag_churn", "userid", 30001L, "parentid", 10L, "cardcount", 120L, "addtime", nowBj.minusDays(40)),
                            Map.<String, Object>of("id", 302L, "username", "ag_rise", "userid", 30002L, "parentid", 10L, "cardcount", 500L, "addtime", nowBj.minusDays(20)));
                    case "aggregateDualWindowReports" -> List.of(
                            Map.<String, Object>of("agent_id", 301L, "cur_orders", 0L, "cur_paid", java.math.BigDecimal.ZERO, "cur_comm_cents", 0L, "prev_orders", 10L, "prev_paid", new java.math.BigDecimal("800.00")),
                            Map.<String, Object>of("agent_id", 302L, "cur_orders", 12L, "cur_paid", new java.math.BigDecimal("1200.00"), "cur_comm_cents", 36000L, "prev_orders", 5L, "prev_paid", new java.math.BigDecimal("500.00")));
                    case "aggregateTodayOrdersByAgents" -> List.of();
                    case "aggregateAgentBoundPlayers" -> List.of(
                            Map.<String, Object>of("agent_id", 301L, "total_players", 5L, "cur_new_players", 0L),
                            Map.<String, Object>of("agent_id", 302L, "total_players", 15L, "cur_new_players", 4L));
                    case "aggregateAgentDispatches" -> List.of(
                            Map.<String, Object>of("agent_id", 302L, "cur_dispatched", 80L));
                    case "aggregateAgentSettlementMix" -> List.of(
                            Map.<String, Object>of("agent_id", 302L, "withdraw_cents", 10000L, "reinvest_cents", 20000L, "reinvest_cards", 300L, "approved_count", 2L));
                    case "findGlobalCommissionRates" -> Map.<String, Object>of("l1_rate", 30L, "l2_rate", 10L, "l3_rate", 5L);
                    case "aggregateGlobalCommissionMix" -> Map.<String, Object>of("receipt_count", 20L, "gross_cents", 120000L, "l1_cents", 36000L, "l2_cents", 12000L, "l3_cents", 6000L, "surplus_cents", 66000L);
                    case "aggregateScopedAgentTierIncome" -> Map.<String, Object>of("receipt_count", 10L, "l1_cents", 20000L, "l2_cents", 8000L, "l3_cents", 2000L);
                    default -> List.of();
                });
        var ahSvc = new AgentHealthService(ahMapper);
        var opsAh = ahSvc.analyzeOps(14, "all", null, true);
        var agencyAh = ahSvc.analyzeAgency(10L, 14, "all");
        @SuppressWarnings("unchecked")
        var opsMix = (Map<String, Object>) opsAh.get("commissionMix");
        @SuppressWarnings("unchecked")
        var agencyMix = (Map<String, Object>) agencyAh.get("commissionMix");
        expect("660.00".equals(opsMix.get("platformSurplusYuan")) && !agencyMix.containsKey("platformSurplusYuan") && !agencyMix.containsKey("platformRetentionPct"),
                "AgentHealthService 运营模式应含 platformSurplusYuan，代理门户模式严禁泄露平台净留存字段");

        // 4. Track A P2-1 & P2-2: ReconSettlementSla rawDailyBurn 不误判低频动销为休眠库存 + 精确 open_over_24h
        var reconMapper = (com.j.joker.mapper.ReconSettlementSlaMapper) java.lang.reflect.Proxy.newProxyInstance(
                com.j.joker.mapper.ReconSettlementSlaMapper.class.getClassLoader(),
                new Class<?>[]{com.j.joker.mapper.ReconSettlementSlaMapper.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "listDailyChannelOrders" -> List.of(
                            Map.<String, Object>of("day_idx", 0L, "channel", "rongzhou", "paid_orders", 2L, "paid_amount", new java.math.BigDecimal("100.00")));
                    case "listReconBatches" -> List.of(
                            Map.<String, Object>of("id", "b-w46", "business_day", java.time.LocalDate.now(AgentDailyReports.BUSINESS_ZONE).minusDays(30),
                                    "channel", "rongzhou", "imported", 1, "bill_count", 2L, "issue_count", 250L, "created_by", "fin"));
                    case "summarizeReconItemsByBatches" -> List.of(
                            Map.<String, Object>of("batch_id", "b-w46", "open_issues", 250L, "resolved_issues", 0L, "open_over_24h", 240L, "open_over_72h", 210L));
                    case "listOpenReconDiscrepancies" -> List.of();
                    case "summarizeSettlementPending" -> Map.<String, Object>of("pending_count", 0L, "pending_cents", 0L, "over_24h_count", 0L, "over_72h_count", 0L);
                    case "summarizePendingCardReviews" -> Map.<String, Object>of("pending_count", 0L, "pending_cards", 0L, "over_24h_count", 0L);
                    case "listActiveAgents" -> List.of(
                            Map.<String, Object>of("id", 77L, "username", "slow_burn", "userid", 77001L, "cardcount", 600L));
                    case "aggregateAgentCardBurns" -> List.of(
                            Map.<String, Object>of("agent_id", 77L, "issued_from_stock", 1L, "restocked_cards", 500L));
                    default -> List.of();
                });
        var reconSvc = new ReconSettlementSlaService(reconMapper);
        var reconRes = reconSvc.analyze(30, "", true);
        @SuppressWarnings("unchecked")
        var reconSum = (Map<String, Object>) reconRes.get("summary");
        @SuppressWarnings("unchecked")
        var runway = (List<Map<String, Object>>) reconRes.get("stockRunway");
        expect(((Number) reconSum.get("openDiscrepanciesOver24h")).longValue() == 240L
                        && ((Number) reconSum.get("openDiscrepanciesOver72h")).longValue() == 210L
                        && "healthy".equals(runway.getFirst().get("risk"))
                        && ((Number) runway.getFirst().get("windowRestocked")).longValue() == 500L
                        && runway.getFirst().get("runwayDays") != null,
                "ReconSettlementSlaService 必须采用 summarizeReconItemsByBatches 的精确超期计数，并用未舍入 rawDailyBurn 避免低频出库误判休眠");

        // 5. Track A P2-4 & P2-3: GameRiskService BigInteger 防 signed long 溢出 + type!=1 过滤
        var grMapper = (com.j.joker.mapper.GameRiskMapper) java.lang.reflect.Proxy.newProxyInstance(
                com.j.joker.mapper.GameRiskMapper.class.getClassLoader(),
                new Class<?>[]{com.j.joker.mapper.GameRiskMapper.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "listClosedHundredRounds" -> List.of(
                            Map.<String, Object>of("id", 1L, "tid", 101,
                                    "bankers", "[{\"uid\":8001}]",
                                    "receipt", "[{\"uid\":8001,\"turnBlc\":-5000000000},{\"uid\":8002,\"turnBlc\":4000000000},{\"uid\":8003,\"turnBlc\":1000000000}]",
                                    "closed_at", System.currentTimeMillis() - 60_000L));
                    case "listRecentGiftTransfers" -> List.of(
                            Map.<String, Object>of("id", 10L, "user_id", 8001L, "to_user_id", 8002L, "type", 0, "roomcard_num", 99999L, "create_time", nowBj.minusMinutes(5)),
                            Map.<String, Object>of("id", 9L, "user_id", 8001L, "to_user_id", 8002L, "type", 1, "roomcard_num", 20000L, "create_time", nowBj.minusMinutes(10)));
                    case "douniuSystemSideSummary" -> Map.<String, Object>of("round_count", 0L, "net_delta", 0L);
                    default -> List.of();
                });
        var grSvc = new GameRiskService(grMapper, JSON);
        var grData = grSvc.analyze(24);
        @SuppressWarnings("unchecked")
        var collusion = (List<Map<String, Object>>) grData.get("collusionPairs");
        @SuppressWarnings("unchecked")
        var giftPairs = (List<Map<String, Object>>) grData.get("giftPairs");
        expect(collusion.size() == 2 && ((Number) collusion.getFirst().get("transferredChips")).longValue() == 4_000_000_000L,
                "P2-4: GameRiskService 大额庄闲归因必须使用 BigInteger 防止 signed long 溢出");
        expect(giftPairs.size() == 1 && ((Number) giftPairs.getFirst().get("totalGold")).longValue() == 20_000L,
                "P2-3: GameRiskService 必须在服务层剔除 type=0 房卡互赠，仅计入 type=1 金币互赠");

        // 6. Track A P1-4, P2-5, P2-6 & AuditHistory / 前端 Wave 46 静态契约校验
        var cwd = java.nio.file.Path.of("").toAbsolutePath();
        var repoRoot = java.nio.file.Files.exists(cwd.resolve("backend/api")) ? cwd : cwd.getParent().getParent();
        String auditJava = java.nio.file.Files.readString(repoRoot.resolve("backend/api/src/main/java/com/j/joker/operations/AuditHistory.java"), StandardCharsets.UTF_8);
        String maintJava = java.nio.file.Files.readString(repoRoot.resolve("backend/api/src/main/java/com/j/joker/operations/MaintenanceController.java"), StandardCharsets.UTF_8);
        String crashJava = java.nio.file.Files.readString(repoRoot.resolve("backend/api/src/main/java/com/j/joker/operations/CrashDiagnosticsService.java"), StandardCharsets.UTF_8);
        String stmtJava = java.nio.file.Files.readString(repoRoot.resolve("backend/api/src/main/java/com/j/joker/operations/AgencyStatementService.java"), StandardCharsets.UTF_8);
        expect(auditJava.contains("导出客服质量与反馈转化报表") && auditJava.contains("导出玩家账号安全态势报表")
                        && auditJava.contains("导出代理留存衰减与分佣效率报表") && auditJava.contains("导出下级代理健康周报")
                        && maintJava.contains("if (selection == null) throw new IllegalArgumentException")
                        && crashJava.contains("if (cache.size() >= 64) cache.clear();")
                        && stmtJava.contains("if (!trimmed.isEmpty()) {"),
                "Wave 46 后端审计注册、MaintenanceController 空参防护、CrashDiagnostics 缓存上限与 AgencyStatement 纯数字单号检索必须到位");

        String uiJsx = java.nio.file.Files.readString(repoRoot.resolve("client/ops/src/ui.jsx"), StandardCharsets.UTF_8);
        String cssTxt = java.nio.file.Files.readString(repoRoot.resolve("client/ops/src/business.css"), StandardCharsets.UTF_8);
        String caseJsx = java.nio.file.Files.readString(repoRoot.resolve("client/ops/src/CaseQueue.jsx"), StandardCharsets.UTF_8);
        String sdJsx = java.nio.file.Files.readString(repoRoot.resolve("client/ops/src/ServiceDesk.jsx"), StandardCharsets.UTF_8);
        String comJsx = java.nio.file.Files.readString(repoRoot.resolve("client/ops/src/Commerce.jsx"), StandardCharsets.UTF_8);
        String agJsx = java.nio.file.Files.readString(repoRoot.resolve("client/ops/src/Agency.jsx"), StandardCharsets.UTF_8);
        String cmdJsx = java.nio.file.Files.readString(repoRoot.resolve("client/ops/src/CommandPalette.jsx"), StandardCharsets.UTF_8);
        String selJsx = java.nio.file.Files.readString(repoRoot.resolve("client/ops/src/SelectControl.jsx"), StandardCharsets.UTF_8);
        String cohJsx = java.nio.file.Files.readString(repoRoot.resolve("client/ops/src/CohortMatrix.jsx"), StandardCharsets.UTF_8);
        String audJsx = java.nio.file.Files.readString(repoRoot.resolve("client/ops/src/AuditHistory.jsx"), StandardCharsets.UTF_8);
        expect(uiJsx.contains("key === \"logins24h\"") && uiJsx.contains("Dispatched|Restocked")
                        && cssTxt.contains(".op-inline > .op-tabs")
                        && caseJsx.contains("SupportQualityCenter") && caseJsx.contains("quality: \"服务质量与转化\"")
                        && sdJsx.contains("PlayerSecurityRadar") && sdJsx.contains("security: \"账号安全与登录态\"")
                        && comJsx.contains("AgentNetworkHealth") && comJsx.contains("agentHealth: \"代理留存与分佣\"")
                        && agJsx.contains("AgentNetworkHealth") && agJsx.contains("teamHealth: \"下级健康与分佣结构\"") && agJsx.contains("开始日期不能晚于结束日期")
                        && cmdJsx.contains("tickets-quality") && cmdJsx.contains("players-security") && cmdJsx.contains("agents-health") && cmdJsx.contains("ledger-agent-health")
                        && selJsx.contains("visibleItems.length") && selJsx.contains("e.key === \" \" && !showSearch")
                        && cohJsx.contains("const canFilterAgent = allowed(identity, \"agents\") || allowed(identity, \"ledger\")")
                        && audJsx.contains("导出玩家关联图谱")
                        && java.nio.file.Files.exists(repoRoot.resolve("client/ops/src/SupportQualityCenter.jsx"))
                        && java.nio.file.Files.exists(repoRoot.resolve("client/ops/src/PlayerSecurityRadar.jsx"))
                        && java.nio.file.Files.exists(repoRoot.resolve("client/ops/src/AgentNetworkHealth.jsx")),
                "Wave 46 前端三项新模块挂载、CommandPalette 四条新路由及 P1/P2 UI 修复必须全部到位");
    }

    /** Wave 47：三项零新表全栈能力（百人庄家与限红/首充与商品阶梯/代理会员耗卡动销）及 Track A/B 全量缺陷回归验证。 */
    private static void verifyWave47FeaturesAndHardening() throws Exception {
        java.time.LocalDateTime nowBj = java.time.LocalDateTime.now(AgentDailyReports.BUSINESS_ZONE);
        long nowSec = java.time.Instant.now().getEpochSecond();
        long nowMs = System.currentTimeMillis();

        // 1. HundredEcologyService：真人庄家占比、门区限红≥80%触顶、实时排庄队列、严禁输出 cards + CSV
        var heMapper = (com.j.joker.mapper.HundredEcologyMapper) java.lang.reflect.Proxy.newProxyInstance(
                com.j.joker.mapper.HundredEcologyMapper.class.getClassLoader(),
                new Class<?>[]{com.j.joker.mapper.HundredEcologyMapper.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "listHundredRooms" -> List.of(
                            Map.<String, Object>of("tid", 6619137, "level_id", 101, "banker_seats", 1,
                                    "min_capital", 10000, "max_rounds", 5, "area_limit", 100000, "bet_seconds", 30));
                    case "listClosedHundredRounds" -> List.of(
                            Map.<String, Object>of("id", "r-h1", "tid", 6619137, "area_limit", 100000,
                                    "bankers", "[{\"uid\":60001}]",
                                    "receipt", "[{\"uid\":60001,\"turnBlc\":15000}]",
                                    "closed_at", nowMs - 120_000L),
                            Map.<String, Object>of("id", "r-s1", "tid", 6619137, "area_limit", 100000,
                                    "bankers", "[{\"uid\":999999999}]",
                                    "receipt", "[{\"uid\":999999999,\"turnBlc\":-8000}]",
                                    "closed_at", nowMs - 60_000L));
                    case "aggregateAreaOrdersByRoundIds" -> List.of(
                            Map.<String, Object>of("round_id", "r-h1", "area", 1, "bet_orders", 12L, "unique_bettors", 8L, "total_chips", 85000L),
                            Map.<String, Object>of("round_id", "r-s1", "area", 2, "bet_orders", 5L, "unique_bettors", 4L, "total_chips", 30000L));
                    case "listLiveBankerQueue" -> List.of(
                            Map.<String, Object>of("seq", 10L, "tid", 6619137, "uid", 60001L, "served", 2, "retiring", false));
                    case "lookupUsers" -> List.of(
                            Map.<String, Object>of("uid", 60001L, "nick_name", "龙虎大庄", "state", "1"));
                    default -> List.of();
                });
        var heSvc = new HundredEcologyService(heMapper, JSON);
        var heData = heSvc.analyze(14, null, true);
        @SuppressWarnings("unchecked")
        var heSum = (Map<String, Object>) heData.get("summary");
        @SuppressWarnings("unchecked")
        var heTables = (List<Map<String, Object>>) heData.get("tables");
        expect(((Number) heSum.get("humanBankerPct")).doubleValue() == 50.0
                        && ((Number) heSum.get("capHitRounds")).intValue() == 1
                        && ((Number) heSum.get("systemBankerNet")).longValue() == -8000L
                        && ((Number) heSum.get("humanBankerNet")).longValue() == 15000L
                        && "cap_tight".equals(heTables.getFirst().get("health"))
                        && !JSON.writeValueAsString(heData).contains("\"cards\""),
                "HundredEcologyService 必须准确统计真人坐庄占比、限红触顶并严禁暴露 cards");
        for (String sec : List.of("tables", "areas", "bankers", "queue")) {
            var out = new java.io.ByteArrayOutputStream();
            heSvc.writeCsv(out, sec, heData);
            expect(out.toString(StandardCharsets.UTF_8).contains("\n"), "HundredEcology CSV " + sec + " 应有内容");
        }

        // 2. FirstPayLifecycleService：精确终身首单过滤老客、5x5 价位阶梯升级与破冰 SKU LTV 倍数 + CSV
        var fpMapper = (com.j.joker.mapper.FirstPayLifecycleMapper) java.lang.reflect.Proxy.newProxyInstance(
                com.j.joker.mapper.FirstPayLifecycleMapper.class.getClassLoader(),
                new Class<?>[]{com.j.joker.mapper.FirstPayLifecycleMapper.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "listWindowBuyerIds" -> List.of(70001L, 70002L, 70003L);
                    case "listLifetimePaidOrdersForPlayers" -> List.of(
                            // 70001: 窗口内首单 ¥6 (T1) -> 2天后复购 ¥50 (T3) => 向上升级
                            Map.<String, Object>of("orderid", 1L, "player_id", 70001L, "goodsid", 10L, "good_type", 0, "eff_price", new java.math.BigDecimal("6.00"), "eff_ts", nowSec - 5 * 86400L),
                            Map.<String, Object>of("orderid", 2L, "player_id", 70001L, "goodsid", 20L, "good_type", 0, "eff_price", new java.math.BigDecimal("50.00"), "eff_ts", nowSec - 3 * 86400L),
                            // 70002: 窗口内首单 ¥20 (T2)，未复购
                            Map.<String, Object>of("orderid", 3L, "player_id", 70002L, "goodsid", 11L, "good_type", 0, "eff_price", new java.math.BigDecimal("20.00"), "eff_ts", nowSec - 2 * 86400L),
                            // 70003: 60天前已有首单，本窗复购 => returningPayersInWindow，不计入 newFirstPayers
                            Map.<String, Object>of("orderid", 4L, "player_id", 70003L, "goodsid", 10L, "good_type", 0, "eff_price", new java.math.BigDecimal("6.00"), "eff_ts", nowSec - 60 * 86400L),
                            Map.<String, Object>of("orderid", 5L, "player_id", 70003L, "goodsid", 20L, "good_type", 0, "eff_price", new java.math.BigDecimal("50.00"), "eff_ts", nowSec - 86400L));
                    case "lookupPlayerOrigins" -> List.of(
                            Map.<String, Object>of("uid", 70001L, "nick_name", "升档玩家A", "state", "1", "agent_id", 55L, "reg_sec", nowSec - 5 * 86400L - 1800L, "has_promoter", 0),
                            Map.<String, Object>of("uid", 70002L, "nick_name", "首单玩家B", "state", "1", "agent_id", 0L, "reg_sec", nowSec - 4 * 86400L, "has_promoter", 1),
                            Map.<String, Object>of("uid", 70003L, "nick_name", "老客C", "state", "1", "agent_id", 0L, "reg_sec", nowSec - 90 * 86400L, "has_promoter", 0));
                    case "listGoodsCatalog" -> List.of(
                            Map.<String, Object>of("goodsid", 10L, "goodsname", "6元破冰卡", "goodsprice", new java.math.BigDecimal("6.00"), "cardnum", 12, "category_type", "0"),
                            Map.<String, Object>of("goodsid", 11L, "goodsname", "20元房卡包", "goodsprice", new java.math.BigDecimal("20.00"), "cardnum", 45, "category_type", "0"),
                            Map.<String, Object>of("goodsid", 20L, "goodsname", "50元进阶包", "goodsprice", new java.math.BigDecimal("50.00"), "cardnum", 120, "category_type", "0"));
                    default -> List.of();
                });
        var fpSvc = new FirstPayLifecycleService(fpMapper);
        var fpData = fpSvc.analyze(30, "all", true);
        @SuppressWarnings("unchecked")
        var fpSum = (Map<String, Object>) fpData.get("summary");
        @SuppressWarnings("unchecked")
        var fpUpgraders = (List<Map<String, Object>>) fpData.get("topUpgraders");
        expect(((Number) fpSum.get("newFirstPayers")).longValue() == 2L
                        && ((Number) fpSum.get("returningPayersInWindow")).longValue() == 1L
                        && ((Number) fpSum.get("repeatAfterFirst")).longValue() == 1L
                        && ((Number) fpSum.get("repurchaseRatePct")).doubleValue() == 50.0
                        && ((Number) fpSum.get("stepUpPayers")).longValue() == 1L
                        && fpUpgraders.size() == 1
                        && Long.valueOf(70001L).equals(fpUpgraders.getFirst().get("uid")),
                "FirstPayLifecycleService 必须按全生命周期精准剔除老客、还原首充破冰与阶梯升级");
        for (String sec : List.of("latencyBuckets", "repurchaseBuckets", "icebreakerSkus", "upgradeMatrix", "topUpgraders")) {
            var out = new java.io.ByteArrayOutputStream();
            fpSvc.writeCsv(out, sec, fpData);
            expect(out.toString(StandardCharsets.UTF_8).contains("\n"), "FirstPayLifecycle CSV " + sec + " 应有内容");
        }

        // 3. AgentMemberCardBurnService：ops vs agency 双门户隔离、急补商机(屏蔽封禁号)与疑似囤卡预警
        var burnMapper = (com.j.joker.mapper.AgentMemberCardBurnMapper) java.lang.reflect.Proxy.newProxyInstance(
                com.j.joker.mapper.AgentMemberCardBurnMapper.class.getClassLoader(),
                new Class<?>[]{com.j.joker.mapper.AgentMemberCardBurnMapper.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "listActiveAgents" -> List.of(
                            Map.<String, Object>of("id", 88L, "username", "ag_88", "userid", 88001L, "cardcount", 450L));
                    case "listBoundMembersByAgents" -> List.of(
                            Map.<String, Object>of("uid", 80101L, "nick_name", "急补房主", "state", "1", "agent_id", 88L, "card_count", 0L, "last_login", nowBj.minusHours(2), "create_date", nowBj.minusDays(20)),
                            Map.<String, Object>of("uid", 80102L, "nick_name", "疑似囤卡号", "state", "1", "agent_id", 88L, "card_count", 35L, "last_login", nowBj.minusHours(5), "create_date", nowBj.minusDays(10)),
                            Map.<String, Object>of("uid", 80103L, "nick_name", "已封禁号", "state", "0", "agent_id", 88L, "card_count", 0L, "last_login", nowBj.minusHours(1), "create_date", nowBj.minusDays(5)));
                    case "listWindowCardDispatches" -> List.of(
                            Map.<String, Object>of("agent_id", 88L, "uid", 80102L, "dispatch_count", 1L, "dispatched_cards", 30L, "last_dispatch_sec", nowSec - 3600L));
                    case "aggregateMemberFriendTables" -> List.of(
                            Map.<String, Object>of("uid", 80101L, "friend_tables", 4L, "friend_hosted", 2L),
                            Map.<String, Object>of("uid", 80103L, "friend_tables", 3L, "friend_hosted", 1L));
                    case "aggregateMemberDouniuActivities" -> List.of();
                    case "aggregateMemberWindowOrders" -> List.of();
                    default -> List.of();
                });
        var burnSvc = new AgentMemberCardBurnService(burnMapper);
        var opsBurn = burnSvc.analyzeOps(14, null, true);
        var agencyBurn = burnSvc.analyzeAgency(88L, 14);
        @SuppressWarnings("unchecked")
        var agencyLeads = (List<Map<String, Object>>) agencyBurn.get("replenishLeads");
        @SuppressWarnings("unchecked")
        var agencyAudit = (List<Map<String, Object>>) agencyBurn.get("dispatchAudit");
        expect(opsBurn.containsKey("topAgents")
                        && !agencyBurn.containsKey("topAgents")
                        && agencyLeads.size() == 1
                        && Long.valueOf(80101L).equals(agencyLeads.getFirst().get("uid"))
                        && "urgent".equals(agencyLeads.getFirst().get("urgency"))
                        && agencyAudit.size() == 1
                        && "hoarding_risk".equals(agencyAudit.getFirst().get("status")),
                "AgentMemberCardBurnService 必须实现 ops/agency 严格隔离、剔除封禁号并识别急补商机与囤卡预警");
        boolean rejectedAgencyTopAgents = false;
        try {
            AgentMemberCardBurnService.validateCsvSection("topAgents", false);
        } catch (org.springframework.web.server.ResponseStatusException expected) {
            rejectedAgencyTopAgents = true;
        }
        expect(rejectedAgencyTopAgents, "代理门户严禁导出 ops 专属 topAgents 分区");

        // 4. Track A P1-1: ReconSettlementSlaService 复核批次去重，仅对最新 winningBatchIds 查询未闭环差异
        final List<String> queriedDiffBatchIds = new java.util.ArrayList<>();
        var dedupeReconMapper = (com.j.joker.mapper.ReconSettlementSlaMapper) java.lang.reflect.Proxy.newProxyInstance(
                com.j.joker.mapper.ReconSettlementSlaMapper.class.getClassLoader(),
                new Class<?>[]{com.j.joker.mapper.ReconSettlementSlaMapper.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "listReconBatches" -> List.of(
                            Map.<String, Object>of("id", "b-new", "business_day", java.time.LocalDate.now(AgentDailyReports.BUSINESS_ZONE).minusDays(1),
                                    "channel", "rongzhou", "imported", 1, "bill_count", 5L, "issue_count", 0L, "created_by", "fin2"),
                            Map.<String, Object>of("id", "b-old", "business_day", java.time.LocalDate.now(AgentDailyReports.BUSINESS_ZONE).minusDays(1),
                                    "channel", "rongzhou", "imported", 1, "bill_count", 5L, "issue_count", 3L, "created_by", "fin1"));
                    case "listOpenReconDiscrepancies" -> {
                        @SuppressWarnings("unchecked")
                        List<String> ids = (List<String>) args[0];
                        queriedDiffBatchIds.addAll(ids);
                        yield List.of();
                    }
                    case "summarizeSettlementPending" -> Map.<String, Object>of("pending_count", 0L, "pending_cents", 0L, "over_24h_count", 0L, "over_72h_count", 0L);
                    case "summarizePendingCardReviews" -> Map.<String, Object>of("pending_count", 0L, "pending_cards", 0L, "over_24h_count", 0L);
                    default -> List.of();
                });
        new ReconSettlementSlaService(dedupeReconMapper).analyze(7, "", true);
        expect(queriedDiffBatchIds.equals(List.of("b-new")),
                "P1-1: ReconSettlementSlaService 必须仅将最新生效批次 b-new 传入 listOpenReconDiscrepancies，实得 " + queriedDiffBatchIds);

        // 5. Track A P1-3: PlayerSecurityRadarService 过期的 pending 微信中转流应计入 relayExpired 而非 relayPending
        var expRelayMapper = (com.j.joker.mapper.PlayerSecurityRadarMapper) java.lang.reflect.Proxy.newProxyInstance(
                com.j.joker.mapper.PlayerSecurityRadarMapper.class.getClassLoader(),
                new Class<?>[]{com.j.joker.mapper.PlayerSecurityRadarMapper.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "summarizeWechatAccounts" -> Map.<String, Object>of("bound_accounts", 1L, "orphan_reservations", 0L);
                    case "listWechatRelayFlows" -> List.of(
                            Map.<String, Object>of("status", "pending", "purpose", "login", "error_message", "", "created_sec", nowSec - 1200, "expires_at", nowBj.minusMinutes(10)));
                    default -> List.of();
                });
        @SuppressWarnings("unchecked")
        var expRelaySum = (Map<String, Object>) new PlayerSecurityRadarService(expRelayMapper).analyze(7, true).get("summary");
        expect(((Number) expRelaySum.get("relayExpired")).longValue() == 1L
                        && ((Number) expRelaySum.get("relayPending")).longValue() == 0L,
                "P1-3: 已过 expires_at 的 pending 中转流必须归类为 relayExpired");

        // 6. Track A P2-1 & P2-4: AgentHealth 新入驻 <14 天零流水归为 never_activated + PlayerRelation 区分金币/房卡
        var newAgentMapper = (com.j.joker.mapper.AgentHealthMapper) java.lang.reflect.Proxy.newProxyInstance(
                com.j.joker.mapper.AgentHealthMapper.class.getClassLoader(),
                new Class<?>[]{com.j.joker.mapper.AgentHealthMapper.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "listActiveAgents" -> List.of(
                            Map.<String, Object>of("id", 401L, "username", "ag_new3d", "userid", 40001L, "parentid", 0L, "cardcount", 50L, "addtime", nowBj.minusDays(3)));
                    case "aggregateAgentBoundPlayers" -> List.of(
                            Map.<String, Object>of("agent_id", 401L, "total_players", 2L, "cur_new_players", 2L));
                    case "findGlobalCommissionRates" -> Map.<String, Object>of("l1_rate", 30L, "l2_rate", 10L, "l3_rate", 5L);
                    case "aggregateGlobalCommissionMix" -> Map.<String, Object>of("receipt_count", 0L, "gross_cents", 0L, "l1_cents", 0L, "l2_cents", 0L, "l3_cents", 0L, "surplus_cents", 0L);
                    default -> List.of();
                });
        @SuppressWarnings("unchecked")
        var newAgList = (List<Map<String, Object>>) new AgentHealthService(newAgentMapper).analyzeOps(14, "all", null, true).get("lifecycle");
        expect("never_activated".equals(newAgList.getFirst().get("lifecycle")),
                "P2-1: 入驻不足 14 天且无流水的代理应归类为 never_activated 而非 churned");

        var splitGiftMapper = (com.j.joker.mapper.PlayerRelationMapper) java.lang.reflect.Proxy.newProxyInstance(
                com.j.joker.mapper.PlayerRelationMapper.class.getClassLoader(),
                new Class<?>[]{com.j.joker.mapper.PlayerRelationMapper.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "findAnchor" -> Map.of("uid", 9001L, "nick_name", "锚点", "state", "1", "agent_id", 0L, "last_ip", "", "register_ip", "");
                    case "listGiftOut" -> List.of(
                            Map.<String, Object>of("peer_uid", 9002L, "type", 1, "roomcard_num", 5000L),
                            Map.<String, Object>of("peer_uid", 9002L, "type", 0, "roomcard_num", 12L));
                    case "lookupPeerProfiles" -> List.of(Map.of("uid", 9002L, "nick_name", "受赠号", "state", "1", "last_ip", ""));
                    default -> List.of();
                });
        @SuppressWarnings("unchecked")
        var splitPeers = (List<Map<String, Object>>) new PlayerRelationService(splitGiftMapper, JSON)
                .explore(9001L, Set.of("players", "ledger")).get("peers");
        expect(Long.valueOf(5000L).equals(splitPeers.getFirst().get("giftOutGold"))
                        && Long.valueOf(12L).equals(splitPeers.getFirst().get("giftOutCards")),
                "P2-4: PlayerRelationService 必须将金币(type=1)与房卡(type=0)转赠分别汇总");

        // 7. AuditHistory 4 项新导出动作与前端 Wave 47 三模块/12 项修复静态契约
        var cwd = java.nio.file.Path.of("").toAbsolutePath();
        var repoRoot = java.nio.file.Files.exists(cwd.resolve("backend/api")) ? cwd : cwd.getParent().getParent();
        expect(AuditHistory.ACTION_CATEGORIES.get("clubs_rooms").contains("导出百人场庄家生态与门区限红报表")
                        && AuditHistory.ACTION_CATEGORIES.get("orders_finance").contains("导出玩家首充转化与商品阶梯升级报表")
                        && AuditHistory.ACTION_CATEGORIES.get("agents").contains("导出直属会员补卡商机与派卡动销")
                        && AuditHistory.ACTION_CATEGORIES.get("agents").contains("导出代理会员房卡耗损与派卡动销诊断")
                        && AuditHistory.ACTION_CATEGORIES.get("data_exports").contains("导出百人场庄家生态与门区限红报表")
                        && AuditHistory.ACTION_CATEGORIES.get("data_exports").contains("导出玩家首充转化与商品阶梯升级报表")
                        && AuditHistory.ACTION_CATEGORIES.get("data_exports").contains("导出直属会员补卡商机与派卡动销")
                        && AuditHistory.ACTION_CATEGORIES.get("data_exports").contains("导出代理会员房卡耗损与派卡动销诊断"),
                "Wave 47 新增 4 项 CSV 导出动作必须全部注册到 AuditHistory.ACTION_CATEGORIES");

        String sqJsx = java.nio.file.Files.readString(repoRoot.resolve("client/ops/src/SupportQualityCenter.jsx"), StandardCharsets.UTF_8);
        String cdwJsx = java.nio.file.Files.readString(repoRoot.resolve("client/ops/src/CaseDetailWorkbench.jsx"), StandardCharsets.UTF_8);
        String formsCss = java.nio.file.Files.readString(repoRoot.resolve("client/ops/src/forms.css"), StandardCharsets.UTF_8);
        String bizJsx = java.nio.file.Files.readString(repoRoot.resolve("client/ops/src/Business.jsx"), StandardCharsets.UTF_8);
        String comJsx = java.nio.file.Files.readString(repoRoot.resolve("client/ops/src/Commerce.jsx"), StandardCharsets.UTF_8);
        String agJsx = java.nio.file.Files.readString(repoRoot.resolve("client/ops/src/Agency.jsx"), StandardCharsets.UTF_8);
        String cmdJsx = java.nio.file.Files.readString(repoRoot.resolve("client/ops/src/CommandPalette.jsx"), StandardCharsets.UTF_8);
        expect(sqJsx.contains("kind: row.sourceKind") && sqJsx.contains("id: Number(row.sourceId)")
                        && sqJsx.contains("broadcastSupportChange()") && sqJsx.contains("<Message value={convertTask.message}")
                        && cdwJsx.contains("const [drafts, setDrafts] = useState({ reply: \"\", note: \"\", resolve: \"\" })")
                        && formsCss.contains(".op-inline > .op-select")
                        && bizJsx.contains("HundredEcologyCenter") && bizJsx.contains("hundredEcology: \"百人庄家与限红\"")
                        && comJsx.contains("FirstPayLifecycle") && comJsx.contains("AgentMemberCardBurn")
                        && agJsx.contains("AgentMemberCardBurn") && agJsx.contains("memberBurn: \"补卡商机与动销\"")
                        && cmdJsx.contains("rooms-hundred-ecology") && cmdJsx.contains("ledger-first-pay")
                        && cmdJsx.contains("orders-first-pay") && cmdJsx.contains("agents-member-burn")
                        && cmdJsx.contains("ledger-agent-card-burn")
                        && java.nio.file.Files.exists(repoRoot.resolve("client/ops/src/HundredEcologyCenter.jsx"))
                        && java.nio.file.Files.exists(repoRoot.resolve("client/ops/src/FirstPayLifecycle.jsx"))
                        && java.nio.file.Files.exists(repoRoot.resolve("client/ops/src/AgentMemberCardBurn.jsx")),
                "Wave 47 前端三项新模块挂载、CommandPalette 五条新路由及 P0/P1/P2 修复必须全部到位");
    }

    public static void main(String[] args) throws Exception {
        verifyHundredActivityFiltering();
        verifyRoomDecodingAndAreaLabels();
        verifyRebateCeilingAndCsvAndUploadSafety();
        verifyLoopbackGuardHundredSpecAndConfigAllowlist();
        verifyAgencyQueriesAndStaleRouteDetection();
        verifyWave33AuditSanitizationAndPasswordGuards();
        verifyWave34SecurityAndValidationGuards();
        verifyWave35ConcurrencyAndProtocolGuards();
        verifyWave36SecurityAndExportGuards();
        verifyWave37HardeningAndFeatures();
        verifyWave38BusinessAndSecurity();
        verifyWave39FeaturesAndHardening();
        verifyWave40HardeningAndFeatures();
        verifyWave41FeaturesAndHardening();
        verifyWave42FeaturesAndHardening();
        verifyWave43FeaturesAndHardening();
        verifyWave44FeaturesAndHardening();
        verifyWave45FeaturesAndHardening();
        verifyWave46FeaturesAndHardening();
        verifyWave47FeaturesAndHardening();
        System.out.println("Verified hundred-player report filtering, card/area/Baccarat decoding, rebate ceiling rounding, CSV formula guard, loopback guard, hundred-room spec invariants, agency Flex queries, stale route detection, Wave 33-47 security/concurrency/business/economy/cohorts/game-risk/agency-statement/playstyle-diagnostics/quick-search/crash-clusters/promotion-funnel/player-relations/mall-intelligence/club-governance/ops-governance/recon-sla/rebate-yield/union-governance/support-quality/player-security-radar/agent-health/hundred-ecology/first-pay-lifecycle/agent-member-card-burn/audit guards and avatar magic-byte detection.");
    }
}
