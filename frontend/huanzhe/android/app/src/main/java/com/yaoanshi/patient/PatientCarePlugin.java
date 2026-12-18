package com.yaoanshi.patient;

import android.content.Intent;
import androidx.core.content.ContextCompat;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import org.json.JSONObject;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@CapacitorPlugin(name = "PatientCare")
public class PatientCarePlugin extends Plugin {
    private final ExecutorService requests = Executors.newSingleThreadExecutor();
    private static PatientCarePlugin current;

    @Override public void load() { current = this; }

    @PluginMethod
    public void request(PluginCall call) {
        String method = call.getString("method", "GET");
        String path = call.getString("path", "");
        JSONObject body = call.getObject("body", new JSObject());
        boolean download = "blob".equals(call.getString("responseType"));
        requests.execute(() -> {
            try {
                if (path.equals("/app-api/auth/session/login") || path.equals("/app-api/auth/session/logout")) {
                    getContext().stopService(new Intent(getContext(), FamilyCareService.class));
                    FamilyCareService.clearNotifications(getContext());
                }
                JSONObject result = PatientNativeSession.INSTANCE.request(method, path, body, download);
                call.resolve(new JSObject(result.toString()));
            } catch (Exception error) { call.reject("Network error"); }
        });
    }

    @PluginMethod
    public void configure(PluginCall call) {
        boolean enabled = Boolean.TRUE.equals(call.getBoolean("enabled", false));
        getContext().getSharedPreferences("patient-care", 0).edit()
                .putBoolean("sound", Boolean.TRUE.equals(call.getBoolean("sound", true)))
                .putBoolean("vibration", Boolean.TRUE.equals(call.getBoolean("vibration", true))).apply();
        if (enabled) ContextCompat.startForegroundService(getContext(), new Intent(getContext(), FamilyCareService.class));
        else {
            getContext().stopService(new Intent(getContext(), FamilyCareService.class));
            FamilyCareService.clearNotifications(getContext());
        }
        call.resolve();
    }

    @PluginMethod
    public void pendingRoute(PluginCall call) {
        Intent intent = getActivity().getIntent();
        JSObject result = new JSObject();
        result.put("route", intent.getStringExtra("careRoute"));
        intent.removeExtra("careRoute");
        call.resolve(result);
    }

    @Override protected void handleOnNewIntent(Intent intent) {
        getActivity().setIntent(intent);
        String route = intent.getStringExtra("careRoute");
        if (route != null) {
            publish("notificationAction", new JSObject().put("route", route));
            intent.removeExtra("careRoute");
        }
    }

    static void publish(String event, JSObject data) {
        PatientCarePlugin plugin = current;
        if (plugin != null) plugin.getActivity().runOnUiThread(() -> plugin.notifyListeners(event, data));
    }

    static void publishForSession(String event, JSObject data, long generation) {
        PatientCarePlugin plugin = current;
        if (plugin != null) plugin.getActivity().runOnUiThread(() -> {
            if (plugin == current && PatientNativeSession.INSTANCE.generation == generation) plugin.notifyListeners(event, data);
        });
    }
}
