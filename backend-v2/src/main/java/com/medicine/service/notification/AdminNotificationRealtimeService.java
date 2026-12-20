package com.medicine.service.notification;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.medicine.domain.helporder.HelpOrder;
import com.medicine.domain.notification.NotificationLog;
import com.medicine.repository.helporder.HelpOrderMapper;
import com.medicine.service.helporder.HelpOrderServicePolicy;
import org.springframework.stereotype.Service;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.io.IOException;
import java.util.LinkedHashSet;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class AdminNotificationRealtimeService {

    private final ObjectMapper objectMapper;
    private final HelpOrderMapper helpOrders;
    private final Map<String, Subscription> sessionSubscriptions = new ConcurrentHashMap<>();
    private final Map<Subscription, Set<WebSocketSession>> subscriptions = new ConcurrentHashMap<>();

    public AdminNotificationRealtimeService(ObjectMapper objectMapper, HelpOrderMapper helpOrders) {
        this.objectMapper = objectMapper;
        this.helpOrders = helpOrders;
    }

    public void register(WebSocketSession session, Long tenantId, String targetType, Long targetId) {
        Subscription subscription = new Subscription(tenantId, targetType, targetId);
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
        if (log == null || log.getTenantId() == null || log.getBusinessId() == null || log.getTargetId() == null) {
            return Set.of();
        }
        HelpOrder order = helpOrders.selectById(log.getTenantId(), log.getBusinessId());
        if (order == null) {
            return Set.of();
        }

        Set<WebSocketSession> matches = new LinkedHashSet<>();
        subscriptions.forEach((subscription, sessions) -> {
            if (subscription.tenantId().equals(log.getTenantId()) && subscription.targetType().equals(log.getTargetType())
                    && (log.getTargetId() == 0L || log.getTargetId().equals(subscription.targetId()))
                    && subscription.canView(order)) {
                matches.addAll(sessions);
            }
        });
        return matches;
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

    private record Subscription(Long tenantId, String targetType, Long targetId) {
        private boolean canView(HelpOrder order) {
            return switch (targetType) {
                case "PHARMACIST" -> HelpOrderServicePolicy.canViewAsPharmacist(order, targetId);
                case "DOCTOR" -> HelpOrderServicePolicy.canViewAsDoctor(order, targetId);
                default -> false;
            };
        }
    }
}
