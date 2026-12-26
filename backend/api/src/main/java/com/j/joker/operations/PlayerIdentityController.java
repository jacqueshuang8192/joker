package com.j.joker.operations;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import com.j.joker.cache.CacheManager;
import com.j.joker.interceptor.PlayerSessionRequired;
import com.j.joker.mapper.TUserMapper;
import com.j.joker.model.TUser;
import com.j.joker.service.common.PhonePasswords;
import com.j.joker.service.common.UserService;
import com.j.joker.service.common.UsernameService;
import com.j.joker.service.player.PlayerService;
import com.j.joker.utils.InfServerException;
import com.j.joker.utils.RateLimiter;
import com.j.joker.vo.response.Response;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.*;
import javax.imageio.ImageIO;
import org.apache.commons.codec.digest.DigestUtils;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/playerUser")
public class PlayerIdentityController {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Pbkdf2PasswordEncoder HASH = Pbkdf2PasswordEncoder.defaultsForSpringSecurity_v5_8();
    private final IdentityProvider provider;
    private final Environment env;
    private final PlayerIdentityStore identities;
    private final WechatConfigStore wechatConfig;
    private final UsernameService usernames;
    private final TransactionTemplate tx;
    private final Channels channels;
    private final PlayerService players;
    private final UserService sessions;
    private final TUserMapper users;

    public PlayerIdentityController(
            Channels channels,
            PlayerIdentityStore identities,
            WechatConfigStore wechatConfig,
            UsernameService usernames,
            Environment env,
            IdentityProvider provider,
            PlayerService players,
            UserService sessions,
            TUserMapper users,
            @Qualifier("transactionManager") PlatformTransactionManager manager) {
        this.channels = channels;
        this.identities = identities;
        this.wechatConfig = wechatConfig;
        this.usernames = usernames;
        this.env = env;
        this.provider = provider;
        this.players = players;
        this.sessions = sessions;
        this.users = users;
        this.tx = new TransactionTemplate(manager);
    }

    public record Phone(String phone, String oldPassword, String code, String newPassword) {}
    public record Wechat(String code, Integer device) {}
    public record RelayStartRequest(Integer device) {}
    public record RelayPoll(String flowId, String pollToken) {}
    public record SetupUsername(String username, String password, Boolean autoGenerate) {}

    @ModelAttribute
    void noCache(HttpServletResponse res) {
        res.setHeader("Cache-Control", "no-store");
    }

    static Response ok(Object data) {
        var r = new Response();
        r.setData(data);
        return r;
    }

    static Response fail(String msg) {
        var r = new Response();
        r.setReturnCode("1");
        r.setError(msg);
        return r;
    }

    private static boolean validPhone(String phone) {
        return phone != null && phone.matches("1[3-9][0-9]{9}");
    }

    private static String randomHex(int bytes) {
        byte[] buf = new byte[bytes];
        RANDOM.nextBytes(buf);
        return HexFormat.of().formatHex(buf);
    }

    private static byte[] sha256(String text) {
        return DigestUtils.sha256((text == null ? "" : text).getBytes(StandardCharsets.UTF_8));
    }

    @PostMapping(value = "/phone/requestCode", consumes = "application/json")
    public Response send(@RequestBody Phone input, jakarta.servlet.http.HttpServletRequest request) {
        if (input == null || !validPhone(input.phone())) return fail("请输入正确手机号");
        if (!com.j.joker.utils.RateLimiter.allow("id:sms", request, input.phone(), 10, 3, 60_000L)) {
            return fail("请求过于频繁，请稍后再试");
        }
        String key = env.getProperty("sms.APPKEY", ""), template = env.getProperty("sms.tpl_id", "");
        if (key.isBlank() || template.isBlank()) return fail("短信渠道尚未配置");
        String code = String.format(Locale.ROOT, "%06d", RANDOM.nextInt(1000000));
        // 先在事务外计算 PBKDF2 摘要，避免在行锁内执行高开销哈希
        String precomputedDigest = HASH.encode(code);
        record Delivery(long uid, String digest) {}
        Delivery delivery = tx.execute(s -> {
            Long id = identities.lockPhone(input.phone());
            if (id == null) return null;
            if (identities.recentlyIssued(id)) return null;
            identities.issueCode(id, precomputedDigest);
            return new Delivery(id, precomputedDigest);
        });
        if (delivery != null) {
            try {
                provider.sendSms(input.phone(), template, key, code);
            } catch (Exception e) {
                if (e instanceof InterruptedException) Thread.currentThread().interrupt();
                identities.invalidateDelivery(delivery.uid(), delivery.digest());
                return fail("短信发送失败，请稍后重试");
            }
        }
        return ok("如该手机号已注册，请查收短信");
    }

