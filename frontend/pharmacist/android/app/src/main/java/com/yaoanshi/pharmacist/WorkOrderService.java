package com.yaoanshi.pharmacist;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.RingtoneManager;
import android.os.IBinder;
import androidx.core.app.NotificationCompat;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;

public class WorkOrderService extends Service {
    private static final String STATUS_CHANNEL = "receiving-status";
    private static final String MESSAGE_CHANNEL = "workorder-messages";
    private static final int STATUS_ID = 1;
    private static final int SUMMARY_ID = 2;
    static volatile String connectionStatus = "stopped";
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor();
    private final NativeSession session = NativeSession.INSTANCE;
    private NotificationManager manager;
    private WebSocket socket;
    private NotificationPolicy policy = new NotificationPolicy();
    private long generation = -1;
    private long connectionEpoch;
    private long anchor = -1;
    private boolean connectedBefore;
    private boolean reconnectScheduled;

    @Override public void onCreate() {
        super.onCreate();
        manager = getSystemService(NotificationManager.class);
        NotificationChannel status = new NotificationChannel(STATUS_CHANNEL, "工单接收状态", NotificationManager.IMPORTANCE_LOW);
        status.setSound(null, null); status.enableVibration(false);
        manager.createNotificationChannel(status);
        NotificationChannel messages = new NotificationChannel(MESSAGE_CHANNEL, "工单新消息", NotificationManager.IMPORTANCE_HIGH);
        messages.enableVibration(true); messages.setVibrationPattern(new long[]{0, 250, 150, 250});
        messages.setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
                new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION).build());
        manager.createNotificationChannel(messages);
        startForeground(STATUS_ID, statusNotification("正在连接工单服务"));
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (!session.active) { stopSelf(); return START_NOT_STICKY; }
        if (generation == session.generation) return START_NOT_STICKY;
        worker.execute(() -> {
            generation = session.generation; anchor = -1; connectedBefore = false;
            policy = new NotificationPolicy(); reconnectScheduled = false;
            connectionEpoch++;
            if (socket != null) socket.cancel();
            socket = null; connect();
        });
        return START_NOT_STICKY;
    }

    private boolean valid() { return session.active && session.generation == generation && !worker.isShutdown(); }

    private void connect() {
        if (!valid()) { stopSelf(); return; }
        reconnectScheduled = false;
        final long epoch = ++connectionEpoch;
        updateStatus("connecting");
        try {
            if (anchor < 0) anchor = session.request("GET", "/admin-api/notifications/inbox", null).getJSONObject("data").getLong("cursor");
            JSONObject ticketResponse = session.request("POST", "/admin-api/notifications/socket-ticket", null);
            String ticket = ticketResponse.getJSONObject("data").getString("ticket");
            if (!valid()) return;
            Request request = new Request.Builder().url(NativeSession.ORIGIN.replace("http://", "ws://")
                    + "/ws/admin-notifications?ticket=" + ticket).build();
            socket = session.client.newWebSocket(request, new WebSocketListener() {
                @Override public void onOpen(WebSocket ws, Response response) { enqueue(() -> {
                    if (epoch != connectionEpoch || !valid()) { ws.cancel(); return; }
                    updateStatus("connected");
                    try { replay(connectedBefore); connectedBefore = true; }
                    catch (Exception ex) { ws.cancel(); retry(epoch); }
                }); }
                @Override public void onMessage(WebSocket ws, String text) { enqueue(() -> {
                    if (epoch != connectionEpoch || !valid()) return;
                    try { receive(new JSONObject(text), true); } catch (Exception ignored) { }
                }); }
                @Override public void onFailure(WebSocket ws, Throwable error, Response response) { enqueue(() -> retry(epoch)); }
                @Override public void onClosed(WebSocket ws, int code, String reason) { enqueue(() -> retry(epoch)); }
                @Override public void onClosing(WebSocket ws, int code, String reason) { ws.close(code, null); }
            });
        } catch (Exception ex) { retry(epoch); }
    }

    private void replay(boolean summarize) throws Exception {
        long cursor = anchor;
        int missed = 0;
        boolean hasMore;
        do {
            JSONObject data = session.request("GET", "/admin-api/notifications/inbox?afterId=" + cursor, null).getJSONObject("data");
            if (!valid()) return;
            JSONArray items = data.getJSONArray("items");
            for (int i = 0; i < items.length(); i++) if (receive(items.getJSONObject(i), !summarize)) missed++;
            cursor = data.getLong("cursor"); hasMore = data.getBoolean("hasMore");
        } while (hasMore && valid());
        if (summarize && missed > 0) {
            manager.notify(SUMMARY_ID, messageNotification("有未处理的新消息", "有 " + missed + " 条新动态，点按查看", 0L));
        }
    }

    private boolean receive(JSONObject event, boolean alert) throws Exception {
        long id = event.optLong("notificationId");
        String type = event.optString("businessType");
        if (!policy.firstDelivery(id, type)) return false;
        long orderId = event.optLong("businessId");
        // Only event metadata crosses the bridge; notification text never contains patient data.
        JSONObject metadata = new JSONObject().put("notificationId", id).put("businessId", orderId).put("businessType", type);
        PharmacistNativePlugin.publish("notification", metadata);
        boolean shouldAlert = NotificationPolicy.shouldAlert(PharmacistNativePlugin.foreground, PharmacistNativePlugin.visibleOrder, orderId);
        if (alert && shouldAlert) manager.notify(orderNotificationId(orderId), messageNotification(NotificationPolicy.title(type), "点按查看工单", orderId));
        return shouldAlert;
    }

    private void retry(long epoch) {
        if (epoch != connectionEpoch) return;
        if (!valid()) { stopSelf(); return; }
        updateStatus("disconnected");
        if (!reconnectScheduled) {
            reconnectScheduled = true;
            worker.schedule(this::connect, 3, TimeUnit.SECONDS);
        }
    }

    private void enqueue(Runnable action) {
        try { if (!worker.isShutdown()) worker.execute(action); }
        catch (java.util.concurrent.RejectedExecutionException ignored) { }
    }

    private void updateStatus(String status) {
        connectionStatus = status;
        String label = status.equals("connected") ? "正在接收工单" : status.equals("connecting") ? "正在连接工单服务" : "连接中断，正在重连";
        manager.notify(STATUS_ID, statusNotification(label));
        try { PharmacistNativePlugin.publish("connection", new JSONObject().put("status", status)); }
        catch (Exception ignored) { }
    }

    private PendingIntent open(long orderId) {
        Intent intent = new Intent(this, MainActivity.class).putExtra("orderId", orderId)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(this, orderNotificationId(orderId), intent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }
    private Notification statusNotification(String text) {
        return new NotificationCompat.Builder(this, STATUS_CHANNEL).setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("药按时药师端").setContentText(text).setOngoing(true).setOnlyAlertOnce(true)
                .setContentIntent(open(0L)).build();
    }
    private Notification messageNotification(String title, String text, long orderId) {
        return new NotificationCompat.Builder(this, MESSAGE_CHANNEL).setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title).setContentText(text).setAutoCancel(true).setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE).setPriority(NotificationCompat.PRIORITY_HIGH)
                .setContentIntent(open(orderId)).build();
    }
    static int orderNotificationId(long orderId) { return 1000 + (int) (orderId % 1000000000L); }
    @Override public IBinder onBind(Intent intent) { return null; }
    @Override public void onDestroy() {
        connectionStatus = "stopped"; connectionEpoch++;
        if (socket != null) socket.cancel();
        worker.shutdownNow(); manager.cancelAll(); stopForeground(true); super.onDestroy();
    }
}
