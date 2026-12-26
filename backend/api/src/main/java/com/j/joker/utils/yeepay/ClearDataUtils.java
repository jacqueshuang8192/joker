package com.j.joker.utils.yeepay;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import org.apache.http.HttpEntity;
import org.apache.http.NameValuePair;
import org.apache.http.client.config.RequestConfig;
import org.apache.http.client.entity.UrlEncodedFormEntity;
import org.apache.http.client.methods.CloseableHttpResponse;
import org.apache.http.client.methods.HttpGet;
import org.apache.http.impl.client.CloseableHttpClient;
import org.apache.http.impl.client.HttpClients;
import org.apache.http.message.BasicNameValuePair;
import org.apache.http.util.EntityUtils;

/**
 * @author: yingjie.wang    
 * @since : 2015-10-10 17:16
 */

public class ClearDataUtils {
	
	public static final String CHARSET = "UTF-8";
	
	public static final int TIMEOUT = 60 * 1000;
	private static final int MAX_BYTES = 16 * 1024 * 1024;

	//get请求
	public static InputStream httpGet(String url, String merchantaccount, String data, String encryptkey) {
		if (url == null || url.isBlank()) {
			return null;
		}
		RequestConfig requestConfig = RequestConfig.custom()
				.setConnectTimeout(10_000)
				.setConnectionRequestTimeout(10_000)
				.setSocketTimeout(TIMEOUT)
				.build();

		try (CloseableHttpClient httpClient = HttpClients.custom().setDefaultRequestConfig(requestConfig).build()) {
			List<NameValuePair> pairs = new ArrayList<>();
			pairs.add(new BasicNameValuePair("merchantaccount", merchantaccount));
			pairs.add(new BasicNameValuePair("data", data));
			pairs.add(new BasicNameValuePair("encryptkey", encryptkey));
			String fullUrl = url + (url.contains("?") ? "&" : "?") + EntityUtils.toString(new UrlEncodedFormEntity(pairs, CHARSET));

			HttpGet httpGet = new HttpGet(fullUrl);
			httpGet.setConfig(requestConfig);
			try (CloseableHttpResponse response = httpClient.execute(httpGet)) {
				int statusCode = response.getStatusLine().getStatusCode();
				HttpEntity entity = response.getEntity();
				if (statusCode != 200 || entity == null) {
					EntityUtils.consumeQuietly(entity);
					httpGet.abort();
					throw new RuntimeException("HttpClient,error status code :" + statusCode);
				}
				try (InputStream in = entity.getContent();
					 java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream()) {
					byte[] buf = new byte[4096];
					int n, total = 0;
					while ((n = in.read(buf)) != -1) {
						total += n;
						if (total > MAX_BYTES) throw new IOException("ClearData 响应超过 16MB 上限");
						baos.write(buf, 0, n);
					}
					return new java.io.ByteArrayInputStream(baos.toByteArray());
				}
			}
		} catch (Exception e) {
			org.slf4j.LoggerFactory.getLogger(ClearDataUtils.class).warn("ClearData httpGet failed: {}", e.getMessage());
			return null;
		}
	}

	public static String getPathOfClearData(String url, String merchantaccount, String data, String encryptkey, String path) {
		if (path == null || path.isBlank()) return null;
		String time = String.valueOf(System.currentTimeMillis());
		String fileName = "clearData_" + time + ".txt";
		File dir = new File(path);
		File file = new File(dir, fileName);

		try (InputStream responseStream = httpGet(url, merchantaccount, data, encryptkey)) {
			if (responseStream == null) return null;
			if (!dir.exists()) dir.mkdirs();
			try (BufferedInputStream bis = new BufferedInputStream(responseStream);
				 FileOutputStream orderFile = new FileOutputStream(file)) {
				byte[] by = new byte[4096];
				int i;
				while ((i = bis.read(by)) != -1) {
					orderFile.write(by, 0, i);
				}
			}
			return file.getPath();
		} catch (Exception e) {
			org.slf4j.LoggerFactory.getLogger(ClearDataUtils.class).warn("getPathOfClearData failed: {}", e.getMessage());
			return null;
		}
	}
}