    @PostMapping(value = "/phone/changePassword", consumes = "application/json")
    public Response change(@RequestBody Phone input, jakarta.servlet.http.HttpServletRequest request) {
        if (input == null) return fail("请核对手机号，新密码须为 8 至 64 字节");
        if (!com.j.joker.utils.RateLimiter.allow("id:chgpwd", request, input.phone(), 20, 8, 60_000L)) {
            return fail("操作过于频繁，请稍后再试");
        }
        return replace(input, false);
    }

    @PostMapping(value = "/phone/resetPassword", consumes = "application/json")
    public Response reset(@RequestBody Phone input, jakarta.servlet.http.HttpServletRequest request) {
        if (input == null) return fail("请核对手机号，新密码须为 8 至 64 字节");
        if (!com.j.joker.utils.RateLimiter.allow("id:rstpwd", request, input.phone(), 20, 8, 60_000L)) {
            return fail("操作过于频繁，请稍后再试");
        }
        return replace(input, true);
    }

    private Response replace(Phone input, boolean reset) {
        String password = input.newPassword();
        if (!validPhone(input.phone()) || password == null || password.isBlank()
                || password.getBytes(StandardCharsets.UTF_8).length < 8
                || password.getBytes(StandardCharsets.UTF_8).length > 64)
            return fail("请核对手机号，新密码须为 8 至 64 字节");
        String encodedNewPassword = PhonePasswords.encode(password);
        return tx.execute(s -> {
            Long uid = identities.lockPhone(input.phone());
            if (uid == null) return fail("手机号或验证信息无效");
            if (reset) {
                String digest = identities.lockActiveCode(uid);
                if (digest == null || input.code() == null || !input.code().matches("[0-9]{6}"))
                    return fail("验证码无效或已过期");
                if (!HASH.matches(input.code(), digest)) {
                    identities.failedAttempt(uid);
                    return fail("验证码无效或已过期");
                }
            } else if (!PhonePasswords.matches(input.oldPassword(), identities.password(uid))) {
                return fail("手机号或验证信息无效");
            }
            identities.changePassword(uid, encodedNewPassword);
            var cache = CacheManager.getCache();
            try {
                cache.del("TOKEN_" + uid);
            } finally {
                CacheManager.releaseCache(cache);
            }
            return ok("密码已更新");
        });
    }

    /** 官方微信移动应用 SDK 登录。 */
    @PostMapping(value = "/wechat/login", consumes = "application/json")
    public Response wechat(@RequestBody(required = false) Wechat input, HttpServletRequest req) {
        if (!RateLimiter.allow("id:wxlogin", req, null, 20, 0, 60_000L)) {
            return fail("操作过于频繁，请稍后再试");
        }
        channels.requireOpen("wechatLogin");
        var cfg = wechatConfig.current();
        if (!cfg.allowsOfficial()) return fail("当前未启用官方微信登录方式");
        if (!cfg.officialReady()) return fail("微信渠道尚未配置");
        if (input == null || input.code() == null || !input.code().matches("[a-zA-Z0-9_-]{4,256}")) return fail("微信授权码无效");
        String open;
        try {
            open = provider.openId(cfg.officialAppId(), cfg.officialAppSecret(), input.code());
            if (open == null || !open.matches("[a-zA-Z0-9_-]{8,128}")) return fail("微信授权未通过");
        } catch (Exception e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            return fail("微信服务暂不可用");
        }
        return finishWechatLogin(cfg.officialAppId(), open, input.device() == null ? 3 : input.device(), null, null);
    }

