package com.yaoanshi.patient;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;
import androidx.core.app.NotificationCompat;
import com.getcapacitor.JSObject;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** Uses the same patient session and only displays server-authorized, still-pending reminders. */
public class FamilyCareService extends Service {
    private static final int SERVICE_ID = 840001;
    private static final String TAG = "family-care";
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor();
    private final Map<Integer, Long> displayed = new HashMap<>();
    private long cursor = -1;
    private long sessionGeneration;
    private Long bindingId;

    @Override public void onCreate() {
        super.onCreate();
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel("care-receiver", "照护消息接收", NotificationManager.IMPORTANCE_LOW);
            channel.setSound(null, null);
            manager.createNotificationChannel(channel);
        }
        Notification status = new NotificationCompat.Builder(this, "care-receiver")
                .setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle("药按时照护消息接收中")
                .setContentText("保持联网以接收照护提醒").setOngoing(true).build();
        startForeground(SERVICE_ID, status);
        sessionGeneration = PatientNativeSession.INSTANCE.generation;
        worker.scheduleWithFixedDelay(this::poll, 0, 10, TimeUnit.SECONDS);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) { return START_NOT_STICKY; }
    @Override public IBinder onBind(Intent intent) { return null; }
    @Override public void onDestroy() { worker.shutdownNow(); super.onDestroy(); }

    private void poll() {
        try {
            if (!isCurrentSession()) { stopSelf(); return; }
            JSONObject meResponse = PatientNativeSession.INSTANCE.request("GET", "/app-api/auth/me", null);
            if (!isCurrentSession()) { stopSelf(); return; }
            JSONObject me = meResponse.optJSONObject("data");
            if (meResponse.optInt("code") == 401 || me == null || !me.optBoolean("bound") || !"FAMILY".equals(me.optString("accountType"))) {
                clearNotifications(this);
                PatientCarePlugin.publishForSession("careChanged", new JSObject(), sessionGeneration);
                stopSelf(); return;
            }
            long currentBinding = me.optLong("careBindingId");
            if (bindingId != null && currentBinding != bindingId) {
                clearNotifications(this);
                cursor = -1;
                displayed.clear();
                PatientCarePlugin.publishForSession("careChanged", new JSObject().put("bindingId", bindingId), sessionGeneration);
            }
            bindingId = currentBinding;
            JSONObject windowResponse = PatientNativeSession.INSTANCE.request("GET", "/app-api/dose-tasks/reminder-window", null);
            if (!isCurrentSession()) return;
            if (windowResponse.optInt("code") != 200 || windowResponse.optJSONObject("data") == null) return;
            Set<Long> due = pendingFamilyTasks(windowResponse.getJSONObject("data").optJSONArray("tasks"));
            NotificationManager manager = getSystemService(NotificationManager.class);
            for (var entry : new HashMap<>(displayed).entrySet()) {
                if (!due.contains(entry.getValue())) { manager.cancel(TAG, entry.getKey()); displayed.remove(entry.getKey()); }
            }
            String path = "/app-api/notifications/inbox" + (cursor < 0 ? "" : "?afterId=" + cursor);
            JSONObject inboxResponse = PatientNativeSession.INSTANCE.request("GET", path, null);
            if (inboxResponse.optInt("code") != 200 || inboxResponse.optJSONObject("data") == null) return;
            JSONObject inbox = inboxResponse.getJSONObject("data");
            JSONArray items = inbox.optJSONArray("items");
            for (int i = 0; items != null && i < items.length(); i++) {
                JSONObject event = items.getJSONObject(i);
                if (!isCurrentSession()) return;
                String type = event.optString("businessType");
                long businessId = event.optLong("businessId");
                if (type.equals("MEDICATION_FAMILY_REMINDER") && due.contains(businessId)) {
                    showReminder(event.optLong("notificationId"), businessId);
                }
                PatientCarePlugin.publishForSession("notification", new JSObject(event.toString()), sessionGeneration);
            }
            cursor = inbox.optLong("cursor", cursor);
        } catch (Exception ignored) { /* Network recovery retries with the same cursor. */ }
    }

    private boolean isCurrentSession() {
        return sessionGeneration == PatientNativeSession.INSTANCE.generation && !worker.isShutdown();
    }

    static Set<Long> pendingFamilyTasks(JSONArray tasks) {
        Set<Long> due = new HashSet<>();
        for (int i = 0; tasks != null && i < tasks.length(); i++) {
            JSONObject task = tasks.optJSONObject(i);
            if (task != null && "PENDING".equals(task.optString("status")) && task.optBoolean("familyReminderDue")) due.add(task.optLong("id"));
        }
        return due;
    }

    private void showReminder(long eventId, long taskId) {
        if (sessionGeneration != PatientNativeSession.INSTANCE.generation || worker.isShutdown()) return;
        int id = (int) (eventId % 1000000000L) + 1000000;
        boolean sound = getSharedPreferences("patient-care", 0).getBoolean("sound", true);
        boolean vibration = getSharedPreferences("patient-care", 0).getBoolean("vibration", true);
        String channel = "medication-" + (sound ? "1" : "0") + "-" + (vibration ? "1" : "0");
        Intent intent = new Intent(this, MainActivity.class).putExtra("careRoute", "/medication-reminder")
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent action = PendingIntent.getActivity(this, id, intent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification notice = new NotificationCompat.Builder(this, channel).setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("需要你协助用药记录").setContentText("关联患者有超过 30 分钟未记录的用药任务，请打开 App 确认。")
                .setContentIntent(action).setAutoCancel(true).setOnlyAlertOnce(true)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setPriority(NotificationCompat.PRIORITY_HIGH).build();
        getSystemService(NotificationManager.class).notify(TAG, id, notice);
        displayed.put(id, taskId);
    }

    static void clearNotifications(Context context) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (Build.VERSION.SDK_INT >= 23) {
            for (var notification : manager.getActiveNotifications()) {
                if (TAG.equals(notification.getTag())) manager.cancel(TAG, notification.getId());
            }
        }
    }
}
