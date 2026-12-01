package com.j.joker.operations;

import com.j.joker.datasource.FlexStore;
import com.mybatisflex.core.row.Row;
import java.net.URI;
import java.util.LinkedHashMap;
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
        String effApp = dbApp.isBlank() ? envApp : dbApp;
        String effSecret = dbSecret.isBlank() ? envSecret : dbSecret;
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
        String relayApiBase = normalizeApiBase(input.relayApiBase());
        String relayClientId = cleanField(input.relayClientId(), 128, "第三方 Client ID 过长");
        if (!relayClientId.isBlank() && !relayClientId.matches("[A-Za-z0-9_-]{4,128}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "第三方 Client ID 格式无效");
        }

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
        if (db.rows(select(TABLE, "id").where(field("id").eq(1)).forUpdate()).isEmpty()) {
            db.insert(TABLE, update.set("id", 1));
        } else {
            db.update(TABLE, update, field("id").eq(1));
        }
        return current();
    }

    private static String resolveSecret(String raw, boolean clear, String currentValue, int limit, String error) {
        if (clear) return "";
        String value = cleanField(raw, limit, error);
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
            String scheme = uri.getScheme();
            String host = uri.getHost();
            boolean localHttp = "http".equalsIgnoreCase(scheme)
                    && ("127.0.0.1".equals(host) || "localhost".equalsIgnoreCase(host));
            if ((!"https".equalsIgnoreCase(scheme) && !localHttp)
                    || host == null || uri.getUserInfo() != null
                    || uri.getQuery() != null || uri.getFragment() != null) {
                throw new IllegalArgumentException();
            }
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "第三方回调系统地址须为有效 HTTPS 根地址（例如 https://callback.example.com）");
        }
        return value;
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
