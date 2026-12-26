package com.j.joker.service.common;

import com.j.joker.cache.CacheManager;
import com.j.joker.constants.Constants;
import com.j.joker.mapper.TUserMapper;
import com.j.joker.mapper.UsernameCredentialMapper;
import com.j.joker.model.TUser;
import com.j.joker.service.player.PlayerService;
import com.j.joker.utils.InfServerException;
import com.j.joker.vo.response.user.LoginVo;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.Locale;
import org.apache.commons.codec.digest.DigestUtils;
import java.util.regex.Pattern;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;
import org.springframework.stereotype.Service;

@Service
@org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
public class UsernameService {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final char[] INIT_PASSWORD_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghjkmnpqrstuvwxyz23456789".toCharArray();
    public record Login(LoginVo session, String recoveryCode) {}
    public record SetupResult(String username, String initialPassword, String recoveryCode) {}

    private static final Pattern NAME = Pattern.compile("[A-Za-z][A-Za-z0-9_]{2,19}");
    private final Pbkdf2PasswordEncoder passwords = Pbkdf2PasswordEncoder.defaultsForSpringSecurity_v5_8();
    private final String dummyHash = passwords.encode("unused-timing-placeholder");
    private final UsernameCredentialMapper credentials;
    private final TUserMapper users;
    private final PlayerService players;
    private final UserService sessions;

    public UsernameService(UsernameCredentialMapper credentials, TUserMapper users, PlayerService players, UserService sessions) {
        this.credentials = credentials;
        this.users = users;
        this.players = players;
        this.sessions = sessions;
    }

    public String register(String username, String password, boolean enroll) {
        String name = validate(username, password);
        if (credentials.countByName(name) != 0) {
            throw failure("用户名已被使用");
        }
        String hash = passwords.encode(password);
        String code = enroll ? newCode() : null;
        long id = players.createUsernamePlayer(name);
        try {
            credentials.insert(name, id, hash, code == null ? null : digest(code));
        } catch (DuplicateKeyException e) {
            throw failure("用户名已被使用");
        }
        return code;
    }

    public Login login(String username, String password, int device, boolean enroll) throws Exception {
        String name = validate(username, password);
        // 先无锁读取并完成 PBKDF2 校验，再加行锁完成会话落盘，避免高开销哈希阻塞行锁
        var preview = credentials.find(name);
        boolean matches = passwords.matches(password, preview == null ? dummyHash : preview.passwordHash());
        if (!matches || preview == null) {
            throw failure("用户名或密码错误");
        }
        // 统一锁顺序：先锁 t_user 再锁 t_username_credential，与 setupForExistingPlayer/resetByOperator 对齐，避免 AB-BA 死锁
        users.lockUser(preview.userId());
        var credential = credentials.lock(name);
        if (credential == null
                || credential.userId() != preview.userId()
                || !java.util.Objects.equals(credential.passwordHash(), preview.passwordHash())) {
            throw failure("用户名或密码错误");
        }
        TUser user = users.findById(credential.userId());
        if (user == null || !Constants.USER_NOT_DEPRECATED.equals(user.getDeprecated())) {
            throw failure("用户名或密码错误");
        }
        var session = sessions.finishLogin(user, device, null, null, null);
        String code = null;
        if (enroll && credential.recoveryHash() == null) {
            code = newCode();
            credentials.enroll(credential.userId(),digest(code));
        }
        return new Login(session,code);
    }

    public String change(String username, String oldPassword, String newPassword) {
        String name = validate(username,newPassword);
        validate(name,oldPassword);
        var preview = credentials.find(name);
        boolean matches = passwords.matches(oldPassword, preview == null ? dummyHash : preview.passwordHash());
        if (!matches || preview == null) throw failure("用户名或原密码错误");
        if (oldPassword.equals(newPassword)) throw failure("新密码须与原密码不同");
        String encodedNew = passwords.encode(newPassword);
        var credential = credentials.lock(name);
        if (credential == null || !java.util.Objects.equals(credential.passwordHash(), preview.passwordHash())) {
            throw failure("用户名或原密码错误");
        }
        return replaceEncoded(credential, encodedNew);
    }

    public String reset(String username, String code, String newPassword) {
        String name = validate(username,newPassword);
        String compact = code == null || code.length()>80 ? "" : code.replace("-","").replace(" ","").toUpperCase(Locale.ROOT);
        if (!compact.matches("[0-9A-F]{32}")) throw failure("用户名或恢复码无效");
        String encodedNew = passwords.encode(newPassword);
        var credential = credentials.lock(name);
        if (credential == null || credential.recoveryHash() == null ||
                !MessageDigest.isEqual(credential.recoveryHash(),digest(compact))) throw failure("用户名或恢复码无效");
        return replaceEncoded(credential, encodedNew);
    }

    private String replace(UsernameCredentialMapper.Credential credential, String password) {
        return replaceEncoded(credential, passwords.encode(password));
    }

    private String replaceEncoded(UsernameCredentialMapper.Credential credential, String encodedPassword) {
        String code = newCode();
        credentials.replace(credential.userId(), encodedPassword, digest(code));
        // 登录和两种改密操作均持有本账号的行锁。撤销失败时服务事务回滚，可以用原凭据重试。
        var cache = CacheManager.getCache();
        try { cache.del("TOKEN_" + credential.userId()); }
        finally { CacheManager.releaseCache(cache); }
        return code;
    }

