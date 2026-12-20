package com.medicine.service.admin;

import com.medicine.api.dto.helporder.HelpOrderCloseRequest;
import com.medicine.api.dto.helporder.HelpOrderDoctorDecisionRequest;
import com.medicine.api.dto.helporder.HelpOrderEscalateRequest;
import com.medicine.api.dto.helporder.HelpOrderRejectRequest;
import com.medicine.api.dto.helporder.HelpOrderReplyRequest;
import com.medicine.common.exception.BusinessException;
import com.medicine.domain.identity.AppAccount;
import com.medicine.domain.identity.DoctorProfile;
import com.medicine.domain.identity.Patient;
import com.medicine.domain.identity.PharmacistProfile;
import com.medicine.service.app.AppHelpOrderService;
import com.medicine.service.auth.AppPatientService;
import com.medicine.service.auth.JwtClaims;
import com.medicine.service.auth.ProfessionalIdentityService;
import com.medicine.service.notification.AdminNotificationRealtimeService;
import com.medicine.service.notification.AppNotificationRealtimeService;
import com.medicine.service.notification.NotificationDispatchService.DispatchResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.IntSupplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@EnabledIfEnvironmentVariable(named = "WORK_ORDER_MYSQL_TEST", matches = "true")
@SpringBootTest(properties = {
        "medicine.datasource.url=jdbc:mysql://127.0.0.1:24621/workorder17?allowPublicKeyRetrieval=true&useSSL=false",
        "medicine.datasource.username=root", "medicine.datasource.password=",
        "medicine.legacy-auth-datasource.url=jdbc:mysql://127.0.0.1:24621/workorder17?allowPublicKeyRetrieval=true&useSSL=false",
        "medicine.legacy-auth-datasource.username=root", "medicine.legacy-auth-datasource.password="
})
@ActiveProfiles("local")
class HelpOrderMySqlTest {
    @Autowired AdminHelpOrderService admin;
    @Autowired AppHelpOrderService app;
    @Autowired PlatformTransactionManager transactions;
    @Autowired JdbcTemplate jdbc;
    @MockBean ProfessionalIdentityService identity;
    @MockBean AppPatientService appPatient;
    @MockBean AppNotificationRealtimeService appRealtime;
    @MockBean AdminNotificationRealtimeService adminRealtime;

    private final JwtClaims doctor = claims();
    private final JwtClaims pharmacist = claims();
    private final JwtClaims otherPharmacist = claims();
    private long patientId;

    @BeforeEach
    void seedPatient() {
        jdbc.update("""
                INSERT INTO doctor_profile (id, system_user_id, real_name, tenant_id, create_time, update_time)
                VALUES (11, 11, 'Simulated doctor', 1, UTC_TIMESTAMP(), UTC_TIMESTAMP())
                ON DUPLICATE KEY UPDATE id = id
                """);
        String key = UUID.randomUUID().toString();
        jdbc.update("""
                INSERT INTO patient (hospital_patient_id,mobile,name,tenant_id,create_time,update_time)
                VALUES (?, '13900000000', 'Simulated patient', 1, NOW(), NOW())
                """, key);
        patientId = jdbc.queryForObject("SELECT id FROM patient WHERE hospital_patient_id=?", Long.class, key);
        Patient patient = new Patient();
        patient.setId(patientId);
        patient.setTenantId(1L);
        AppAccount account = new AppAccount();
        account.setId(patientId);
        account.setTenantId(1L);
        when(appPatient.requireAccessContext("test-subject"))
                .thenReturn(new AppPatientService.AccessContext(account, patient, "PATIENT", null));
        DoctorProfile doctorProfile = new DoctorProfile();
        doctorProfile.setId(11L);
        when(identity.isDoctor(doctor)).thenReturn(true);
        when(identity.getOrCreateDoctorProfile(doctor)).thenReturn(doctorProfile);
        mockPharmacist(pharmacist, 21L);
        mockPharmacist(otherPharmacist, 22L);
        when(appRealtime.dispatch(any())).thenReturn(DispatchResult.failed("NO_ACTIVE_SESSION", "Socket unavailable"));
        when(adminRealtime.dispatch(any())).thenReturn(DispatchResult.failed("OFFLINE", "Socket unavailable"));
    }

