package com.medicine.service.admin;

import com.medicine.api.dto.notification.NotificationLogDTO;
import com.medicine.common.exception.BusinessException;
import com.medicine.common.model.PageResult;
import com.medicine.domain.identity.PharmacistProfile;
import com.medicine.domain.notification.NotificationLog;
import com.medicine.repository.notification.NotificationLogMapper;
import com.medicine.service.auth.JwtClaims;
import com.medicine.service.auth.ProfessionalIdentityService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AdminNotificationServiceTest {

    @Mock
    private NotificationLogMapper notificationLogMapper;

    @Mock
    private ProfessionalIdentityService professionalIdentityService;

    @InjectMocks
    private AdminNotificationService adminNotificationService;

    @Test
    void shouldNormalizeFiltersAndMapNotificationLogPage() {
        JwtClaims claims = pharmacistClaims();
        claims.setRoles(List.of("tenant_admin"));
        when(professionalIdentityService.getOrCreatePharmacistProfile(claims)).thenReturn(pharmacistProfile());
        when(notificationLogMapper.count(1L, 101L, "HELP_ORDER_SUBMITTED", "FAILED")).thenReturn(1L);
        when(notificationLogMapper.search(1L, 101L, "HELP_ORDER_SUBMITTED", "FAILED", 0, 1)).thenReturn(List.of(notificationLog()));

        PageResult<NotificationLogDTO> result = adminNotificationService.list(claims, "  HELP_ORDER_SUBMITTED  ", " FAILED ", 0, 0);

        assertThat(result.getPageNo()).isEqualTo(1);
        assertThat(result.getPageSize()).isEqualTo(1);
        assertThat(result.getTotal()).isEqualTo(1L);
        assertThat(result.getList()).hasSize(1);
        assertThat(result.getList().get(0).getScheduledAt()).isEqualTo("2026-03-07T10:15:00Z");
        assertThat(result.getList().get(0).getPayloadJson()).isEqualTo("{\"orderNo\":\"HO1\"}");
        verify(notificationLogMapper).count(1L, 101L, "HELP_ORDER_SUBMITTED", "FAILED");
        verify(notificationLogMapper).search(1L, 101L, "HELP_ORDER_SUBMITTED", "FAILED", 0, 1);
    }

    @Test
    void pharmacistCannotUseTenantWideLogList() {
        assertThatThrownBy(() -> adminNotificationService.list(pharmacistClaims(), null, null, 1, 20))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void personalCursorAndPagesUseCurrentTenantAndProfessionalProfile() {
        JwtClaims claims = pharmacistClaims();
        when(professionalIdentityService.isPharmacist(claims)).thenReturn(true);
        when(professionalIdentityService.getOrCreatePharmacistProfile(claims)).thenReturn(pharmacistProfile());
        when(notificationLogMapper.selectLatestPersonalLogId(1L, "PHARMACIST", 101L)).thenReturn(41L);
        NotificationLog first = notificationLog();
        first.setId(42L);
        NotificationLog second = notificationLog();
        second.setId(43L);
        NotificationLog third = notificationLog();
        third.setId(44L);
        when(notificationLogMapper.selectPersonalLogs(1L, "PHARMACIST", 101L, 41L, 3))
                .thenReturn(List.of(first, second, third));

        assertThat(adminNotificationService.baseline(claims).cursor()).isEqualTo(41L);
        AdminNotificationService.PersonalPage page = adminNotificationService.personalLogs(claims, 41L, 2);
        assertThat(page.list()).extracting(NotificationLogDTO::getId).containsExactly(42L, 43L);
        assertThat(page.nextCursor()).isEqualTo(43L);
        assertThat(page.hasMore()).isTrue();
    }

    private JwtClaims pharmacistClaims() {
        JwtClaims claims = new JwtClaims();
        claims.setTenantId(1L);
        claims.setRoles(List.of("pharmacists"));
        claims.setAccountType("PROFESSIONAL");
        return claims;
    }

    private PharmacistProfile pharmacistProfile() {
        PharmacistProfile profile = new PharmacistProfile();
        profile.setId(101L);
        profile.setTenantId(1L);
        return profile;
    }

    private NotificationLog notificationLog() {
        NotificationLog log = new NotificationLog();
        log.setId(55L);
        log.setTargetType("PHARMACIST");
        log.setTargetId(101L);
        log.setChannel("WEBSOCKET");
        log.setBusinessType("HELP_ORDER_SUBMITTED");
        log.setBusinessId(900L);
        log.setScheduledAt(LocalDateTime.of(2026, 3, 7, 10, 15));
        log.setSentAt(LocalDateTime.of(2026, 3, 7, 10, 16));
        log.setDeliveryStatus("FAILED");
        log.setFailureCode("SOCKET_SEND_FAILED");
        log.setFailureReason("All WebSocket sessions failed");
        log.setPayloadJson("{\"orderNo\":\"HO1\"}");
        return log;
    }
}
