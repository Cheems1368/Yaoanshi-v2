package com.medicine.service.notification;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.medicine.domain.notification.NotificationLog;
import com.medicine.repository.identity.PatientFamilyBindingMapper;
import com.medicine.repository.notification.NotificationLogMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AppNotificationRealtimeServiceTest {

    @Mock
    private PatientFamilyBindingMapper bindings;
    @Mock
    private NotificationLogMapper notifications;
    @Mock
    private WebSocketSession family;
    @Mock
    private WebSocketSession otherTenantFamily;

    private AppNotificationRealtimeService realtime;

    @BeforeEach
    void connectFamilySessions() {
        realtime = new AppNotificationRealtimeService(new ObjectMapper(), bindings, notifications);
        when(family.getId()).thenReturn("family");
        when(family.isOpen()).thenReturn(true);
        when(otherTenantFamily.getId()).thenReturn("foreign-family");
        realtime.register(family, 1L, 38L);
        realtime.register(otherTenantFamily, 2L, 38L);
    }

    @Test
    void patientPushStopsAtUnbindForAnAlreadyConnectedCaregiver() throws IOException {
        NotificationLog log = notification("PATIENT", 27L, "HELP_ORDER_REPLY");
        when(bindings.notificationRecipients(1L, 27L)).thenReturn(List.of(38L)).thenReturn(List.of());

        assertThat(realtime.dispatch(log).success()).isTrue();
        assertThat(realtime.dispatch(log).failureCode()).isEqualTo("NO_ACTIVE_SESSION");
        var message = org.mockito.ArgumentCaptor.forClass(TextMessage.class);
        verify(family, times(1)).sendMessage(message.capture());
        assertThat(new ObjectMapper().readTree(message.getValue().getPayload()).path("notificationId").asLong()).isEqualTo(log.getId());
        verify(otherTenantFamily, never()).sendMessage(any(TextMessage.class));
    }

    @Test
    void directFamilyReminderAlsoChecksTheLiveAuthorizationBeforeDispatch() throws IOException {
        NotificationLog log = notification("APP_ACCOUNT", 38L, "MEDICATION_FAMILY_REMINDER");
        when(notifications.visibleToAppAccount(1L, 38L, 90L)).thenReturn(true, false);

        assertThat(realtime.dispatch(log).success()).isTrue();
        assertThat(realtime.dispatch(log).failureCode()).isEqualTo("NO_ACTIVE_SESSION");
        verify(family, times(1)).sendMessage(any(TextMessage.class));
        verify(otherTenantFamily, never()).sendMessage(any(TextMessage.class));
    }

    private NotificationLog notification(String targetType, Long targetId, String businessType) {
        NotificationLog log = new NotificationLog();
        log.setId(90L);
        log.setTenantId(1L);
        log.setTargetType(targetType);
        log.setTargetId(targetId);
        log.setBusinessType(businessType);
        log.setBusinessId(81L);
        log.setCreateTime(LocalDateTime.of(2026, 12, 17, 10, 0));
        return log;
    }
}
