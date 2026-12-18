package com.yaoanshi.patient;

import android.os.Handler;
import android.os.Looper;
import android.webkit.CookieManager;
import org.json.JSONObject;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** A single refresh owner for the WebView and the family background receiver. */
final class PatientNativeSession {
    static final PatientNativeSession INSTANCE = new PatientNativeSession();
    static final String ORIGIN = "http://127.0.0.1:3001";
    private static final String AUTH = "/app-api/auth/session/";
    private static final String ATTACHMENT = "/app-api/(?:prescriptions/[0-9]+/attachments/[0-9]+|help-orders/[0-9]+/events/[0-9]+/(?:attachments/[0-9]+|legacy-attachment))/download(?:\\?bindingId=[0-9]+)?";
    private static final int MAX_ATTACHMENT_BYTES = 10 * 1024 * 1024;
    private String token = "";
    volatile long generation;

    synchronized JSONObject request(String method, String path, JSONObject body) throws Exception {
        return request(method, path, body, false);
    }

    synchronized JSONObject request(String method, String path, JSONObject body, boolean download) throws Exception {
        if (!path.startsWith("/app-api/") || path.contains("..") || path.contains("\\") || path.contains("#") || path.contains("\r") || path.contains("\n")) {
            throw new IllegalArgumentException("不支持的请求地址");
        }
        if (!(method.equals("GET") || method.equals("POST") || method.equals("PUT") || method.equals("DELETE"))) {
            throw new IllegalArgumentException("不支持的请求方法");
        }
        if (download && (!method.equals("GET") || !path.matches(ATTACHMENT))) {
            throw new IllegalArgumentException("不支持的附件地址");
        }
        String endpoint = path.split("\\?", 2)[0];
        if (endpoint.equals(AUTH + "login")) {
            token = ""; generation++;
            JSONObject response = raw(method, path, body, false);
            accept(response);
            return response;
        }
        if (endpoint.equals(AUTH + "logout")) {
            try { return raw(method, path, body, false); }
            finally { token = ""; generation++; }
        }
        if (endpoint.equals(AUTH + "refresh")) return refresh();
        if (endpoint.equals("/app-api/auth/send-otp")) return raw(method, path, body, false);
        if (token.isEmpty()) {
            JSONObject renewed = refresh();
            if (renewed.optInt("code") != 200) return renewed;
        }
        JSONObject response = raw(method, path, body, true, download);
        if (response.optInt("code") == 401) {
            JSONObject renewed = refresh();
            if (renewed.optInt("code") != 200) return renewed;
            response = raw(method, path, body, true, download);
        }
        return response;
    }

    private JSONObject refresh() throws Exception {
        JSONObject result = raw("POST", AUTH + "refresh", null, false);
        accept(result);
        if (result.optInt("code") != 200) { token = ""; generation++; }
        return result;
    }

    private void accept(JSONObject response) {
        if (response.optInt("code") == 200 && response.optJSONObject("data") != null) {
            token = response.optJSONObject("data").optString("accessToken", "");
        }
    }

    private JSONObject raw(String method, String path, JSONObject body, boolean bearer) throws Exception {
        return raw(method, path, body, bearer, false);
    }

    private JSONObject raw(String method, String path, JSONObject body, boolean bearer, boolean download) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(ORIGIN + path).openConnection();
        try {
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(15000);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestMethod(method);
            connection.setRequestProperty("tenant-id", "1");
            connection.setRequestProperty("Content-Type", "application/json");
            if (download) connection.setRequestProperty("Cache-Control", "no-store");
            if (bearer) connection.setRequestProperty("Authorization", "Bearer " + token);
            if (path.startsWith(AUTH)) {
                connection.setRequestProperty("X-Auth-Refresh", "1");
                String cookies = CookieManager.getInstance().getCookie(ORIGIN + path);
                if (cookies != null) connection.setRequestProperty("Cookie", cookies);
            }
            if (!method.equals("GET")) {
                connection.setDoOutput(true);
                byte[] bytes = (body == null ? "{}" : body.toString()).getBytes(StandardCharsets.UTF_8);
                try (var output = connection.getOutputStream()) { output.write(bytes); }
            }
            int status = connection.getResponseCode();
            boolean attachment = download && status == 200 && connection.getContentType() != null
                    && !connection.getContentType().toLowerCase(java.util.Locale.ROOT).contains("json");
            for (Map.Entry<String, List<String>> header : connection.getHeaderFields().entrySet()) {
                if (header.getKey() != null && header.getKey().equalsIgnoreCase("Set-Cookie")) {
                    for (String cookie : header.getValue()) saveCookie(ORIGIN + path, cookie);
                }
            }
            InputStream stream = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
            if (stream == null) throw new java.io.IOException("服务器响应为空");
            try (InputStream input = stream) {
                java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream();
                byte[] buffer = new byte[4096];
                int length;
                while ((length = input.read(buffer)) != -1) {
                    if (attachment && output.size() + length > MAX_ATTACHMENT_BYTES) {
                        throw new java.io.IOException("附件过大");
                    }
                    output.write(buffer, 0, length);
                }
                if (attachment) {
                    JSONObject data = new JSONObject().put("contentType", connection.getContentType())
                            .put("base64", android.util.Base64.encodeToString(output.toByteArray(), android.util.Base64.NO_WRAP));
                    return new JSONObject().put("code", 200).put("data", data);
                }
                JSONObject response = new JSONObject(output.toString("UTF-8"));
                if (status == 401) response.put("code", 401);
                return response;
            }
        } finally { connection.disconnect(); }
    }

    private void saveCookie(String url, String cookie) throws Exception {
        CountDownLatch saved = new CountDownLatch(1);
        new Handler(Looper.getMainLooper()).post(() -> CookieManager.getInstance().setCookie(url, cookie, accepted -> saved.countDown()));
        if (!saved.await(5, TimeUnit.SECONDS)) throw new java.io.IOException("无法保存登录会话");
        CookieManager.getInstance().flush();
    }
}
