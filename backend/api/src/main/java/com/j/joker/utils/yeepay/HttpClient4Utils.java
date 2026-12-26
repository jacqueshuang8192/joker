package com.j.joker.utils.yeepay;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.io.IOException;

import org.apache.http.HttpEntity;
import org.apache.http.NameValuePair;
import org.apache.http.client.config.RequestConfig;
import org.apache.http.client.entity.UrlEncodedFormEntity;
import org.apache.http.client.methods.CloseableHttpResponse;
import org.apache.http.client.methods.HttpPost;
import org.apache.http.client.methods.HttpGet;
import org.apache.http.impl.client.CloseableHttpClient;
import org.apache.http.impl.client.HttpClients;
import org.apache.http.message.BasicNameValuePair;
import org.apache.http.util.EntityUtils;

/**
 * httpClient4 工具类
 * @author: yingjie.wang    
 * @since : 2015-09-23 13:12
 */

public class HttpClient4Utils {
	
	//设置默认超时时间为60s
	public static final int DEFAULT_TIME_OUT	= 60*1000;
	
	//http请求
	public static String sendHttpRequest(String url, Map<String, String> paramMap, String charset, boolean isPost) {
		return sendHttpRequest(url, paramMap, charset, isPost, DEFAULT_TIME_OUT);
	}
	
	//http请求
	public static String sendHttpRequest(String url, Map<String, String> paramMap, String charset, boolean isPost, int timeout) {
		if(isPost) {
			return httpPost(url, paramMap, charset, timeout);
		}
		
		return httpGet(url, paramMap, charset, timeout);
	}
	
	//post请求
	public static String httpPost(String url, Map<String, String> params, String charset, int timeout) {
		if (url == null || url.isBlank()) {
			return null;
		}
		String effCharset = (charset == null || charset.isBlank()) ? "UTF-8" : charset;
		int effTimeout = timeout > 0 ? Math.min(timeout, DEFAULT_TIME_OUT) : DEFAULT_TIME_OUT;
		RequestConfig requestConfig = RequestConfig.custom()
				.setConnectTimeout(Math.min(effTimeout, 10_000))
				.setConnectionRequestTimeout(Math.min(effTimeout, 10_000))
				.setSocketTimeout(effTimeout)
				.build();

		List<NameValuePair> pairs = new ArrayList<>();
		if (params != null) {
			for (Entry<String, String> entry : params.entrySet()) {
				pairs.add(new BasicNameValuePair(entry.getKey(), formatStr(entry.getValue())));
			}
		}

		try (CloseableHttpClient httpClient = HttpClients.custom().setDefaultRequestConfig(requestConfig).build()) {
			HttpPost httpPost = new HttpPost(url);
			httpPost.setConfig(requestConfig);
			httpPost.setEntity(new UrlEncodedFormEntity(pairs, effCharset));
			try (CloseableHttpResponse response = httpClient.execute(httpPost)) {
				int statusCode = response.getStatusLine().getStatusCode();
				HttpEntity entity = response.getEntity();
				if (statusCode != 200) {
					EntityUtils.consumeQuietly(entity);
					httpPost.abort();
					throw new RuntimeException("HttpClient,error status code :" + statusCode);
				}
				return entity == null ? "" : EntityUtils.toString(entity, effCharset);
			}
		} catch (Exception e) {
			org.slf4j.LoggerFactory.getLogger(HttpClient4Utils.class).warn("httpPost failed: {}", e.getMessage());
			return null;
		}
	}

	//get请求
	public static String httpGet(String url, Map<String, String> params, String charset, int timeout) {
		if (url == null || url.isBlank()) {
			return null;
		}
		String effCharset = (charset == null || charset.isBlank()) ? "UTF-8" : charset;
		int effTimeout = timeout > 0 ? Math.min(timeout, DEFAULT_TIME_OUT) : DEFAULT_TIME_OUT;
		RequestConfig requestConfig = RequestConfig.custom()
				.setConnectTimeout(Math.min(effTimeout, 10_000))
				.setConnectionRequestTimeout(Math.min(effTimeout, 10_000))
				.setSocketTimeout(effTimeout)
				.build();

		try (CloseableHttpClient httpClient = HttpClients.custom().setDefaultRequestConfig(requestConfig).build()) {
			String fullUrl = url;
			if (params != null && !params.isEmpty()) {
				List<NameValuePair> pairs = new ArrayList<>();
				for (Entry<String, String> entry : params.entrySet()) {
					pairs.add(new BasicNameValuePair(entry.getKey(), formatStr(entry.getValue())));
				}
				fullUrl = fullUrl + (fullUrl.contains("?") ? "&" : "?") + EntityUtils.toString(new UrlEncodedFormEntity(pairs, effCharset));
			}

			HttpGet httpGet = new HttpGet(fullUrl);
			httpGet.setConfig(requestConfig);
			try (CloseableHttpResponse response = httpClient.execute(httpGet)) {
				int statusCode = response.getStatusLine().getStatusCode();
				HttpEntity entity = response.getEntity();
				if (statusCode != 200) {
					EntityUtils.consumeQuietly(entity);
					httpGet.abort();
					throw new RuntimeException("HttpClient,error status code :" + statusCode);
				}
				return entity == null ? "" : EntityUtils.toString(entity, effCharset);
			}
		} catch (Exception e) {
			org.slf4j.LoggerFactory.getLogger(HttpClient4Utils.class).warn("httpGet failed: {}", e.getMessage());
			return null;
		}
	}
	
	public static String formatStr(String text) {
		return (text == null ? "" : text.trim());
	}

}
