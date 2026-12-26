package com.j.joker.operations;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.springframework.stereotype.Component;

@Component
public class IdentityProvider {
    public record RelayStart(String loginUrl, String verifier, int expiresIn) {}
    public record RelayUser(String sub, String nickname, String avatar, String scope) {}

    public static class RelayException extends RuntimeException {
        private final String code;

        public RelayException(String code, String message) {
            super(message);
            this.code = code;
        }

        public String code() {
            return code;
        }
    }

    // 禁止自动跟随 HTTP 重定向，避免第三方回调接口通过 302 跳转到内网元数据或回环服务。
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    private final ObjectMapper json;
    private final boolean allowLocalRelay;

    public IdentityProvider(ObjectMapper json) {
        this.json = json;
        this.allowLocalRelay = "true".equalsIgnoreCase(System.getenv("JOKER_OPS_ALLOW_LOCAL_RELAY"));
    }

    private static String enc(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    public void sendSms(String phone, String template, String key, String code) throws IOException, InterruptedException {
        String form = "mobile=" + phone + "&tpl_id=" + enc(template) + "&tpl_value=" + enc("#code#=" + code) + "&key=" + enc(key);
        var req = HttpRequest.newBuilder(URI.create("https://v.juhe.cn/sms/send")).timeout(Duration.ofSeconds(8))
                .header("Content-Type", "application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.ofString(form)).build();
        var res = http.send(req, HttpResponse.BodyHandlers.ofString());
        if (res.statusCode() != 200 || json.readTree(res.body()).path("error_code").asInt(-1) != 0) throw new java.io.IOException();
    }

    public String openId(String app, String secret, String code) throws IOException, InterruptedException {
        var uri = URI.create("https://api.weixin.qq.com/sns/oauth2/access_token?appid=" + enc(app)
                + "&secret=" + enc(secret) + "&code=" + enc(code) + "&grant_type=authorization_code");
        var reply = http.send(HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(8)).GET().build(), HttpResponse.BodyHandlers.ofString());
        var result = json.readTree(reply.body());
        return reply.statusCode() == 200 && !result.has("errcode") ? result.path("openid").asText("") : null;
    }

    /**
     * 调用第三方微信公众号无限回调系统创建登录会话：POST {apiBase}/api/login-start.php
     * 当请求 profile 但域名未开通昵称/头像权限返回 insufficient_scope 时自动降级为 login。
     */
    public RelayStart relayStart(String apiBase, String clientId, String clientSecret, String state, String scope)
            throws IOException, InterruptedException {
        try {
            return callRelayStart(apiBase, clientId, clientSecret, state, scope);
        } catch (RelayException ex) {
            if ("profile".equals(scope) && "insufficient_scope".equals(ex.code())) {
                return callRelayStart(apiBase, clientId, clientSecret, state, "login");
            }
            throw ex;
        }
    }

    private RelayStart callRelayStart(String apiBase, String clientId, String clientSecret, String state, String scope)
            throws IOException, InterruptedException {
        try {
            WechatConfigStore.assertRelayTargetAllowed(apiBase, allowLocalRelay, true);
        } catch (org.springframework.web.server.ResponseStatusException ex) {
            throw new RelayException("blocked_target", ex.getReason() == null ? "第三方回调地址不可用" : ex.getReason());
        }
        String form = "client_id=" + enc(clientId)
                + "&client_secret=" + enc(clientSecret)
                + "&state=" + enc(state)
                + "&scope=" + enc(scope);
        var req = HttpRequest.newBuilder(URI.create(apiBase + "/api/login-start.php"))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/x-www-form-urlencoded; charset=utf-8")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(form))
                .build();
        var res = http.send(req, HttpResponse.BodyHandlers.ofString());
        JsonNode body = parseJson(res.body());
        if (res.statusCode() != 200) {
            throw relayFailure(body, "无法发起第三方微信授权");
        }
        String loginUrl = body.path("login_url").asText("");
        String verifier = body.path("verifier").asText("");
        int expiresIn = body.path("expires_in").asInt(600);
        if (loginUrl.isBlank() || verifier.isBlank()) {
            throw new RelayException("invalid_response", "第三方微信登录服务返回参数不完整");
        }
        return new RelayStart(loginUrl, verifier, Math.max(60, Math.min(900, expiresIn)));
    }

    /** 调用第三方微信公众号无限回调系统兑换登录身份：POST {apiBase}/api/login-exchange.php */
    public RelayUser relayExchange(String apiBase, String clientId, String clientSecret, String ticket, String verifier)
            throws IOException, InterruptedException {
        try {
            WechatConfigStore.assertRelayTargetAllowed(apiBase, allowLocalRelay, true);
        } catch (org.springframework.web.server.ResponseStatusException ex) {
            throw new RelayException("blocked_target", ex.getReason() == null ? "第三方回调地址不可用" : ex.getReason());
        }
        String form = "client_id=" + enc(clientId)
                + "&client_secret=" + enc(clientSecret)
                + "&ticket=" + enc(ticket)
                + "&verifier=" + enc(verifier);
        var req = HttpRequest.newBuilder(URI.create(apiBase + "/api/login-exchange.php"))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/x-www-form-urlencoded; charset=utf-8")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(form))
                .build();
        var res = http.send(req, HttpResponse.BodyHandlers.ofString());
        JsonNode body = parseJson(res.body());
        if (res.statusCode() != 200) {
            throw relayFailure(body, "第三方微信授权票据兑换失败");
        }
        JsonNode user = body.path("user");
        String sub = user.path("sub").asText("");
        if (!sub.matches("[A-Za-z0-9_-]{8,128}")) {
            throw new RelayException("invalid_response", "第三方微信登录未返回有效用户标识");
        }
        String nickname = user.path("nickname").asText("").trim();
        String avatar = user.path("avatar").asText("").trim();
        String scope = body.path("scope").asText("login").trim();
        return new RelayUser(sub, nickname, avatar, scope);
    }

    private JsonNode parseJson(String raw) {
        try {
            return json.readTree(raw == null ? "{}" : raw);
        } catch (IOException ex) {
            return json.createObjectNode();
        }
    }

    private static RelayException relayFailure(JsonNode body, String fallback) {
        String code = body.path("error").asText("relay_error");
        String serverMsg = body.path("message").asText("").trim();
        String message = switch (code) {
            case "invalid_client" -> "第三方微信登录凭据无效或域名授权已到期，请检查后台配置";
            case "insufficient_scope" -> serverMsg.isBlank() ? "当前域名未开通昵称头像授权，请改用基础登录" : serverMsg;
            case "invalid_grant" -> "微信授权票据已过期或已使用，请重新发起";
            case "provider_unavailable" -> "第三方微信回调服务公众号配置异常，请稍后重试";
            case "wechat_exchange_failed" -> serverMsg.isBlank() ? "微信未完成本次授权，请重新发起" : serverMsg;
            default -> serverMsg.isBlank() ? fallback : serverMsg;
        };
        return new RelayException(code, message);
    }
}