    public String findUsernameByUserId(long userId) {
        return credentials.findUsernameByUserId(userId);
    }

    public String suggestUsername(long userId) {
        String base = "qy" + userId;
        if (base.length() > 16) base = base.substring(0, 16);
        if (NAME.matcher(base).matches() && credentials.countByName(base) == 0) {
            return base;
        }
        for (int attempt = 0; attempt < 24; attempt++) {
            String suffix = String.format(Locale.ROOT, "%04d", RANDOM.nextInt(10000));
            String candidate = base.substring(0, Math.min(base.length(), 15)) + "_" + suffix;
            if (NAME.matcher(candidate).matches() && credentials.countByName(candidate) == 0) {
                return candidate;
            }
        }
        byte[] fallbackEntropy = new byte[5];
        RANDOM.nextBytes(fallbackEntropy);
        return "qy" + HexFormat.of().formatHex(fallbackEntropy);
    }

    public SetupResult setupForExistingPlayer(long userId, String requestedUsername, String requestedPassword, boolean autoGenerate) {
        users.lockUser(userId);
        TUser user = users.findById(userId);
        if (user == null || !Constants.USER_NOT_DEPRECATED.equals(user.getDeprecated())) {
            throw failure("账号不可用");
        }
        if (credentials.lockByUserId(userId) != null) {
            throw failure("该账号已设置用户名");
        }
        String name;
        if (autoGenerate && (requestedUsername == null || requestedUsername.isBlank())) {
            name = suggestUsername(userId).toLowerCase(Locale.ROOT);
        } else {
            if (requestedUsername == null || !NAME.matcher(requestedUsername.trim()).matches()) {
                throw failure("用户名须为3至20位，以英文字母开头，可含字母、数字和下划线");
            }
            name = requestedUsername.trim().toLowerCase(Locale.ROOT);
            if (credentials.countByName(name) != 0) {
                throw failure("用户名已被使用");
            }
        }
        String password;
        String initialPassword = null;
        if (autoGenerate && (requestedPassword == null || requestedPassword.isBlank())) {
            password = randomInitialPassword();
            initialPassword = password;
        } else {
            validate(name, requestedPassword);
            password = requestedPassword;
        }
        String code = newCode();
        String hash = passwords.encode(password);
        try {
            credentials.insert(name, userId, hash, digest(code));
        } catch (DuplicateKeyException e) {
            throw failure("用户名已被使用");
        }
        String currentNick = user.getNickName() == null ? "" : user.getNickName().trim();
        if (currentNick.isBlank() || "微信玩家".equals(currentNick)) {
            TUser update = new TUser();
            update.setUserid(userId);
            update.setNickName(name);
            users.updateSelective(update);
            var cache = CacheManager.getCache();
            try {
                if (cache.exist(Constants.PLAYER_ + userId)) {
                    cache.hset(Constants.PLAYER_ + userId, "nickName", name);
                }
            } finally {
                CacheManager.releaseCache(cache);
            }
        }
        return new SetupResult(name, initialPassword, code);
    }

    /**
     * 运营客服申诉重置玩家登录密码与一次性恢复码：
     * 若玩家尚未初始化用户名则自动补齐用户名与密码；若已有用户名则重置密码、换发恢复码并踢下线旧会话。
     */
    public SetupResult resetByOperator(long userId, String requestedPassword) {
        users.lockUser(userId);
        TUser user = users.findById(userId);
        if (user == null || !Constants.USER_NOT_DEPRECATED.equals(user.getDeprecated())) {
            throw failure("账号不可用");
        }
        var credential = credentials.lockByUserId(userId);
        if (credential == null) {
            return setupForExistingPlayer(userId, null, requestedPassword, true);
        }
        String name = credentials.findUsernameByUserId(userId);
        if (name == null || name.isBlank()) {
            throw failure("账号凭据异常，请联系技术核查");
        }
        String password;
        String initialPassword = null;
        if (requestedPassword == null || requestedPassword.isBlank()) {
            password = randomInitialPassword();
            initialPassword = password;
        } else {
            validate(name, requestedPassword);
            password = requestedPassword;
        }
        String recoveryCode = replace(credential, password);
        return new SetupResult(name, initialPassword, recoveryCode);
    }

    private static String randomInitialPassword() {
        StringBuilder sb = new StringBuilder(10);
        for (int i = 0; i < 10; i++) {
            sb.append(INIT_PASSWORD_CHARS[RANDOM.nextInt(INIT_PASSWORD_CHARS.length)]);
        }
        return sb.toString();
    }

    private static String newCode() {
        byte[] entropy = new byte[16];
        RANDOM.nextBytes(entropy);
        return HexFormat.of().withUpperCase().formatHex(entropy);
    }

    private static byte[] digest(String code) {
        return DigestUtils.sha256(code.getBytes(StandardCharsets.US_ASCII));
    }

    private String validate(String username, String password) {
        if (username == null || !NAME.matcher(username).matches()) {
            throw failure("用户名须为3至20位，以英文字母开头，可含字母、数字和下划线");
        }
        int bytes = password == null ? 0 : password.getBytes(StandardCharsets.UTF_8).length;
        if (bytes < 8 || bytes > 64 || password.isBlank()) {
            throw failure("密码长度须为8至64字节");
        }
        return username.toLowerCase(Locale.ROOT);
    }

    private static InfServerException failure(String message) {
        return new InfServerException(Constants.RETURN_CODE_FAIL, message);
    }
}
