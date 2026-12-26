package com.j.joker.operations;

import com.j.joker.datasource.FlexStore;
import com.mybatisflex.core.row.Row;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import static com.j.joker.datasource.FlexStore.field;
import static com.j.joker.datasource.FlexStore.select;

/** 微信登录模式与双渠道凭据配置（官方移动应用 SDK + 第三方无限回调登录 API）。 */
@Service
public class WechatConfigStore {
    public static final String TABLE = "joker_wechat_config";
    public static final String RELAY_CALLBACK_PATH = "/hbiInterface/playerUser/wechat/relay/callback";
    public static final Set<String> MODES = Set.of("official", "relay", "both");
    public static final Set<String> SCOPES = Set.of("login", "profile");

    private final FlexStore db;
    private final Environment env;

    public WechatConfigStore(FlexStore db, Environment env) {
        this.db = db;
        this.env = env;
    }

    public record Snapshot(
            String mode,
            String dbOfficialAppId,
            String dbOfficialAppSecret,
            String officialAppId,
            String officialAppSecret,
            boolean envOfficialReady,
            String relayApiBase,
            String relayClientId,
            String relayClientSecret,
            String relayScope) {
        public boolean allowsOfficial() {
            return "official".equals(mode) || "both".equals(mode);
        }

        public boolean allowsRelay() {
            return "relay".equals(mode) || "both".equals(mode);
        }

        public boolean officialReady() {
            return !officialAppId.isBlank() && !officialAppSecret.isBlank();
        }

        public boolean relayReady() {
            return !relayApiBase.isBlank() && !relayClientId.isBlank() && !relayClientSecret.isBlank();
        }
    }

    public record UpdateRequest(
            String mode,
            String officialAppId,
            String officialAppSecret,
            Boolean clearOfficialSecret,
            String relayApiBase,
            String relayClientId,
            String relayClientSecret,
            Boolean clearRelaySecret,
            String relayScope) {}

    public Snapshot current() {
        var rows = db.rows(select(TABLE,
                "mode", "official_app_id", "official_app_secret",
                "relay_api_base", "relay_client_id", "relay_client_secret", "relay_scope")
                .where(field("id").eq(1)));
        String envApp = safe(env.getProperty("weixin.AppId", ""));
        String envSecret = safe(env.getProperty("weixin.appsecret", ""));
        boolean envReady = !envApp.isBlank() && !envSecret.isBlank();
        if (rows.isEmpty()) {
            return new Snapshot("official", "", "", envApp, envSecret, envReady, "", "", "", "profile");
        }
        var row = rows.getFirst();
        String mode = normalizeMode(row.getString("mode"));
        String dbApp = safe(row.getString("official_app_id"));
        String dbSecret = safe(row.getString("official_app_secret"));
        boolean useEnvPair = dbApp.isBlank() && dbSecret.isBlank();
        String effApp = useEnvPair ? envApp : dbApp;
        String effSecret = useEnvPair ? envSecret : dbSecret;
        String apiBase = safe(row.getString("relay_api_base"));
        String clientId = safe(row.getString("relay_client_id"));
        String clientSecret = safe(row.getString("relay_client_secret"));
        String scope = normalizeScope(row.getString("relay_scope"));
        return new Snapshot(mode, dbApp, dbSecret, effApp, effSecret, envReady, apiBase, clientId, clientSecret, scope);
    }

    public Map<String, Object> adminView() {
        Snapshot s = current();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("mode", s.mode());
        out.put("officialAppId", s.dbOfficialAppId());
        out.put("officialSecretConfigured", !s.dbOfficialAppSecret().isBlank());
        out.put("envOfficialConfigured", s.envOfficialReady());
        out.put("officialReady", s.officialReady());
        out.put("relayApiBase", s.relayApiBase());
        out.put("relayClientId", s.relayClientId());
        out.put("relaySecretConfigured", !s.relayClientSecret().isBlank());
        out.put("relayReady", s.relayReady());
        out.put("relayScope", s.relayScope());
        out.put("callbackPath", RELAY_CALLBACK_PATH);
        return out;
    }

