package com.medicine.service.app;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.medicine.api.dto.ddi.AppDdiAlert;
import com.medicine.api.dto.ddi.AppDdiScreenResult;
import com.medicine.config.JwtProperties;
import com.medicine.domain.helporder.HelpOrder;
import com.medicine.domain.identity.Patient;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class AppSelfReportedMedicationServiceTest {
    private final AppDdiScreeningService ddi = mock(AppDdiScreeningService.class);
    private final JwtProperties jwt = new JwtProperties();
    private final SelfReportScreening screening = new SelfReportScreening(ddi, null, jwt, new ObjectMapper());
    private final Patient patient = new Patient();
    private final List<String> names = List.of("Alpha", "Beta");

    @Test
    void confirmationBindsPatientBatchAndCurrentAlerts() {
        jwt.setSecret(UUID.randomUUID().toString());
        patient.setId(42L);
        var result = new AppDdiScreenResult();
        var alert = new AppDdiAlert();
        alert.setSeverity("MEDIUM");
        result.setAlerts(List.of(alert));
        screening.issue(patient, names, result);
        var token = result.getConfirmationToken();
        assertThat(screening.confirmed(patient, names, result, token)).isTrue();
        assertThat(screening.confirmed(patient, List.of("Alpha"), result, token)).isFalse();
        patient.setId(43L);
        assertThat(screening.confirmed(patient, names, result, token)).isFalse();
        patient.setId(42L);
        alert.setSeverity("HIGH");
        assertThat(screening.confirmed(patient, names, result, token)).isFalse();
    }

    @Test
    void readTimeoutSurvivesSecondaryRollbackFailure() {
        var failure = new org.springframework.transaction.TransactionSystemException("read rollback failed");
        failure.initApplicationException(new org.springframework.dao.QueryTimeoutException("cancelled"));
        var unexpected = new org.springframework.transaction.TransactionSystemException("unexpected failure");
        when(ddi.screenBatch(1L, patient, names, null)).thenThrow(failure).thenThrow(unexpected);
        assertThat(screening.evaluate(1L, patient, names, null)).isNull();
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> screening.evaluate(1L, patient, names, null))
                .isSameAs(unexpected);
    }

    @Test
    void failedReadIsUnknownUntilSuccessfulRetry() {
        when(ddi.screenBatch(1L, patient, names, null)).thenThrow(new DataAccessResourceFailureException("offline"));
        var order = new HelpOrder();
        var now = LocalDateTime.now();
        screening.apply(order, screening.evaluate(1L, patient, names, null), now);
        assertThat(order.getScreeningStatus()).isEqualTo("PENDING_RECHECK");
        assertThat(order.getScreeningRiskLevel()).isNull();
        var result = new AppDdiScreenResult();
        result.setCards(List.of());
        result.setAlerts(List.of());
        screening.apply(order, result, now);
        assertThat(order.getScreeningRiskLevel()).isEqualTo("NONE");
        var alert = new AppDdiAlert();
        result.setAlerts(List.of(alert));
        for (String severity : List.of("MEDIUM", "HIGH")) {
            alert.setSeverity(severity);
            screening.apply(order, result, now);
            assertThat(order.getScreeningStatus()).isEqualTo("COMPLETED");
            assertThat(order.getScreeningRiskLevel()).isEqualTo(severity);
            assertThat(order.getPriority()).isEqualTo(severity.equals("HIGH") ? "URGENT" : "NORMAL");
        }
    }
}
