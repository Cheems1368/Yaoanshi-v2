package com.yaoanshi.pharmacist;

import org.json.JSONObject;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import okhttp3.Cookie;
import okhttp3.CookieJar;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/** One in-process session owner shared by the WebView bridge and receiving service. */
final class NativeSession {
    static final NativeSession INSTANCE = new NativeSession();
    static final String ORIGIN = "http://127.0.0.1:3003";
    private static final String AUTH = "/admin-api/system/auth/session/";
    private static final String ATTACHMENT = "/admin-api/(?:prescriptions/[0-9]+/attachments/[0-9]+|help-orders/[0-9]+/events/[0-9]+/(?:attachments/[0-9]+|legacy-attachment))/download";
    private static final int MAX_ATTACHMENT_BYTES = 10 * 1024 * 1024;
    private final List<Cookie> cookies = new ArrayList<>();
    final OkHttpClient client = new OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS)
            .pingInterval(20, TimeUnit.SECONDS).followRedirects(false).followSslRedirects(false)
            .cookieJar(new CookieJar() {
                @Override public synchronized void saveFromResponse(HttpUrl url, List<Cookie> incoming) {
                    synchronized (cookies) {
                        for (Cookie cookie : incoming) {
                            cookies.removeIf(old -> old.name().equals(cookie.name()) && old.path().equals(cookie.path()) && old.domain().equals(cookie.domain()));
                            if (cookie.expiresAt() > System.currentTimeMillis()) cookies.add(cookie);
                        }
                    }
                }
                @Override public List<Cookie> loadForRequest(HttpUrl url) {
                    synchronized (cookies) {
                        List<Cookie> matching = new ArrayList<>();
                        for (Cookie cookie : cookies) if (cookie.matches(url) && cookie.expiresAt() > System.currentTimeMillis()) matching.add(cookie);
                        return matching;
                    }
                }
            }).build();
    private String accessToken = "";
    volatile boolean active;
    volatile long generation;

    synchronized JSONObject request(String method, String path, JSONObject body) throws Exception {
        return request(method, path, body, false);
    }

    synchronized JSONObject request(String method, String path, JSONObject body, boolean download) throws Exception {
        if (!path.startsWith("/admin-api/") || path.contains("..") || path.contains("\\") || path.contains("#")) {
            throw new IllegalArgumentException("不支持的请求地址");
        }
        if (download && (!method.equals("GET") || !path.matches(ATTACHMENT))) {
            throw new IllegalArgumentException("不支持的附件地址");
        }
        String endpoint = path.split("\\?", 2)[0];
        if (endpoint.equals(AUTH + "login")) {
            clear();
            JSONObject result = raw(method, path, body, false);
            acceptTokens(result);
            return result;
        }
        if (endpoint.equals(AUTH + "logout")) {
            try { return raw(method, path, body, false); }
            finally { clear(); }
        }
        if (endpoint.equals(AUTH + "refresh")) {
            if (!active) return failure(401, "请先登录");
            return refresh();
        }
        if (!active) return failure(401, "请先登录");
        JSONObject result = raw(method, path, body, true, download);
        if (result.optInt("code") == 401) {
            JSONObject refreshed = refresh();
            if (refreshed.optInt("code") != 200) return refreshed;
            result = raw(method, path, body, true, download);
        }
        return result;
    }

    private JSONObject refresh() throws Exception {
        JSONObject result = raw("POST", AUTH + "refresh", null, false);
        if (result.optInt("code") == 200) acceptTokens(result);
        else {
            clear();
            PharmacistNativePlugin.publish("sessionExpired", new JSONObject());
        }
        return result;
    }

    private void acceptTokens(JSONObject result) throws Exception {
        if (result.optInt("code") == 200) {
            accessToken = result.getJSONObject("data").getString("accessToken");
            active = !accessToken.isEmpty();
        }
    }

    private JSONObject raw(String method, String path, JSONObject body, boolean bearer) throws Exception {
        return raw(method, path, body, bearer, false);
    }

    private JSONObject raw(String method, String path, JSONObject body, boolean bearer, boolean download) throws Exception {
        Request.Builder request = new Request.Builder().url(ORIGIN + path).header("tenant-id", "1");
        if (bearer) request.header("Authorization", "Bearer " + accessToken);
        if (path.startsWith(AUTH)) request.header("X-Auth-Refresh", "1");
        if (download) request.header("Cache-Control", "no-store");
        if (method.equals("GET")) request.get();
        else request.method(method, RequestBody.create(body == null ? "{}" : body.toString(), MediaType.get("application/json; charset=utf-8")));
        try (Response response = client.newCall(request.build()).execute()) {
            if (response.body() == null) throw new IOException("服务器响应为空");
            if (response.code() == 401) return failure(401, "登录已过期");
            MediaType type = response.body().contentType();
            if (download && response.code() == 200 && type != null && !type.subtype().contains("json")) {
                var input = response.body().source();
                if (input.request(MAX_ATTACHMENT_BYTES + 1L)) throw new IOException("附件过大");
                JSONObject data = new JSONObject().put("contentType", type.toString())
                        .put("base64", android.util.Base64.encodeToString(input.readByteArray(), android.util.Base64.NO_WRAP));
                return new JSONObject().put("code", 200).put("data", data);
            }
            JSONObject result;
            try { result = new JSONObject(response.body().string()); }
            catch (Exception ex) { throw new IOException("暂时无法连接服务，请检查 USB 连接"); }
            return result;
        }
    }

    synchronized void clear() {
        active = false; accessToken = ""; generation++;
        synchronized (cookies) { cookies.clear(); }
    }

    static JSONObject failure(int code, String message) throws Exception {
        return new JSONObject().put("code", code).put("msg", message);
    }
}
