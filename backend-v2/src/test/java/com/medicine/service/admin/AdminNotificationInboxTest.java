package com.medicine.service.admin;

import com.medicine.domain.identity.PharmacistProfile;
import com.medicine.domain.notification.NotificationLog;
import com.medicine.repository.notification.NotificationLogMapper;
import com.medicine.service.auth.JwtClaims;
import com.medicine.service.auth.ProfessionalIdentityService;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class AdminNotificationInboxTest {
    @Test
    void shouldBootstrapSilentlyAndExcludeOrdersNoLongerVisible() {
        NotificationLogMapper mapper = mock(NotificationLogMapper.class);
        ProfessionalIdentityService identity = mock(ProfessionalIdentityService.class);
        AdminHelpOrderService orders = mock(AdminHelpOrderService.class);
        AdminNotificationService service = new AdminNotificationService(mapper, identity, orders);
        JwtClaims claims = new JwtClaims(); claims.setTenantId(1L);
        PharmacistProfile pharmacist = new PharmacistProfile(); pharmacist.setId(7L);
        when(identity.getOrCreatePharmacistProfile(claims)).thenReturn(pharmacist);
        when(mapper.inboxAnchor(1L, 7L)).thenReturn(50L);
        assertThat(service.inbox(claims, null).items()).isEmpty();
        assertThat(service.inbox(claims, null).cursor()).isEqualTo(50);
        NotificationLog own = log(51L, 101L); NotificationLog hidden = log(52L, 102L);
        when(mapper.inbox(1L, 7L, 50L)).thenReturn(List.of(own, hidden));
        when(orders.canView(claims, 101L)).thenReturn(true);
        var result = service.inbox(claims, 50L);
        assertThat(result.items()).hasSize(1);
        assertThat(result.items().get(0).notificationId()).isEqualTo(51);
        assertThat(result.cursor()).isEqualTo(52);
        assertThat(result.hasMore()).isFalse();
    }
    @Test
    void shouldAdvancePastInvisibleRowsWithoutLosingTheNextPage() {
        NotificationLogMapper mapper = mock(NotificationLogMapper.class);
        ProfessionalIdentityService identity = mock(ProfessionalIdentityService.class);
        AdminHelpOrderService orders = mock(AdminHelpOrderService.class);
        AdminNotificationService service = new AdminNotificationService(mapper, identity, orders);
        JwtClaims claims = new JwtClaims(); claims.setTenantId(2L);
        PharmacistProfile pharmacist = new PharmacistProfile(); pharmacist.setId(8L);
        when(identity.getOrCreatePharmacistProfile(claims)).thenReturn(pharmacist);
        when(mapper.inbox(2L, 8L, 0L)).thenReturn(java.util.stream.LongStream.rangeClosed(1, 101).mapToObj(id -> log(id, id)).toList());
        var result = service.inbox(claims, 0L);
        assertThat(result.items()).isEmpty();
        assertThat(result.cursor()).isEqualTo(100);
        assertThat(result.hasMore()).isTrue();
    }

    private NotificationLog log(Long id, Long orderId) {
        NotificationLog log = new NotificationLog(); log.setId(id); log.setBusinessId(orderId);
        log.setBusinessType("HELP_ORDER_SUBMITTED"); return log;
    }
}
