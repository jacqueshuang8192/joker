package com.j.joker.utils;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UnsupportedEncodingException;
import java.net.HttpURLConnection;
import java.net.MalformedURLException;
import java.net.URL;
import java.net.URLEncoder;

import com.j.joker.core.util.ConfigUtil;

public class SendSmsUtil {
    private static String x_id = ConfigUtil.get("sms.id");
    private static String x_pwd = ConfigUtil.get("sms.pwd");
    
    public static String sendSms(String mobile, String content)
            throws UnsupportedEncodingException {
        HttpURLConnection httpconn = null;
        String result = "-20";
        String idVal = x_id == null ? "" : x_id;
        String pwdVal = x_pwd == null ? "" : x_pwd;
        String mobileVal = mobile == null ? "" : mobile.trim();
        StringBuilder sb = new StringBuilder();
        sb.append("http://service.winic.org/sys_port/gateway/?");
        sb.append("id=").append(URLEncoder.encode(idVal, "UTF-8"));
        sb.append("&pwd=").append(URLEncoder.encode(pwdVal, "UTF-8"));
        sb.append("&to=").append(URLEncoder.encode(mobileVal, "UTF-8"));
        content += "（兜游手机动态码，请完成验证），如非本人操作，请忽略本短信。";
        sb.append("&content=").append(URLEncoder.encode(content, "gb2312"));
        try {
            URL url = new URL(sb.toString());
            httpconn = (HttpURLConnection) url.openConnection();
            httpconn.setConnectTimeout(5000);
            httpconn.setReadTimeout(10000);
            httpconn.setInstanceFollowRedirects(false);
            try (BufferedReader rd = new BufferedReader(new InputStreamReader(
                    httpconn.getInputStream(), java.nio.charset.StandardCharsets.UTF_8))) {
                result = rd.readLine();
            }
        } catch (IOException e) {
            org.slf4j.LoggerFactory.getLogger(SendSmsUtil.class).warn("SMS gateway request failed: {}", e.getMessage());
        } finally {
            if (httpconn != null) {
                httpconn.disconnect();
            }
        }
        return result;
    }
}
