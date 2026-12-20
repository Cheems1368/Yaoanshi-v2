package com.medicine.service.notification;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.medicine.domain.notification.NotificationLog;
import com.medicine.repository.identity.PatientFamilyBindingMapper;
import com.medicine.repository.notification.NotificationLogMapper;
import org.springframework.stereotype.Service;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.io.IOException;
import java.time.ZoneOffset;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class AppNotificationRealtimeService {

    private final PatientFamilyBindingMapper familyBindings;
    private final NotificationLogMapper notifications;
    private final ObjectMapper objectMapper;
    private final Map<String, Subscription> sessionSubscriptions = new ConcurrentHashMap<>();
    private final Map<Subscription, Set<WebSocketSession>> subscriptions = new ConcurrentHashMap<>();

    public AppNotificationRealtimeService(ObjectMapper objectMapper, PatientFamilyBindingMapper familyBindings,
                                          NotificationLogMapper notifications) {
        this.objectMapper = objectMapper;
        this.familyBindings = familyBindings;
        this.notifications = notifications;
    }

    public void register(WebSocketSession session, Long tenantId, Long accountId) {
        Subscription subscription = new Subscription(tenantId, accountId);
        sessionSubscriptions.put(session.getId(), subscription);
        subscriptions.compute(subscription, (key, sessions) -> {
            Set<WebSocketSession> current = sessions == null ? ConcurrentHashMap.newKeySet() : sessions;
            current.add(session);
            return current;
        });
    }

    public void unregister(WebSocketSession session) {
        if (session == null) {
            return;
        }
        Subscription subscription = sessionSubscriptions.remove(session.getId());
        if (subscription == null) {
            return;
        }
        subscriptions.computeIfPresent(subscription, (key, sessions) -> {
            sessions.remove(session);
            return sessions.isEmpty() ? null : sessions;
        });
    }

    public NotificationDispatchService.DispatchResult dispatch(NotificationLog log) {
        Set<WebSocketSession> targets = resolveTargets(log);
        if (targets == null || targets.isEmpty()) {
            return NotificationDispatchService.DispatchResult.failed("NO_ACTIVE_SESSION", "No active WebSocket session");
        }

        String message;
        try {
            message = objectMapper.writeValueAsString(Map.of(
                    "id", log.getId(),
                    "notificationId", log.getId(),
                    "businessType", safe(log.getBusinessType()),
                    "businessId", log.getBusinessId(),
                    "targetType", safe(log.getTargetType()),
                    "payload", parsePayload(log.getPayloadJson()),
                    "createdAt", log.getCreateTime() == null ? null : log.getCreateTime().toInstant(ZoneOffset.UTC).toString()
            ));
        } catch (Exception ex) {
            return NotificationDispatchService.DispatchResult.failed("PAYLOAD_SERIALIZE_FAILED", ex.getMessage());
        }

        int delivered = 0;
        for (WebSocketSession session : targets) {
            if (session == null || !session.isOpen()) {
                continue;
            }
            try {
                session.sendMessage(new TextMessage(message));
                delivered++;
            } catch (IOException ex) {
                unregister(session);
                try {
                    session.close();
                } catch (IOException ignored) {
                }
            }
        }
        if (delivered > 0) {
            return NotificationDispatchService.DispatchResult.sent();
        }
        return NotificationDispatchService.DispatchResult.failed("SOCKET_SEND_FAILED", "All WebSocket sessions failed");
    }

    private Set<WebSocketSession> resolveTargets(NotificationLog log) {
        if (log == null || log.getTenantId() == null || log.getTargetId() == null || log.getTargetId() <= 0) {
            return Set.of();
        }
        if ("PATIENT".equals(log.getTargetType())) {
            Set<WebSocketSession> matches = new LinkedHashSet<>();
            for (Long accountId : familyBindings.notificationRecipients(log.getTenantId(), log.getTargetId())) {
                Set<WebSocketSession> current = subscriptions.get(new Subscription(log.getTenantId(), accountId));
                if (current != null) matches.addAll(current);
            }
            return matches;
        }
        if (!"APP_ACCOUNT".equals(log.getTargetType())) {
            return Set.of();
        }
        if (!notifications.visibleToAppAccount(log.getTenantId(), log.getTargetId(), log.getId())) {
            return Set.of();
        }
        return subscriptions.get(new Subscription(log.getTenantId(), log.getTargetId()));
    }

    private Object parsePayload(String payloadJson) {
        if (payloadJson == null || payloadJson.isBlank()) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(payloadJson, new TypeReference<Object>() {
            });
        } catch (Exception ex) {
            return Map.of("raw", payloadJson);
        }
    }

    private String safe(String value) {
        return value == null ? "" : value;
    }

    private record Subscription(Long tenantId, Long accountId) {}
}
