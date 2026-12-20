package com.yaoanshi.pharmacist;

import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import androidx.core.content.ContextCompat;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import org.json.JSONObject;
import java.lang.ref.WeakReference;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@CapacitorPlugin(name = "PharmacistNative")
public class PharmacistNativePlugin extends Plugin {
    private static WeakReference<PharmacistNativePlugin> current = new WeakReference<>(null);
    private final ExecutorService requests = Executors.newSingleThreadExecutor();
    static volatile boolean foreground;
    static volatile long visibleOrder;

    @Override public void load() { current = new WeakReference<>(this); }

    static void publish(String event, JSONObject data) {
        new Handler(Looper.getMainLooper()).post(() -> {
            PharmacistNativePlugin plugin = current.get();
            if (plugin != null) {
                try { plugin.notifyListeners(event, JSObject.fromJSONObject(data), true); }
                catch (org.json.JSONException ignored) { }
            }
        });
    }

    @PluginMethod public void request(PluginCall call) {
        requests.execute(() -> {
            try {
                String path = call.getString("path", "");
                if (path.endsWith("/session/logout")) getContext().stopService(new Intent(getContext(), WorkOrderService.class));
                boolean download = "blob".equals(call.getString("responseType"));
                JSONObject result = NativeSession.INSTANCE.request(call.getString("method", "GET"), path, call.getObject("body"), download);
                if (path.endsWith("/session/login") && result.optInt("code") == 200) {
                    ContextCompat.startForegroundService(getContext(), new Intent(getContext(), WorkOrderService.class));
                }
                if (!NativeSession.INSTANCE.active) getContext().stopService(new Intent(getContext(), WorkOrderService.class));
                call.resolve(JSObject.fromJSONObject(result));
            } catch (Exception ex) {
                call.reject(ex instanceof java.io.IOException ? "暂时无法连接服务，请检查 USB 连接后重试" : "请求失败，请重试");
            }
        });
    }

    @PluginMethod public void setVisibleOrder(PluginCall call) {
        visibleOrder = call.getData().optLong("orderId", 0L);
        if (visibleOrder > 0) {
            android.app.NotificationManager manager = getContext().getSystemService(android.app.NotificationManager.class);
            manager.cancel(WorkOrderService.orderNotificationId(visibleOrder));
        }
        call.resolve();
    }

    @PluginMethod public void getState(PluginCall call) {
        android.app.NotificationManager manager = getContext().getSystemService(android.app.NotificationManager.class);
        JSObject state = new JSObject();
        state.put("status", WorkOrderService.connectionStatus);
        state.put("notificationsEnabled", manager.areNotificationsEnabled());
        android.app.NotificationChannel channel = manager.getNotificationChannel("workorder-messages");
        if (channel != null) state.put("notificationsEnabled", manager.areNotificationsEnabled() && channel.getImportance() != android.app.NotificationManager.IMPORTANCE_NONE);
        android.media.AudioManager audio = getContext().getSystemService(android.media.AudioManager.class);
        state.put("soundEnabled", audio.getRingerMode() == android.media.AudioManager.RINGER_MODE_NORMAL && audio.getStreamVolume(android.media.AudioManager.STREAM_NOTIFICATION) > 0 && (channel == null || channel.getSound() != null) && manager.getCurrentInterruptionFilter() == android.app.NotificationManager.INTERRUPTION_FILTER_ALL);
        state.put("vibrationEnabled", channel == null || channel.shouldVibrate());
        call.resolve(state);
    }

    @Override protected void handleOnResume() {
        foreground = true;
        Intent intent = getActivity().getIntent();
        if (intent.hasExtra("orderId")) {
            JSObject data = new JSObject(); data.put("orderId", intent.getLongExtra("orderId", 0L));
            intent.removeExtra("orderId"); publish("openOrder", data);
        }
    }
    @Override protected void handleOnPause() { foreground = false; }
    @Override protected void handleOnNewIntent(Intent intent) {
        getActivity().setIntent(intent);
        if (foreground) handleOnResume();
    }
    @Override protected void handleOnDestroy() {
        foreground = false; visibleOrder = 0; requests.shutdownNow();
        if (current.get() == this) current.clear();
    }
}