    @Test
    void concurrentDoctorDecisionsWriteOneEvent() throws Exception {
        long order = seedOrder("WAITING_DOCTOR");
        assertThat(race(() -> decide(order), () -> decide(order))).containsExactlyInAnyOrder(0, 40011);
        assertThat(status(order)).isEqualTo("CLOSED");
        assertThat(events(order)).containsExactly("DOCTOR_DECISION");
    }

    @Test
    void doctorReplyCannotFollowDecision() throws Exception {
        long order = seedOrder("WAITING_DOCTOR");
        HelpOrderReplyRequest reply = new HelpOrderReplyRequest();
        reply.setContent("Simulated doctor reply");
        List<Integer> results = race(() -> decide(order), () -> code(() -> admin.reply(doctor, order, reply)));
        assertThat(results.get(0)).isZero();
        assertThat(results.get(1)).isIn(0, 40011);
        assertThat(status(order)).isEqualTo("CLOSED");
        if (results.get(1) == 0) {
            assertThat(events(order)).containsExactly("DOCTOR_REPLY", "DOCTOR_DECISION");
        } else {
            assertThat(events(order)).containsExactly("DOCTOR_DECISION");
        }
    }

    @Test
    void patientReplyCannotFollowTerminalEvent() throws Exception {
        long order = seedOrder("WAITING_DOCTOR");
        HelpOrderReplyRequest reply = new HelpOrderReplyRequest();
        reply.setContent("Patient follow-up");
        List<Integer> results = race(() -> decide(order), () -> code(() -> app.reply("test-subject", order, reply)));
        assertThat(results.get(0)).isZero();
        assertThat(results.get(1)).isIn(0, 40011);
        if (results.get(1) == 0) {
            assertThat(events(order)).containsExactly("PATIENT_REPLY", "DOCTOR_DECISION");
        } else {
            assertThat(events(order)).containsExactly("DOCTOR_DECISION");
        }
    }

    @Test
    void competingClaimsAndWinnerRetryWriteOneAssignmentAndUsePollingFallback() throws Exception {
        long order = seedOrder("SUBMITTED");
        List<Integer> results = race(() -> code(() -> admin.claim(pharmacist, order)),
                () -> code(() -> admin.claim(otherPharmacist, order)));
        assertThat(results).containsExactlyInAnyOrder(0, 40010);
        admin.claim(results.get(0) == 0 ? pharmacist : otherPharmacist, order);
        assertThat(events(order)).containsExactly("ASSIGNED");
        assertThat(jdbc.queryForList("SELECT CONCAT(channel, ':', delivery_status) FROM notification_log WHERE business_id=? AND business_type='HELP_ORDER_CLAIMED'", String.class, order))
                .containsExactly("IN_APP:SENT");
    }

    @Test
    void escalationAndClosureCannotBothSucceed() throws Exception {
        long order = seedOrder("SUBMITTED");
        admin.claim(pharmacist, order);
        HelpOrderEscalateRequest escalation = new HelpOrderEscalateRequest();
        escalation.setDoctorId(11L);
        List<Integer> results = race(() -> code(() -> admin.escalate(pharmacist, order, escalation)),
                () -> code(() -> admin.close(pharmacist, order, new HelpOrderCloseRequest())));
        if (results.get(0) == 0) {
            assertThat(results.get(1)).isEqualTo(40010);
            assertThat(status(order)).isEqualTo("WAITING_DOCTOR");
            assertThat(events(order)).containsExactly("ASSIGNED", "ESCALATED_TO_DOCTOR");
        } else {
            assertThat(results).containsExactly(40011, 0);
            assertThat(status(order)).isEqualTo("CLOSED");
            assertThat(events(order)).containsExactly("ASSIGNED", "CLOSED");
        }
    }

    @Test
    void pharmacistReplyCannotFollowRejection() throws Exception {
        long order = seedOrder("SUBMITTED");
        admin.claim(pharmacist, order);
        HelpOrderReplyRequest reply = new HelpOrderReplyRequest();
        reply.setContent("Simulated reply");
        HelpOrderRejectRequest rejection = new HelpOrderRejectRequest();
        rejection.setReason("Simulated rejection");
        List<Integer> results = race(() -> code(() -> admin.reject(pharmacist, order, rejection)),
                () -> code(() -> admin.reply(pharmacist, order, reply)));
        assertThat(results.get(0)).isZero();
        assertThat(results.get(1)).isIn(0, 40011);
        assertThat(status(order)).isEqualTo("REJECTED");
        if (results.get(1) == 0) {
            assertThat(events(order)).containsExactly("ASSIGNED", "PHARMACIST_REPLY", "REJECTED");
        } else {
            assertThat(events(order)).containsExactly("ASSIGNED", "REJECTED");
        }
    }