    @org.springframework.transaction.annotation.Transactional
    public Snapshot save(UpdateRequest input) {
        if (input == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "缺少微信配置参数");
        String mode = input.mode() == null ? "official" : input.mode().trim();
        if (!MODES.contains(mode)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "微信登录方式无效，请选官方、第三方或双模式");
        }
        String scope = input.relayScope() == null || input.relayScope().isBlank() ? "profile" : input.relayScope().trim();
        if (!SCOPES.contains(scope)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "第三方授权范围仅支持 login 或 profile");
        }
        String officialAppId = cleanField(input.officialAppId(), 64, "官方微信 AppID 格式无效");
        if (!officialAppId.isBlank() && !officialAppId.matches("[A-Za-z0-9_-]{4,64}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "官方微信 AppID 仅支持字母、数字、横线或下划线");
        }
        boolean allowLocalRelay = "true".equalsIgnoreCase(env.getProperty("JOKER_OPS_ALLOW_LOCAL_RELAY", "false"));
        String relayApiBase = normalizeApiBase(input.relayApiBase(), allowLocalRelay);
        String relayClientId = cleanField(input.relayClientId(), 128, "第三方 Client ID 过长");
        if (!relayClientId.isBlank() && !relayClientId.matches("[A-Za-z0-9_-]{4,128}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "第三方 Client ID 格式无效");
        }

        var lockedRows = db.rows(select(TABLE, "id").where(field("id").eq(1)).forUpdate());
        Snapshot existing = current();
        String nextOfficialSecret = resolveSecret(
                input.officialAppSecret(), Boolean.TRUE.equals(input.clearOfficialSecret()),
                existing.dbOfficialAppSecret(), 128, "官方 AppSecret 过长");
        String nextRelaySecret = resolveSecret(
                input.relayClientSecret(), Boolean.TRUE.equals(input.clearRelaySecret()),
                existing.relayClientSecret(), 256, "第三方 Client Secret 过长");

        Row update = Row.of("mode", mode)
                .set("official_app_id", officialAppId)
                .set("official_app_secret", nextOfficialSecret)
                .set("relay_api_base", relayApiBase)
                .set("relay_client_id", relayClientId)
                .set("relay_client_secret", nextRelaySecret)
                .set("relay_scope", scope);
        if (lockedRows.isEmpty()) {
            db.insert(TABLE, update.set("id", 1));
        } else {
            db.update(TABLE, update, field("id").eq(1));
        }
        return current();
    }

    private static String resolveSecret(String raw, boolean clear, String currentValue, int limit, String error) {
        String value = cleanField(raw, limit, error);
        if (clear && !value.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "不能同时填写新密钥并勾选清空密钥");
        }
        if (clear) return "";
        return value.isBlank() ? currentValue : value;
    }

    private static String cleanField(String raw, int limit, String error) {
        String value = raw == null ? "" : raw.trim();
        if (value.length() > limit || value.chars().anyMatch(Character::isISOControl)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, error);
        }
        return value;
    }

    public static String normalizeApiBase(String raw) {
        return normalizeApiBase(raw, false);
    }

    public static String normalizeApiBase(String raw, boolean allowLocalHttp) {
        String value = raw == null ? "" : raw.trim();
        if (value.isBlank()) return "";
        if (value.length() > 256 || value.chars().anyMatch(Character::isISOControl)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "第三方回调系统地址过长或包含非法字符");
        }
        while (value.endsWith("/")) value = value.substring(0, value.length() - 1);
        if (value.endsWith("/api")) value = value.substring(0, value.length() - 4);
        while (value.endsWith("/")) value = value.substring(0, value.length() - 1);
        try {
            URI uri = URI.create(value);
            assertRelayUriSafe(uri, allowLocalHttp, false);
        } catch (ResponseStatusException ex) {
            throw ex;
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "第三方回调系统地址须为有效 HTTPS 公网根地址（例如 https://callback.example.com）");
        }
        return value;
    }

    /** 校验第三方回调目标地址：默认禁止 HTTP/回环/内网/链路本地/元数据地址，防范 SSRF。 */
    static void assertRelayTargetAllowed(String apiBase, boolean allowLocalHttp, boolean requireResolvable) {
        if (apiBase == null || apiBase.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "未配置第三方回调系统地址");
        }
        URI uri;
        try {
            uri = URI.create(apiBase.trim());
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "第三方回调系统地址格式无效");
        }
        assertRelayUriSafe(uri, allowLocalHttp, requireResolvable);
    }

    private static void assertRelayUriSafe(URI uri, boolean allowLocalHttp, boolean requireResolvable) {
        String scheme = uri.getScheme();
        String host = uri.getHost();
        if (host == null || host.isBlank() || uri.getUserInfo() != null
                || uri.getQuery() != null || uri.getFragment() != null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "第三方回调系统地址须为有效 HTTPS 公网根地址（例如 https://callback.example.com）");
        }
        String lowerHost = host.toLowerCase(Locale.ROOT);
        boolean isLoopbackHost = "127.0.0.1".equals(lowerHost) || "localhost".equals(lowerHost) || "[::1]".equals(lowerHost) || "::1".equals(lowerHost);
        boolean localHttpOk = allowLocalHttp && "http".equalsIgnoreCase(scheme) && isLoopbackHost;
        if (!"https".equalsIgnoreCase(scheme) && !localHttpOk) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "第三方回调系统地址仅支持 HTTPS 协议");
        }
        if (localHttpOk) return;
        if (isLoopbackHost || lowerHost.endsWith(".localhost") || lowerHost.endsWith(".local") || lowerHost.endsWith(".internal")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "第三方回调系统地址不能指向本机或内网保留域名");
        }
        String unbracketed = (lowerHost.startsWith("[") && lowerHost.endsWith("]"))
                ? lowerHost.substring(1, lowerHost.length() - 1) : lowerHost;
        boolean ipLiteral = unbracketed.matches("[0-9.]+") || unbracketed.contains(":");
        try {
            InetAddress[] resolved = InetAddress.getAllByName(unbracketed);
            if (resolved.length == 0) {
                if (requireResolvable || ipLiteral) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "第三方回调系统域名无法解析");
                }
                return;
            }
            for (InetAddress addr : resolved) {
                if (!isPublicUnicastAddress(addr)) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "第三方回调系统地址不能指向私网、回环或保留网段");
                }
            }
        } catch (UnknownHostException ex) {
            if (requireResolvable || ipLiteral) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "第三方回调系统域名无法解析或地址无效");
            }
        }
    }

    /** 判断 IP 地址是否为可路由公网单播地址（拒绝回环、私网、链路本地、CGNAT 100.64/10、IPv6 ULA fc00::/7 及多播/未指定地址）。 */
    static boolean isPublicUnicastAddress(InetAddress addr) {
        if (addr == null || addr.isAnyLocalAddress() || addr.isLoopbackAddress()
                || addr.isLinkLocalAddress() || addr.isSiteLocalAddress() || addr.isMulticastAddress()) {
            return false;
        }
        byte[] raw = addr.getAddress();
        if (addr instanceof Inet4Address && raw.length == 4) {
            int b0 = raw[0] & 0xFF;
            int b1 = raw[1] & 0xFF;
            if (b0 == 0 || b0 == 127 || b0 == 10 || b0 >= 224) return false;
            if (b0 == 100 && b1 >= 64 && b1 <= 127) return false; // 100.64.0.0/10 CGNAT
            if (b0 == 169 && b1 == 254) return false; // 169.254.0.0/16 云元数据/链路本地
            if (b0 == 172 && b1 >= 16 && b1 <= 31) return false;
            if (b0 == 192 && b1 == 168) return false;
            if (b0 == 192 && b1 == 0 && (raw[2] & 0xFF) == 0) return false;
            if (b0 == 198 && (b1 == 18 || b1 == 19)) return false;
            return true;
        }
        if (addr instanceof Inet6Address && raw.length == 16) {
            int b0 = raw[0] & 0xFF;
            if ((b0 & 0xFE) == 0xFC) return false; // fc00::/7 ULA 私网地址
            // IPv4 映射 IPv6 地址（::ffff:a.b.c.d）递归按 IPv4 校验
            boolean v4Mapped = true;
            for (int i = 0; i < 10; i++) if (raw[i] != 0) { v4Mapped = false; break; }
            if (v4Mapped && (raw[10] & 0xFF) == 0xFF && (raw[11] & 0xFF) == 0xFF) {
                try {
                    return isPublicUnicastAddress(InetAddress.getByAddress(new byte[]{raw[12], raw[13], raw[14], raw[15]}));
                } catch (UnknownHostException ignored) {
                    return false;
                }
            }
            return true;
        }
        return false;
    }

    private static String normalizeMode(String raw) {
        String value = safe(raw);
        return MODES.contains(value) ? value : "official";
    }

    private static String normalizeScope(String raw) {
        String value = safe(raw);
        return SCOPES.contains(value) ? value : "profile";
    }

    private static String safe(String value) {
        return value == null ? "" : value.trim();
    }
}
