package com.medicine.service.admin;

import com.medicine.api.dto.assessment.SatisfactionSurveyDTO;
import com.medicine.api.dto.helporder.HelpOrderCloseRequest;
import com.medicine.api.dto.helporder.HelpOrderDTO;
import com.medicine.api.dto.helporder.HelpOrderDoctorDecisionRequest;
import com.medicine.api.dto.helporder.HelpOrderEscalateRequest;
import com.medicine.api.dto.helporder.HelpOrderRejectRequest;
import com.medicine.api.dto.helporder.HelpOrderReplyRequest;
import com.medicine.common.exception.BusinessException;
import com.medicine.domain.identity.AppAccount;
import com.medicine.domain.identity.DoctorProfile;
import com.medicine.domain.identity.Patient;
import com.medicine.domain.identity.PharmacistProfile;
import com.medicine.service.app.AppAssessmentService;
import com.medicine.service.app.AppHelpOrderService;
import com.medicine.service.auth.AppPatientService;
import com.medicine.service.auth.JwtClaims;
import com.medicine.service.auth.ProfessionalIdentityService;
import com.medicine.service.helporder.HelpOrderServicePolicy;
import com.medicine.service.helporder.HelpOrderVoiceTranscriptionService;
import com.medicine.service.notification.AdminNotificationRealtimeService;
import com.medicine.service.notification.AppNotificationRealtimeService;
import com.medicine.service.notification.NotificationDispatchService.DispatchResult;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.flyway.FlywayMigrationStrategy;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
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