    @Test
    void rollbackRemovesStateEventAndNotificationWithoutPush() {
        long order = seedOrder("SUBMITTED");
        assertThatThrownBy(() -> new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            admin.claim(pharmacist, order);
            verifyNoInteractions(appRealtime, adminRealtime);
            throw new IllegalStateException("Injected failure after notification insert");
        })).isInstanceOf(IllegalStateException.class)
                .hasMessage("Injected failure after notification insert");
        assertThat(status(order)).isEqualTo("SUBMITTED");
        assertThat(events(order)).isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM notification_log WHERE business_id=? AND business_type='HELP_ORDER_CLAIMED'", Integer.class, order)).isZero();
        verifyNoInteractions(appRealtime, adminRealtime);
    }

    @Test
    void eventInsertFailureRollsBackDoctorDecision() {
        long order = seedOrder("WAITING_DOCTOR");
        jdbc.execute("""
                CREATE TRIGGER workorder17_reject_test_event BEFORE INSERT ON help_order_event
                FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Simulated event insert failure'
                """);
        try {
            assertThatThrownBy(() -> decide(order)).hasStackTraceContaining("Simulated event insert failure");
            assertThat(status(order)).isEqualTo("WAITING_DOCTOR");
            assertThat(events(order)).isEmpty();
            verifyNoInteractions(appRealtime, adminRealtime);
        } finally {
            jdbc.execute("DROP TRIGGER workorder17_reject_test_event");
        }
    }

    private long seedOrder(String status) {
        String orderNo = UUID.randomUUID().toString().replace("-", "");
        jdbc.update("""
                INSERT INTO help_order (order_no,patient_id,submitted_by_type,submitted_by_id,category,title,
                 description,status,current_handler_type,responsible_pharmacist_id,tenant_id,create_time,update_time)
                VALUES (?,?, 'PATIENT',?, 'OTHER','Work order test','Simulated data',?,?,?,1,NOW(),NOW())
                """, orderNo, patientId, patientId, status, "SUBMITTED".equals(status) ? null : "DOCTOR",
                "SUBMITTED".equals(status) ? null : 21L);
        return jdbc.queryForObject("SELECT id FROM help_order WHERE order_no=?", Long.class, orderNo);
    }

    private String status(long order) {
        return jdbc.queryForObject("SELECT status FROM help_order WHERE id=?", String.class, order);
    }

    private List<String> events(long order) {
        return jdbc.queryForList("SELECT event_type FROM help_order_event WHERE help_order_id=? ORDER BY id", String.class, order);
    }

    private int decide(long order) {
        HelpOrderDoctorDecisionRequest request = new HelpOrderDoctorDecisionRequest();
        request.setDecisionResult("ADOPTED");
        request.setContent("Simulated decision");
        return code(() -> admin.doctorDecision(doctor, order, request));
    }

    private void mockPharmacist(JwtClaims claims, long id) {
        PharmacistProfile profile = new PharmacistProfile();
        profile.setId(id);
        when(identity.isPharmacist(claims)).thenReturn(true);
        when(identity.getOrCreatePharmacistProfile(claims)).thenReturn(profile);
    }

    private static JwtClaims claims() {
        JwtClaims claims = new JwtClaims();
        claims.setTenantId(1L);
        return claims;
    }

    private static int code(Runnable action) {
        try {
            action.run();
            return 0;
        } catch (BusinessException exception) {
            return exception.getCode();
        }
    }

    private static List<Integer> race(IntSupplier first, IntSupplier second) throws Exception {
        var executor = Executors.newFixedThreadPool(2);
        var ready = new CountDownLatch(2);
        try {
            var one = executor.submit(() -> startTogether(ready, first));
            var two = executor.submit(() -> startTogether(ready, second));
            return List.of(one.get(15, TimeUnit.SECONDS), two.get(15, TimeUnit.SECONDS));
        } finally {
            executor.shutdownNow();
        }
    }

    private static int startTogether(CountDownLatch ready, IntSupplier action) throws InterruptedException {
        ready.countDown();
        if (!ready.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("Concurrent caller did not start");
        return action.getAsInt();
    }
}
