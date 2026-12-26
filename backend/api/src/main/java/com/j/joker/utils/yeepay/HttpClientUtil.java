package com.j.joker.utils.yeepay;

import org.apache.http.Header;
import org.apache.http.HttpEntity;
import org.apache.http.NameValuePair;
import org.apache.http.client.ClientProtocolException;
import org.apache.http.client.config.RequestConfig;
import org.apache.http.client.entity.UrlEncodedFormEntity;
import org.apache.http.client.methods.CloseableHttpResponse;
import org.apache.http.client.methods.HttpGet;
import org.apache.http.client.methods.HttpPost;
import org.apache.http.entity.StringEntity;
import org.apache.http.impl.client.CloseableHttpClient;
import org.apache.http.impl.client.HttpClients;
import org.apache.http.impl.conn.PoolingHttpClientConnectionManager;
import org.apache.http.message.BasicNameValuePair;
import org.apache.http.util.EntityUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 支付与外部 HTTP 表单/JSON 客户端（统一复用连接池与有界超时，避免每请求泄露连接池/FD）。
 */
public class HttpClientUtil {
    public static final int HTTP_CONNECT_TIMEOUT_MS = 5 * 1000;
    public static final int HTTP_READ_TIMEOUT_MS = 15 * 1000;
    public static final int HTTP_CONNECT_TIMEOUT_30S = HTTP_CONNECT_TIMEOUT_MS;
    public static final int HTTP_READ_TIMEOUT_3MIN = HTTP_READ_TIMEOUT_MS;

    private static final RequestConfig DEFAULT_CONFIG = RequestConfig.custom()
            .setConnectTimeout(HTTP_CONNECT_TIMEOUT_MS)
            .setConnectionRequestTimeout(HTTP_CONNECT_TIMEOUT_MS)
            .setSocketTimeout(HTTP_READ_TIMEOUT_MS)
            .build();

    private static final PoolingHttpClientConnectionManager POOL = new PoolingHttpClientConnectionManager();
    static {
        POOL.setMaxTotal(64);
        POOL.setDefaultMaxPerRoute(16);
    }

    private static final CloseableHttpClient SHARED_CLIENT = HttpClients.custom()
            .setConnectionManager(POOL)
            .setDefaultRequestConfig(DEFAULT_CONFIG)
            .build();

    public static String httpPost(String url, Map<String, String> map) throws ClientProtocolException, IOException {
        HttpPost httpPost = new HttpPost(url);
        List<NameValuePair> nvps = new ArrayList<>();
        if (map != null) {
            for (Map.Entry<String, String> entry : map.entrySet()) {
                nvps.add(new BasicNameValuePair(entry.getKey(), entry.getValue()));
            }
        }
        httpPost.setEntity(new UrlEncodedFormEntity(nvps, StandardCharsets.UTF_8));
        httpPost.setConfig(DEFAULT_CONFIG);

        try (CloseableHttpResponse response = SHARED_CLIENT.execute(httpPost)) {
            int code = response.getStatusLine() == null ? 0 : response.getStatusLine().getStatusCode();
            HttpEntity entity = response.getEntity();
            String str = entity == null ? "" : EntityUtils.toString(entity, StandardCharsets.UTF_8);
            EntityUtils.consumeQuietly(entity);
            if (code < 200 || code >= 300) {
                throw new IOException("Upstream HTTP status " + code);
            }
            return str;
        }
    }

    public static Map<String, Object> httpPostGetCookies(String url, String jsonParam) throws ClientProtocolException,
            IOException {
        HttpPost httpPost = new HttpPost(url);
        if (null != jsonParam && !jsonParam.isEmpty()) {
            StringEntity entity = new StringEntity(jsonParam, StandardCharsets.UTF_8);
            entity.setContentEncoding("UTF-8");
            entity.setContentType("application/json");
            httpPost.setEntity(entity);
        }
        httpPost.setConfig(DEFAULT_CONFIG);

        try (CloseableHttpResponse response = SHARED_CLIENT.execute(httpPost)) {
            HttpEntity entity = response.getEntity();
            String str = entity == null ? "" : EntityUtils.toString(entity, StandardCharsets.UTF_8);
            EntityUtils.consumeQuietly(entity);
            Map<String, Object> map = new HashMap<>();
            map.put("result", str);
            Header[] headers = response.getHeaders("Set-Cookie");
            map.put("cookies", headers);
            return map;
        }
    }

    public static String httpGet(String url) throws ClientProtocolException, IOException {
        HttpGet httpGet = new HttpGet(url);
        httpGet.setConfig(DEFAULT_CONFIG);

        try (CloseableHttpResponse response = SHARED_CLIENT.execute(httpGet)) {
            HttpEntity entity = response.getEntity();
            String strResult = entity == null ? "" : EntityUtils.toString(entity, StandardCharsets.UTF_8);
            EntityUtils.consumeQuietly(entity);
            return strResult;
        }
    }

    public static String httpGetWithCookies(String url, Header[] headers) throws ClientProtocolException, IOException {
        HttpGet httpGet = new HttpGet(url);
        httpGet.setConfig(DEFAULT_CONFIG);
        if (headers != null && headers.length > 0) {
            httpGet.setHeaders(headers);
        }
        try (CloseableHttpResponse response = SHARED_CLIENT.execute(httpGet)) {
            HttpEntity entity = response.getEntity();
            String strResult = entity == null ? "" : EntityUtils.toString(entity, StandardCharsets.UTF_8);
            EntityUtils.consumeQuietly(entity);
            return strResult;
        }
    }
}