@EnabledIfEnvironmentVariable(named = "WORK_ORDER_18_MYSQL_PORT", matches = "24631|24636")
@SpringBootTest
@ActiveProfiles("local")
@Import(HelpOrderBoundaryMySqlTest.MigrationFixture.class)
class HelpOrderBoundaryMySqlTest {
    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        String port = System.getenv("WORK_ORDER_18_MYSQL_PORT");
        for (String source : List.of("medicine.datasource", "medicine.legacy-auth-datasource")) {
            registry.add(source + ".url", () -> "jdbc:mysql://127.0.0.1:" + port
                    + "/workorder18?allowPublicKeyRetrieval=true&useSSL=false");
            registry.add(source + ".username", () -> "root");
            registry.add(source + ".password", () -> "");
        }
    }

    @TestConfiguration
    static class MigrationFixture {
        @Bean
        FlywayMigrationStrategy migrateWithLegacyRows() {
            return flyway -> {
                JdbcTemplate jdbc = new JdbcTemplate(flyway.getConfiguration().getDataSource());
                if (flyway.info().current() == null || flyway.info().current().getVersion().getVersion().compareTo("20") < 0) {
                    Flyway.configure().configuration(flyway.getConfiguration()).target("19").load().migrate();
                    jdbc.update("""
                            INSERT INTO patient (hospital_patient_id, mobile, name, tenant_id, create_time, update_time)
                            VALUES ('wo18-migration', '13900000001', 'Migration patient', 1, UTC_TIMESTAMP(), UTC_TIMESTAMP())
                            """);
                    long patient = jdbc.queryForObject("SELECT id FROM patient WHERE hospital_patient_id='wo18-migration'", Long.class);
                    jdbc.update("""
                            INSERT INTO help_order (order_no,patient_id,submitted_by_type,submitted_by_id,category,title,description,status,
                                priority,requires_offline_emergency, first_responded_at,service_notice,create_time,update_time,tenant_id)
                            VALUES ('M-CLAIM',?,'PATIENT',1,'OTHER','Claim only','','PHARMACIST_IN_PROGRESS','URGENT',0,
                                '2026-12-14 01:00:00','untrusted','2026-12-14 00:00:00','2026-12-14 01:00:00',1),
                                ('M-CLOSED',?,'PATIENT',1,'OTHER','Closed with decision','','CLOSED','NORMAL',0,
                                '2026-12-14 01:00:00','untrusted','2026-12-14 00:00:00','2026-12-14 03:00:00',1),
                                ('M-EMERGENCY',?,'PATIENT',1,'OTHER','Offline emergency','','SUBMITTED','NORMAL',1,
                                NULL,NULL,'2026-12-14 00:00:00','2026-12-14 00:00:00',1)
                            """, patient, patient, patient);
                    jdbc.update("""
                            INSERT INTO help_order_event (help_order_id,event_type,operator_type,operator_id,to_status,content,create_time,update_time,tenant_id)
                            SELECT id, 'ASSIGNED','PHARMACIST',21,'PHARMACIST_IN_PROGRESS','claim',
                                   '2026-12-14 01:00:00','2026-12-14 01:00:00',1
                            FROM help_order WHERE order_no IN ('M-CLAIM','M-CLOSED')
                            UNION ALL
                            SELECT id,'ESCALATED_TO_DOCTOR','PHARMACIST',21,'WAITING_DOCTOR','escalated',
                                   '2026-12-14 02:00:00','2026-12-14 02:00:00',1
                            FROM help_order WHERE order_no='M-CLOSED'
                            UNION ALL
                            SELECT id,'DOCTOR_DECISION','DOCTOR',11,'CLOSED','recorded outcome',
                                   '2026-12-14 03:00:00','2026-12-14 03:00:00',1
                            FROM help_order WHERE order_no='M-CLOSED'
                            """);
                }
                flyway.migrate();
            };
        }
    }

    @Autowired AdminHelpOrderService admin;
    @Autowired AppHelpOrderService app;
    @Autowired AppAssessmentService assessment;
    @Autowired HelpOrderVoiceTranscriptionService voice;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    @MockBean ProfessionalIdentityService identity;
    @MockBean AppPatientService appPatient;
    @MockBean AppNotificationRealtimeService appRealtime;
    @MockBean AdminNotificationRealtimeService adminRealtime;

    private final JwtClaims doctor = claims(11L);
    private final JwtClaims pharmacist = claims(21L);
    private final JwtClaims otherPharmacist = claims(22L);
    private Long patientId;

    @BeforeEach
    void setup() {
        jdbc.update("""
                INSERT INTO doctor_profile (id, system_user_id, real_name, tenant_id, create_time, update_time)
                VALUES (11, 11, 'Simulated doctor', 1, UTC_TIMESTAMP(), UTC_TIMESTAMP())
                ON DUPLICATE KEY UPDATE id = id
                """);
        String key = UUID.randomUUID().toString();
        jdbc.update("""
                INSERT INTO patient (hospital_patient_id,mobile,name,tenant_id,bound_by_pharmacist_id,create_time,update_time)
                VALUES (?, '13900000002', 'Simulated patient', 1, 21, UTC_TIMESTAMP(), UTC_TIMESTAMP())
                """, key);
        patientId = jdbc.queryForObject("SELECT id FROM patient WHERE hospital_patient_id=?", Long.class, key);
        Patient patient = new Patient();
        patient.setId(patientId);
        patient.setTenantId(1L);
        patient.setBoundByPharmacistId(21L);
        mockAccess("patient", 501L, patient, "PATIENT");
        mockAccess("family", 502L, patient, "FAMILY");
        DoctorProfile doctorProfile = new DoctorProfile();
        doctorProfile.setId(11L);
        when(identity.isDoctor(doctor)).thenReturn(true);
        when(identity.getOrCreateDoctorProfile(doctor)).thenReturn(doctorProfile);
        mockPharmacist(pharmacist);
        mockPharmacist(otherPharmacist);
        when(appRealtime.dispatch(any())).thenReturn(DispatchResult.failed("NO_ACTIVE_SESSION", "Socket unavailable"));
        when(adminRealtime.dispatch(any())).thenReturn(DispatchResult.sent());
    }

    @Test
    void migratesOnlyEventBackedHistoricalResponsesAndKeepsLegacyPriority() {
        assertThat(jdbc.queryForObject("SELECT MAX(CAST(version AS UNSIGNED)) FROM flyway_schema_history WHERE success", Integer.class))
                .isEqualTo(20);
        var claim = jdbc.queryForMap("SELECT * FROM help_order WHERE order_no='M-CLAIM'");
        assertThat(claim).containsEntry("priority", "URGENT").containsEntry("pharmacist_first_responded_at", null)
                .containsEntry("pharmacist_response_due_at", null).containsEntry("resolution_note", null);
        var closed = jdbc.queryForMap("SELECT * FROM help_order WHERE order_no='M-CLOSED'");
        assertThat(closed).containsEntry("resolution_note", "recorded outcome").containsEntry("doctor_response_due_at", null);
        assertThat(closed.get("pharmacist_first_responded_at").toString().replace('T', ' ')).startsWith("2026-12-14 02:00");
        assertThat(closed.get("doctor_first_responded_at").toString().replace('T', ' ')).startsWith("2026-12-14 03:00");
        assertThat(jdbc.queryForObject("SELECT priority FROM help_order WHERE order_no='M-EMERGENCY'", String.class)).isEqualTo("URGENT");
    }

    @Test
    void emergencySubmissionAndLegacyActionsAreReadOnlyForBothAppParticipants() {
        long id = create("family", true).getId();
        var detail = app.getDetail("patient", id);
        assertThat(detail.getSubmittedByType()).isEqualTo("FAMILY");
        assertThat(detail.getPriority()).isEqualTo("URGENT");
        assertThat(detail.getServiceNotice()).contains("120");
        assertThat(detail.getPharmacistResponseDueAt()).isNull();
        assertThat(admin.getDetail(pharmacist, id).getCanArchiveEmergency()).isTrue();
        expectCode(() -> admin.getDetail(otherPharmacist, id), 40010);
        var reply = new HelpOrderReplyRequest();
        reply.setContent("synthetic reply");
        for (Runnable write : List.<Runnable>of(
                () -> app.reply("patient", id, reply), () -> app.reply("family", id, reply),
                () -> admin.claim(pharmacist, id), () -> admin.reply(pharmacist, id, reply),
                () -> admin.escalate(pharmacist, id, new HelpOrderEscalateRequest()),
                () -> admin.reject(pharmacist, id, new HelpOrderRejectRequest()),
                () -> admin.close(pharmacist, id, new HelpOrderCloseRequest()),
                () -> voice.transcribeForApp("family", id, 1L),
                () -> voice.transcribeForAdmin(pharmacist, id, 1L))) {
            expectCode(write, 40037);
        }
        expectCode(() -> admin.archiveEmergency(otherPharmacist, id), 40010);
        expectCode(() -> admin.archiveEmergency(doctor, id), 40029);
        assertThat(events(id)).containsExactly("SUBMITTED");
        assertThat(notifications(id)).containsExactly("HELP_ORDER_SUBMITTED");
        assertThatThrownBy(() -> {
            HelpOrderDTO request = request(true);
            request.setCategory(" New_Medication_Review ");
            app.create("patient", request);
        }).isInstanceOf(BusinessException.class).hasMessage("HELP_ORDER_CATEGORY_RESERVED");
    }

    @Test
    void archivesLegacyEscalationExactlyOnceAndRejectsSurveys() throws Exception {
        long id = create("patient", true).getId();
        jdbc.update("""
                UPDATE help_order SET status='WAITING_DOCTOR', current_handler_type='DOCTOR', current_handler_id=11,
                    assigned_doctor_id=11 WHERE id=?
                """, id);
        var decision = decision();
        var reply = new HelpOrderReplyRequest();
        reply.setContent("synthetic reply");
        assertThat(admin.getDetail(doctor, id).getCanArchiveEmergency()).isFalse();
        expectCode(() -> admin.doctorDecision(doctor, id, decision), 40037);
        expectCode(() -> admin.reply(doctor, id, reply), 40037);
        assertThat(admin.getDetail(pharmacist, id).getCanArchiveEmergency()).isTrue();

        var start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var attempts = java.util.stream.IntStream.range(0, 2)
                    .mapToObj(index -> executor.submit(() -> {
                        start.await();
                        return admin.archiveEmergency(pharmacist, id);
                    })).toList();
            start.countDown();
            for (var result : attempts) assertThat(result.get(10, TimeUnit.SECONDS).getStatus()).isEqualTo("CLOSED");
        } finally {
            executor.shutdownNow();
        }
        assertThat(events(id)).containsExactly("SUBMITTED", "EMERGENCY_ARCHIVED");
        var archiveEvents = admin.getDetail(pharmacist, id).getEvents();
        var event = archiveEvents.get(archiveEvents.size() - 1);
        assertThat(event.getOperatorId()).isEqualTo(21L);
        assertThat(event.getEventAt()).isNotBlank();
        assertThat(event.getContent()).contains("120", "勿等待");
        assertThat(event.getFromStatus()).isEqualTo("WAITING_DOCTOR");
        assertThat(admin.getDetail(doctor, id).getStatus()).isEqualTo("CLOSED");
        assertThat(notifications(id)).containsExactly("HELP_ORDER_SUBMITTED", "HELP_ORDER_EMERGENCY_ARCHIVED");
        assertThat(jdbc.queryForMap("SELECT channel, delivery_status, payload_json FROM notification_log WHERE business_type='HELP_ORDER_EMERGENCY_ARCHIVED' AND business_id=?", id))
                .containsEntry("channel", "IN_APP").containsEntry("delivery_status", "SENT")
                .extractingByKey("payload_json").asString().doesNotContain("surveyRequired");
        var survey = new SatisfactionSurveyDTO();
        survey.setHelpOrderId(id);
        survey.setRating(5);
        expectCode(() -> assessment.submitSatisfaction("patient", survey), 40028);
    }

    @Test
    void rollbackDoesNotPersistArchiveOrDispatchItsNotification() {
        long id = create("patient", true).getId();
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            assertThat(admin.archiveEmergency(pharmacist, id).getStatus()).isEqualTo("CLOSED");
            verifyNoInteractions(appRealtime);
            status.setRollbackOnly();
        });
        assertThat(app.getDetail("patient", id).getStatus()).isEqualTo("SUBMITTED");
        assertThat(events(id)).containsExactly("SUBMITTED");
        assertThat(notifications(id)).containsExactly("HELP_ORDER_SUBMITTED");
        verifyNoInteractions(appRealtime);
    }

    @Test
    void unassignedEmergencyHasExactlyOneWinnerWhenTwoPharmacistsArchive() throws Exception {
        long id = create("patient", true).getId();
        jdbc.update("UPDATE help_order SET responsible_pharmacist_id=NULL WHERE id=?", id);

        assertThat(race(() -> actionCode(() -> admin.archiveEmergency(pharmacist, id)),
                () -> actionCode(() -> admin.archiveEmergency(otherPharmacist, id)))).containsExactlyInAnyOrder(200, 40010);

        Long winner = jdbc.queryForObject("SELECT responsible_pharmacist_id FROM help_order WHERE id=?", Long.class, id);
        assertThat(winner).isIn(21L, 22L);
        assertThat(jdbc.queryForObject("SELECT operator_id FROM help_order_event WHERE help_order_id=? AND event_type='EMERGENCY_ARCHIVED'",
                Long.class, id)).isEqualTo(winner);
        assertThat(events(id)).containsExactly("SUBMITTED", "EMERGENCY_ARCHIVED");
        assertThat(notifications(id)).containsExactly("HELP_ORDER_SUBMITTED", "HELP_ORDER_EMERGENCY_ARCHIVED");
    }

    @Test
    void onlyArchiveCanWriteWhenRacingWithOrdinaryReply() throws Exception {
        long id = create("patient", true).getId();
        HelpOrderReplyRequest reply = new HelpOrderReplyRequest();
        reply.setContent("synthetic late reply");

        assertThat(race(() -> actionCode(() -> admin.archiveEmergency(pharmacist, id)),
                () -> actionCode(() -> admin.reply(pharmacist, id, reply)))).containsExactly(200, 40037);

        assertThat(app.getDetail("patient", id).getStatus()).isEqualTo("CLOSED");
        assertThat(events(id)).containsExactly("SUBMITTED", "EMERGENCY_ARCHIVED");
        assertThat(notifications(id)).containsExactly("HELP_ORDER_SUBMITTED", "HELP_ORDER_EMERGENCY_ARCHIVED");
    }

    @Test
    void runningClockStartsAtSubmissionAndDoctorClockStartsAtEscalation() {
        var created = create("patient", false);
        long id = created.getId();
        assertThat(created.getPriority()).isEqualTo("NORMAL");
        assertThat(created.getServiceNotice()).isNotEqualTo("untrusted");
        LocalDateTime createdUtc = LocalDateTime.ofInstant(Instant.parse(created.getCreatedAt()), ZoneOffset.UTC);
        assertThat(created.getSubmittedOutsideServiceHours()).isEqualTo(!HelpOrderServicePolicy.serviceWindow(createdUtc).open());
        assertThat(Instant.parse(created.getPharmacistResponseDueAt())).isAfter(Instant.parse(created.getCreatedAt()));
        assertThat(created.getDoctorResponseDueAt()).isNull();
        assertThat(notifications(id)).containsExactly("HELP_ORDER_SUBMITTED");
        expectCode(() -> admin.archiveEmergency(pharmacist, id), 40011);
        var claimed = admin.claim(pharmacist, id);
        assertThat(claimed.getFirstRespondedAt()).isNull();
        assertThat(claimed.getPharmacistFirstRespondedAt()).isNull();
        HelpOrderEscalateRequest escalation = new HelpOrderEscalateRequest();
        escalation.setDoctorId(11L);
        var escalated = admin.escalate(pharmacist, id, escalation);
        assertThat(escalated.getPharmacistFirstRespondedAt()).isNotNull();
        assertThat(escalated.getDoctorFirstRespondedAt()).isNull();
        assertThat(Instant.parse(escalated.getDoctorResponseDueAt())).isAfter(Instant.parse(escalated.getPharmacistFirstRespondedAt()));
        assertThat(admin.getDetail(doctor, id).getDoctorResponseDueAt()).isEqualTo(escalated.getDoctorResponseDueAt());
        var closed = admin.doctorDecision(doctor, id, decision());
        assertThat(closed.getDoctorFirstRespondedAt()).isNotBlank();
        assertThat(closed.getResolutionNote()).isEqualTo("synthetic outcome");
        assertThat(closed.getServiceNotice()).isEqualTo(created.getServiceNotice());
        assertThat(closed.getPharmacistFirstRespondedAt()).isEqualTo(escalated.getPharmacistFirstRespondedAt());
        assertThat(closed.getDoctorResponseDueAt()).isEqualTo(escalated.getDoctorResponseDueAt());
        assertThat(notifications(id)).contains("HELP_ORDER_DOCTOR_DECISION");
        assertThat(admin.list(pharmacist, "CLOSED", 1, 200).getList())
                .filteredOn(row -> row.getId().equals(id)).singleElement()
                .satisfies(row -> assertThat(row.getDoctorFirstRespondedAt()).isEqualTo(closed.getDoctorFirstRespondedAt()));
    }

    private HelpOrderDTO create(String subject, boolean emergency) {
        return app.create(subject, request(emergency));
    }

    private HelpOrderDTO request(boolean emergency) {
        HelpOrderDTO request = new HelpOrderDTO();
        request.setCategory("OTHER");
        request.setTitle("Simulated stage 1.8 request");
        request.setPriority(emergency ? "NORMAL" : "URGENT");
        request.setServiceNotice("untrusted");
        request.setRequiresOfflineEmergency(emergency);
        return request;
    }

    private HelpOrderDoctorDecisionRequest decision() {
        HelpOrderDoctorDecisionRequest decision = new HelpOrderDoctorDecisionRequest();
        decision.setDecisionResult("ADOPTED");
        decision.setContent("synthetic outcome");
        return decision;
    }

    private void mockAccess(String subject, long id, Patient patient, String role) {
        AppAccount account = new AppAccount();
        account.setId(id);
        account.setTenantId(1L);
        when(appPatient.requireAccessContext(subject))
                .thenReturn(new AppPatientService.AccessContext(account, patient, role, null));
    }

    private void mockPharmacist(JwtClaims claims) {
        PharmacistProfile profile = new PharmacistProfile();
        profile.setId(claims.getUserId());
        when(identity.isPharmacist(claims)).thenReturn(true);
        when(identity.getOrCreatePharmacistProfile(claims)).thenReturn(profile);
    }

    private static JwtClaims claims(long user) {
        JwtClaims claims = new JwtClaims();
        claims.setTenantId(1L);
        claims.setUserId(user);
        return claims;
    }

    private static void expectCode(Runnable operation, int code) {
        assertThatThrownBy(operation::run).isInstanceOfSatisfying(BusinessException.class,
                error -> assertThat(error.getCode()).isEqualTo(code));
    }

    private static int actionCode(Runnable operation) {
        try {
            operation.run();
            return 200;
        } catch (BusinessException error) {
            return error.getCode();
        }
    }

    private static List<Integer> race(IntSupplier first, IntSupplier second) throws Exception {
        var executor = Executors.newFixedThreadPool(2);
        var ready = new CountDownLatch(2);
        try {
            var work = List.of(first, second).stream().map(operation -> executor.submit(() -> {
                ready.countDown();
                if (!ready.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("Race did not start");
                return operation.getAsInt();
            })).toList();
            return List.of(work.get(0).get(10, TimeUnit.SECONDS), work.get(1).get(10, TimeUnit.SECONDS));
        } finally {
            executor.shutdownNow();
        }
    }

    private List<String> events(long id) {
        return jdbc.queryForList("SELECT event_type FROM help_order_event WHERE help_order_id=? ORDER BY id", String.class, id);
    }

    private List<String> notifications(long id) {
        return jdbc.queryForList("SELECT business_type FROM notification_log WHERE business_id=? ORDER BY id", String.class, id);
    }
}