    private Response finishWechatLogin(String appKey, String openId, int device, String wxNick, String wxAvatar) {
        return tx.execute(s -> {
            channels.requireOpen("wechatLogin");
            // 统一锁顺序：先锁 t_user 再锁 joker_wechat_account，与 bindWechatToPlayer/unbindWechat 对齐，避免 AB-BA 死锁
            Long previewUid = identities.findWechatAccount(appKey, openId);
            if (previewUid != null) {
                users.lockUser(previewUid);
            }
            Long uid = identities.lockWechatAccount(appKey, openId);
            boolean newlyCreated = false;
            if (uid == null) {
                var existing = identities.legacyWechatPlayers(openId);
                if (existing.size() > 1) return fail("此微信账号需要人工核对");
                if (existing.isEmpty()) {
                    uid = players.createWechatPlayer();
                    newlyCreated = true;
                } else {
                    uid = existing.getFirst();
                }
                if (previewUid == null || !uid.equals(previewUid)) {
                    users.lockUser(uid);
                }
                identities.bindWechat(appKey, openId, uid);
            } else if (previewUid == null || !uid.equals(previewUid)) {
                users.lockUser(uid);
            }
            try {
                var user = users.findById(uid);
                if (user == null || !Integer.valueOf(0).equals(user.getDeprecated())) return fail("账号不可用");
                String applyNick = shouldApplyProfileNick(user, newlyCreated, wxNick) ? wxNick : null;
                String applyAvatar = shouldApplyProfileAvatar(user, newlyCreated, wxAvatar) ? wxAvatar : null;
                var session = sessions.finishLogin(user, device, applyNick, null, applyAvatar);
                String username = usernames.findUsernameByUserId(uid);
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("userId", uid);
                data.put("token", session.getToken());
                data.put("nickName", Objects.toString(applyNick != null ? applyNick : user.getNickName(), "微信玩家"));
                data.put("username", username == null ? "" : username);
                data.put("hasUsername", username != null);
                data.put("wechatBound", true);
                if (username == null) {
                    data.put("suggestedUsername", usernames.suggestUsername(uid));
                }
                return ok(data);
            } catch (Exception e) {
                s.setRollbackOnly();
                return fail("账号无法登录");
            }
        });
    }

    private static boolean shouldApplyProfileNick(TUser user, boolean newlyCreated, String wxNick) {
        if (wxNick == null || wxNick.isBlank()) return false;
        String current = user.getNickName() == null ? "" : user.getNickName().trim();
        return newlyCreated || current.isBlank() || "微信玩家".equals(current);
    }

    private static boolean shouldApplyProfileAvatar(TUser user, boolean newlyCreated, String wxAvatar) {
        if (wxAvatar == null || wxAvatar.isBlank()) return false;
        String current = user.getSmallIcon() == null ? "" : user.getSmallIcon().trim();
        return newlyCreated || current.isBlank();
    }

    /** 第三方微信无限回调 API：发起登录授权（返回二维码矩阵、授权链接与轮询凭证）。 */
    @PostMapping(value = "/wechat/relay/start", consumes = "application/json")
    public Response startRelayLogin(@RequestBody(required = false) RelayStartRequest input, jakarta.servlet.http.HttpServletRequest request) {
        if (!com.j.joker.utils.RateLimiter.allow("id:relay", request, null, 20, 0, 60_000L)) {
            return fail("请求过于频繁，请稍后再试");
        }
        channels.requireOpen("wechatLogin");
        int device = input == null || input.device() == null ? 1 : input.device();
        return createRelayFlow("login", null, device);
    }

    private Response createRelayFlow(String purpose, Long bindUid, int device) {
        var cfg = wechatConfig.current();
        if (!cfg.allowsRelay()) return fail("当前未启用第三方微信登录方式");
        if (!cfg.relayReady()) return fail("第三方微信登录尚未配置，请在后台设置回调系统参数");
        String flowId = randomHex(16);
        String state = randomHex(24);
        String pollToken = randomHex(24);
        IdentityProvider.RelayStart started;
        try {
            started = provider.relayStart(cfg.relayApiBase(), cfg.relayClientId(), cfg.relayClientSecret(), state, cfg.relayScope());
        } catch (IdentityProvider.RelayException ex) {
            return fail(ex.getMessage());
        } catch (Exception ex) {
            if (ex instanceof InterruptedException) Thread.currentThread().interrupt();
            return fail("无法连接第三方微信登录服务，请稍后重试");
        }
        tx.executeWithoutResult(s -> {
            identities.pruneExpiredRelayFlows();
            identities.createRelayFlow(
                    flowId, state, sha256(pollToken), purpose, bindUid, device,
                    cfg.relayClientId(), started.verifier(), started.loginUrl(), started.expiresIn());
        });
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("flowId", flowId);
        data.put("pollToken", pollToken);
        data.put("authorizeUrl", started.loginUrl());
        data.put("expiresIn", started.expiresIn());
        putQrMatrix(data, started.loginUrl());
        return ok(data);
    }

