package com.j.joker.operations;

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
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();
    private final ObjectMapper json;
    public IdentityProvider(ObjectMapper json) { this.json=json; }

    private static String enc(String value) { return URLEncoder.encode(value,StandardCharsets.UTF_8); }

    public void sendSms(String phone,String template,String key,String code) throws IOException,InterruptedException {
        String form="mobile="+phone+"&tpl_id="+enc(template)+"&tpl_value="+enc("#code#="+code)+"&key="+enc(key);
        var req=HttpRequest.newBuilder(URI.create("https://v.juhe.cn/sms/send")).timeout(Duration.ofSeconds(8))
            .header("Content-Type","application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.ofString(form)).build();
        var res=http.send(req,HttpResponse.BodyHandlers.ofString());
        if(res.statusCode()!=200 || json.readTree(res.body()).path("error_code").asInt(-1)!=0) throw new java.io.IOException();
    }

    public String openId(String app,String secret,String code) throws IOException,InterruptedException {
        var uri=URI.create("https://api.weixin.qq.com/sns/oauth2/access_token?appid="+enc(app)+"&secret="+enc(secret)+"&code="+enc(code)+"&grant_type=authorization_code");
        var reply=http.send(HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(8)).GET().build(),HttpResponse.BodyHandlers.ofString());
        var result=json.readTree(reply.body());
        return reply.statusCode()==200 && !result.has("errcode") ? result.path("openid").asText("") : null;
    }
}