    private static void putQrMatrix(Map<String, Object> out, String url) {
        try {
            Map<EncodeHintType, Object> hints = Map.of(
                    EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M,
                    EncodeHintType.CHARACTER_SET, "UTF-8",
                    EncodeHintType.MARGIN, 0);
            BitMatrix matrix = new QRCodeWriter().encode(url, BarcodeFormat.QR_CODE, 0, 0, hints);
            int size = matrix.getWidth();
            StringBuilder bits = new StringBuilder(size * size);
            for (int y = 0; y < size; y++) {
                for (int x = 0; x < size; x++) {
                    bits.append(matrix.get(x, y) ? '1' : '0');
                }
            }
            out.put("qrSize", size);
            out.put("qrBits", bits.toString());
        } catch (Exception ignored) {
            // 极端情况下客户端仍可通过复制链接或浏览器打开完成授权。
        }
    }

    /** 第三方微信无限回调系统授权回调页（在微信浏览器内打开）。 */
    @GetMapping(value = "/wechat/relay/callback", produces = "text/html; charset=UTF-8")
    public ResponseEntity<String> relayCallback(
            @RequestParam(name = "state", required = false) String state,
            @RequestParam(name = "ticket", required = false) String ticket,
            @RequestParam(name = "error", required = false) String error,
            HttpServletRequest req,
            HttpServletResponse res) {
        res.setHeader("Cache-Control", "no-store");
        res.setHeader("Referrer-Policy", "no-referrer");
        res.setHeader("X-Frame-Options", "DENY");
        if (!RateLimiter.allow("id:relaycb", req, state, 60, 10, 60_000L)) {
            return htmlPage(false, "请求过于频繁", "微信授权回调频率过高，请稍后重试。");
        }
        if (state == null || !state.matches("[A-Za-z0-9_-]{16,128}")) {
            return htmlPage(false, "授权链接无效", "未识别本次登录请求，请返回强运客户端重新发起微信授权。");
        }
        PlayerIdentityStore.RelayFlow flow = tx.execute(s -> {
            var pending = identities.lockPendingRelayByState(state);
            if (pending == null) return null;
            if (error != null && !error.isBlank()) {
                String msg = "access_denied".equals(error) ? "已取消微信授权"
                        : "insufficient_scope".equals(error) ? "当前域名未开通昵称和头像权限" : "微信授权未完成";
                identities.markRelayFailed(pending.flowId(), msg);
                return new PlayerIdentityStore.RelayFlow(
                        pending.flowId(), pending.state(), pending.pollTokenHash(), pending.purpose(),
                        pending.bindUid(), pending.device(), pending.clientId(), pending.verifier(),
                        pending.authorizeUrl(), "failed", null, null, null, msg, false);
            }
            if (ticket == null || !ticket.matches("[A-Za-z0-9_-]{16,256}")) {
                identities.markRelayFailed(pending.flowId(), "微信回调缺少有效票据");
                return new PlayerIdentityStore.RelayFlow(
                        pending.flowId(), pending.state(), pending.pollTokenHash(), pending.purpose(),
                        pending.bindUid(), pending.device(), pending.clientId(), pending.verifier(),
                        pending.authorizeUrl(), "failed", null, null, null, "微信回调缺少有效票据", false);
            }
            identities.markRelayExchanging(pending.flowId());
            return pending;
        });
        if (flow == null) {
            return htmlPage(false, "授权已过期", "本次微信授权已失效或已处理，请返回强运客户端刷新重试。");
        }
        if ("failed".equals(flow.status())) {
            return htmlPage(false, "授权未完成", flow.errorMessage());
        }
        var cfg = wechatConfig.current();
        if (!cfg.relayReady() || !cfg.relayClientId().equals(flow.clientId())) {
            tx.executeWithoutResult(s -> identities.markRelayFailed(flow.flowId(), "后台第三方微信配置已变更，请重新发起"));
            return htmlPage(false, "配置已变更", "后台微信登录配置已更新，请返回强运客户端重新发起。");
        }
        IdentityProvider.RelayUser wxUser;
        try {
            wxUser = provider.relayExchange(cfg.relayApiBase(), cfg.relayClientId(), cfg.relayClientSecret(), ticket, flow.verifier());
        } catch (IdentityProvider.RelayException ex) {
            tx.executeWithoutResult(s -> identities.markRelayFailed(flow.flowId(), ex.getMessage()));
            return htmlPage(false, "授权兑换失败", ex.getMessage());
        } catch (Exception ex) {
            if (ex instanceof InterruptedException) Thread.currentThread().interrupt();
            tx.executeWithoutResult(s -> identities.markRelayFailed(flow.flowId(), "微信身份兑换失败，请重试"));
            return htmlPage(false, "授权服务暂不可用", "未能连接第三方微信登录服务，请返回客户端重试。");
        }

        if ("bind".equals(flow.purpose()) && flow.bindUid() != null) {
            String bindError = bindWechatToPlayer(flow.bindUid(), "relay:" + flow.clientId(), wxUser.sub(), wxUser.nickname(), wxUser.avatar());
            if (bindError != null) {
                tx.executeWithoutResult(s -> identities.markRelayFailed(flow.flowId(), bindError));
                return htmlPage(false, "微信绑定未完成", bindError);
            }
            tx.executeWithoutResult(s -> identities.markRelayAuthorized(flow.flowId(), wxUser.sub(), wxUser.nickname(), wxUser.avatar()));
            return htmlPage(true, "微信绑定成功", "你的微信账号已与强运账号完成绑定，请切回强运客户端继续游戏。");
        }

        tx.executeWithoutResult(s -> identities.markRelayAuthorized(flow.flowId(), wxUser.sub(), wxUser.nickname(), wxUser.avatar()));
        return htmlPage(true, "微信授权成功", "已完成微信身份验证，请切回强运客户端，大厅将自动进入。");
    }

    /** 第三方微信登录结果轮询（未登录状态，按 flowId + pollToken 一次性领取会话）。 */
    @PostMapping(value = "/wechat/relay/poll", consumes = "application/json")
    public Response pollRelayLogin(@RequestBody(required = false) RelayPoll input, HttpServletRequest req) {
        if (input == null || input.flowId() == null || input.pollToken() == null
                || !input.flowId().matches("[0-9a-f]{32}")) {
            return fail("授权会话参数无效");
        }
        if (!RateLimiter.allow("id:relaypoll", req, input.flowId(), 120, 60, 60_000L)) {
            return fail("轮询过于频繁，请稍候");
        }
        byte[] presentedHash = sha256(input.pollToken());
        PlayerIdentityStore.RelayFlow ready = tx.execute(s -> {
            var flow = identities.lockRelayById(input.flowId());
            if (flow == null || !"login".equals(flow.purpose())
                    || !MessageDigest.isEqual(flow.pollTokenHash(), presentedHash)) {
                return null;
            }
            if ("authorized".equals(flow.status()) && !flow.expired()) {
                identities.markRelayCompleted(flow.flowId());
            }
            return flow;
        });
        if (ready == null) return fail("授权会话无效，请重新发起");
        if ("pending".equals(ready.status()) || "exchanging".equals(ready.status())) {
            if (ready.expired()) {
                return ok(Map.of("status", "expired", "error", "授权二维码已过期，请刷新重试"));
            }
            return ok(Map.of("status", "pending"));
        }
        if ("failed".equals(ready.status())) {
            return ok(Map.of("status", "failed", "error", Objects.toString(ready.errorMessage(), "微信授权未完成")));
        }
        if ("completed".equals(ready.status())) {
            return ok(Map.of("status", "expired", "error", "本次授权已完成，请勿重复使用"));
        }
        if (ready.expired()) {
            return ok(Map.of("status", "expired", "error", "授权结果已超时，请重新发起"));
        }
        Response loginReply = finishWechatLogin(
                "relay:" + ready.clientId(), ready.resultSub(), ready.device(),
                ready.resultNickname(), ready.resultAvatar());
        if (!"0".equals(loginReply.getReturnCode())) {
            return ok(Map.of("status", "failed", "error", Objects.toString(loginReply.getError(), "微信登录未完成")));
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> loginData = new LinkedHashMap<>((Map<String, Object>) loginReply.getData());
        loginData.put("status", "completed");
        return ok(loginData);
    }

    /** 可选二维码 PNG 端点，供网页或扫码器直接展示。 */
    @GetMapping(value = "/wechat/relay/qr/{flowId}", produces = MediaType.IMAGE_PNG_VALUE)
    public ResponseEntity<byte[]> relayQrImage(@PathVariable String flowId, @RequestParam("pollToken") String pollToken,
                                               HttpServletRequest req) {
        if (!flowId.matches("[0-9a-f]{32}") || pollToken == null || pollToken.isBlank()) {
            return ResponseEntity.badRequest().build();
        }
        if (!RateLimiter.allow("id:relayqr", req, flowId, 60, 20, 60_000L)) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).build();
        }
        var flow = identities.findRelayById(flowId);
        if (flow == null || flow.expired() || !MessageDigest.isEqual(flow.pollTokenHash(), sha256(pollToken))) {
            return ResponseEntity.notFound().build();
        }
        try {
            Map<EncodeHintType, Object> hints = Map.of(
                    EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M,
                    EncodeHintType.CHARACTER_SET, "UTF-8",
                    EncodeHintType.MARGIN, 2);
            BitMatrix bm = new QRCodeWriter().encode(flow.authorizeUrl(), BarcodeFormat.QR_CODE, 320, 320, hints);
            BufferedImage image = new BufferedImage(320, 320, BufferedImage.TYPE_INT_RGB);
            for (int x = 0; x < 320; x++) {
                for (int y = 0; y < 320; y++) {
                    image.setRGB(x, y, bm.get(x, y) ? 0xFF17232D : 0xFFFAF5E8);
                }
            }
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            ImageIO.write(image, "png", bytes);
            return ResponseEntity.ok()
                    .header("Cache-Control", "no-store")
                    .contentType(MediaType.IMAGE_PNG)
                    .body(bytes.toByteArray());
        } catch (Exception ex) {
            return ResponseEntity.internalServerError().build();
        }
    }

    // ==================== 已登录玩家账号互通接口 ====================

    @PlayerSessionRequired
    @RequestMapping(value = "/account/status", method = {RequestMethod.GET, RequestMethod.POST})
    public Response accountStatus(@RequestParam("XYUid") long uid) {
        TUser user = users.findById(uid);
        if (user == null || !Integer.valueOf(0).equals(user.getDeprecated())) {
            return fail("账号不可用");
        }
        String username = usernames.findUsernameByUserId(uid);
        boolean wechatBound = identities.hasWechatBinding(uid);
        Map<String, Object> channelFlags = channels.publicStatus();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("uid", uid);
        data.put("nickName", Objects.toString(user.getNickName(), "玩家" + uid));
        data.put("username", username == null ? "" : username);
        data.put("hasUsername", username != null);
        if (username == null) {
            data.put("suggestedUsername", usernames.suggestUsername(uid));
        }
        data.put("wechatBound", wechatBound);
        data.put("wechatLogin", channelFlags.get("wechatLogin"));
        data.put("wechatMode", channelFlags.get("wechatMode"));
        data.put("wechatOfficial", channelFlags.get("wechatOfficial"));
        data.put("wechatRelay", channelFlags.get("wechatRelay"));
        data.put("wechatOfficialReady", channelFlags.get("wechatOfficialReady"));
        data.put("wechatRelayReady", channelFlags.get("wechatRelayReady"));
        return ok(data);
    }

    /** 为尚未配置用户名的已登录玩家初始化或自定义用户名与登录密码。 */
    @PlayerSessionRequired
    @PostMapping(value = "/account/setupUsername", consumes = "application/json")
    public Response setupUsername(
            @RequestParam("XYUid") long uid,
            @RequestBody(required = false) SetupUsername input) {
        String name = input == null ? null : input.username();
        String password = input == null ? null : input.password();
        boolean auto = input != null && Boolean.TRUE.equals(input.autoGenerate());
        try {
            var result = tx.execute(s -> usernames.setupForExistingPlayer(uid, name, password, auto));
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("username", result.username());
            data.put("hasUsername", true);
            data.put("recoveryCode", result.recoveryCode());
            if (result.initialPassword() != null) {
                data.put("initialPassword", result.initialPassword());
            }
            return ok(data);
        } catch (InfServerException ex) {
            return fail(ex.getErrorMsg());
        }
    }

    /** 已登录用户名/手机号账号通过官方微信 SDK 绑定微信。 */
    @PlayerSessionRequired
    @PostMapping(value = "/account/bindWechat", consumes = "application/json")
    public Response bindOfficialWechat(
            @RequestParam("XYUid") long uid,
            @RequestBody Wechat input) {
        channels.requireOpen("wechatLogin");
        var cfg = wechatConfig.current();
        if (!cfg.allowsOfficial()) return fail("当前未启用官方微信绑定方式");
        if (!cfg.officialReady()) return fail("微信渠道尚未配置");
        if (input == null || input.code() == null || !input.code().matches("[a-zA-Z0-9_-]{4,256}")) {
            return fail("微信授权码无效");
        }
        String open;
        try {
            open = provider.openId(cfg.officialAppId(), cfg.officialAppSecret(), input.code());
            if (open == null || !open.matches("[a-zA-Z0-9_-]{8,128}")) return fail("微信授权未通过");
        } catch (Exception e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            return fail("微信服务暂不可用");
        }
        String error = bindWechatToPlayer(uid, cfg.officialAppId(), open, null, null);
        if (error != null) return fail(error);
        return ok(Map.of("wechatBound", true));
    }

    /** 已登录账号通过第三方微信无限回调 API 发起绑定。 */
    @PlayerSessionRequired
    @PostMapping(value = "/account/wechat/relay/start")
    public Response startRelayBind(@RequestParam("XYUid") long uid) {
        channels.requireOpen("wechatLogin");
        if (identities.hasWechatBinding(uid)) {
            return fail("当前账号已绑定微信");
        }
        return createRelayFlow("bind", uid, 1);
    }

    /** 已登录账号轮询第三方微信绑定状态。 */
    @PlayerSessionRequired
    @PostMapping(value = "/account/wechat/relay/poll", consumes = "application/json")
    public Response pollRelayBind(
            @RequestParam("XYUid") long uid,
            @RequestBody RelayPoll input) {
        if (input == null || input.flowId() == null || input.pollToken() == null
                || !input.flowId().matches("[0-9a-f]{32}")) {
            return fail("绑定会话参数无效");
        }
        byte[] presentedHash = sha256(input.pollToken());
        PlayerIdentityStore.RelayFlow flow = tx.execute(s -> {
            var current = identities.lockRelayById(input.flowId());
            if (current == null || !"bind".equals(current.purpose())
                    || !Objects.equals(current.bindUid(), uid)
                    || !MessageDigest.isEqual(current.pollTokenHash(), presentedHash)) {
                return null;
            }
            if ("authorized".equals(current.status())) {
                identities.markRelayCompleted(current.flowId());
            }
            return current;
        });
        if (flow == null) return fail("绑定会话无效，请重新发起");
        if ("pending".equals(flow.status()) || "exchanging".equals(flow.status())) {
            if (flow.expired()) {
                return ok(Map.of("status", "expired", "error", "授权二维码已过期，请刷新重试"));
            }
            return ok(Map.of("status", "pending"));
        }
        if ("failed".equals(flow.status())) {
            return ok(Map.of("status", "failed", "error", Objects.toString(flow.errorMessage(), "微信绑定未完成")));
        }
        if ("authorized".equals(flow.status()) || "completed".equals(flow.status())) {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("status", "completed");
            data.put("wechatBound", true);
            TUser current = users.findById(uid);
            String persistedNick = current != null && current.getNickName() != null && !current.getNickName().isBlank()
                    ? current.getNickName() : flow.resultNickname();
            String persistedAvatar = current != null && current.getSmallIcon() != null && !current.getSmallIcon().isBlank()
                    ? current.getSmallIcon() : flow.resultAvatar();
            if (persistedNick != null && !persistedNick.isBlank()) {
                data.put("nickName", persistedNick);
            }
            if (persistedAvatar != null && !persistedAvatar.isBlank()) {
                data.put("avatar", persistedAvatar);
            }
            return ok(data);
        }
        return ok(Map.of("status", "expired", "error", "授权已失效，请重新发起"));
    }

    private String bindWechatToPlayer(long uid, String appKey, String openId, String wxNick, String wxAvatar) {
        return tx.execute(s -> {
            channels.requireOpen("wechatLogin");
            users.lockUser(uid);
            TUser user = users.findById(uid);
            if (user == null || !Integer.valueOf(0).equals(user.getDeprecated())) {
                return "当前账号不可用";
            }
            if (identities.hasWechatBindingForUpdate(uid)) {
                return "当前账号已绑定微信，无需重复绑定";
            }
            Long boundUid = identities.lockWechatAccount(appKey, openId);
            if (boundUid != null) {
                return boundUid == uid ? null : "该微信已绑定其他游戏账号";
            }
            var legacy = identities.legacyWechatPlayers(openId);
            if (legacy.stream().anyMatch(other -> other != uid)) {
                return "该微信已绑定其他游戏账号";
            }
            identities.bindWechat(appKey, openId, uid);
            boolean applyNick = wxNick != null && !wxNick.isBlank()
                    && (user.getNickName() == null || user.getNickName().isBlank() || "微信玩家".equals(user.getNickName().trim()));
            boolean applyAvatar = wxAvatar != null && !wxAvatar.isBlank()
                    && (user.getSmallIcon() == null || user.getSmallIcon().isBlank());
            if (applyNick || applyAvatar) {
                TUser update = new TUser();
                update.setUserid(uid);
                if (applyNick) update.setNickName(wxNick.trim());
                if (applyAvatar) update.setSmallIcon(wxAvatar.trim());
                users.updateSelective(update);
                var cache = CacheManager.getCache();
                try {
                    String key = com.j.joker.constants.Constants.PLAYER_ + uid;
                    if (cache.exist(key)) {
                        if (applyNick) cache.hset(key, "nickName", wxNick.trim());
                        if (applyAvatar) cache.hset(key, "photoUrl", wxAvatar.trim());
                    }
                } finally {
                    CacheManager.releaseCache(cache);
                }
            }
            return null;
        });
    }

    private static ResponseEntity<String> htmlPage(boolean success, String title, String detail) {
        String badge = success ? "已完成" : "未完成";
        String badgeBg = success ? "#245B43" : "#903E31";
        String safeTitle = escapeHtml(title);
        String safeDetail = escapeHtml(detail);
        String html = """
                <!doctype html><html lang="zh-CN"><head><meta charset="utf-8">
                <meta name="viewport" content="width=device-width,initial-scale=1">
                <title>%s - 强运</title>
                <style>
                *{box-sizing:border-box}body{margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;
                background:#17232D;color:#F2E8D4;font-family:-apple-system,BlinkMacSystemFont,"PingFang SC","Microsoft YaHei",sans-serif;padding:24px}
                .card{width:100%%;max-width:420px;background:#F2E8D4;color:#17232D;border:2px solid #A18B66;border-radius:10px;
                padding:28px 24px;box-shadow:0 18px 48px rgba(0,0,0,.45);text-align:center}
                .badge{display:inline-block;padding:4px 14px;border-radius:999px;background:%s;color:#F2E8D4;font-size:13px;letter-spacing:1px}
                h1{margin:16px 0 10px;font-size:24px;font-weight:700}
                p{margin:0 0 22px;font-size:15px;line-height:1.65;color:#555950}
                .btn{display:block;width:100%%;padding:13px 16px;background:#903E31;color:#F2E8D4;text-decoration:none;
                border-radius:6px;font-size:16px;font-weight:600;border:1px solid #DABA83}
                .hint{margin-top:14px;font-size:13px;color:#7A7A70}
                </style></head><body><main class="card">
                <span class="badge">%s</span><h1>%s</h1><p>%s</p>
                <a class="btn" href="qiangyun://wechat-auth-done">返回强运客户端</a>
                <div class="hint">如微信内未自动跳转，请直接切回强运 App 即可生效。</div>
                </main></body></html>
                """.formatted(safeTitle, badgeBg, badge, safeTitle, safeDetail);
        return ResponseEntity.ok()
                .header("Cache-Control", "no-store")
                .header("Referrer-Policy", "no-referrer")
                .header("X-Frame-Options", "DENY")
                .contentType(MediaType.parseMediaType("text/html; charset=UTF-8"))
                .body(html);
    }

    private static String escapeHtml(String text) {
        if (text == null) return "";
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }
}
