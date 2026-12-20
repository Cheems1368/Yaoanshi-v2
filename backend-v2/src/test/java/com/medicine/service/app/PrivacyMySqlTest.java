package com.medicine.service.app;

import com.medicine.api.dto.helporder.HelpOrderDTO;
import com.medicine.api.dto.identity.AcceptFamilyInvitationRequest;
import com.medicine.api.dto.identity.AppPatientProfileUpdateRequest;
import com.medicine.api.dto.identity.CreateFamilyBindingRequest;
import com.medicine.api.dto.medication.CheckinSubmitRequest;
import com.medicine.common.exception.BusinessException;
import com.medicine.repository.notification.NotificationLogMapper;
import com.medicine.repository.identity.PatientFamilyBindingMapper;
import com.medicine.service.auth.AppPatientService;
import com.medicine.service.auth.JwtTokenService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@EnabledIfEnvironmentVariable(named = "PRIVACY_MYSQL_PORT", matches = "24661|24662")
@SpringBootTest
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ActiveProfiles("local")
class PrivacyMySqlTest {
    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry properties) {
        for (String source : List.of("medicine.datasource", "medicine.legacy-auth-datasource")) {
            properties.add(source + ".url", () -> "jdbc:mysql://127.0.0.1:" + System.getenv("PRIVACY_MYSQL_PORT")
                    + "/privacy11?allowPublicKeyRetrieval=true&useSSL=false");
            properties.add(source + ".username", () -> "root");
            properties.add(source + ".password", () -> "");
        }
        properties.add("medicine.storage.endpoint", () -> "http://127.0.0.1:24663");
        properties.add("medicine.storage.public-endpoint", () -> "http://127.0.0.1:24663");
        properties.add("medicine.storage.bucket", () -> "privacy11");
        properties.add("medicine.storage.access-key", () -> System.getenv("MINIO_ROOT_USER"));
        properties.add("medicine.storage.secret-key", () -> System.getenv("MINIO_ROOT_PASSWORD"));
    }

    @Autowired JdbcTemplate db;
    @Autowired AppPatientService patients;
    @Autowired AppPrescriptionService prescriptions;
    @Autowired AppHelpOrderService orders;
    @Autowired AppMedicationService medication;
    @Autowired AppPatientProfileService profiles;
    @Autowired PlatformTransactionManager transactions;
    @Autowired JwtTokenService tokens;
    @Autowired NotificationLogMapper notifications;
    @Autowired PatientFamilyBindingMapper bindings;
    @Autowired MockMvc mvc;
    private final String prefix = "139" + ThreadLocalRandom.current().nextInt(1000000, 9999999);
    private final String owner = prefix + "1";
    private final String other = prefix + "2";
    private final String family = prefix + "3";
    private long patient;

    @BeforeEach
    void setup() {
        for (String mobile : List.of(owner, other)) {
            db.update("""
                    INSERT INTO app_account(mobile, account_type, tenant_id, create_time, update_time)
                    VALUES (?, 'PATIENT', 1, UTC_TIMESTAMP(), UTC_TIMESTAMP())
                    """, mobile);
            db.update("""
                    INSERT INTO patient(app_account_id, hospital_patient_id, mobile, name, binding_status,
                        bound_by_pharmacist_id, tenant_id, create_time, update_time)
                    SELECT id, ?, mobile, 'Synthetic', 'BOUND', 21, 1, UTC_TIMESTAMP(), UTC_TIMESTAMP()
                    FROM app_account WHERE mobile=? AND tenant_id=1
                    """, UUID.randomUUID().toString(), mobile);
        }
        patient = patients.requireAccessContext(owner).patient().getId();
    }

    private long invite(String subject, String mobile) {
        var invitation = new CreateFamilyBindingRequest();
        invitation.setFamilyMobile(mobile);
        invitation.setFamilyDisplayName("Test care");
        invitation.setRelationshipType("OTHER");
        return patients.createFamilyBinding(subject, invitation).getId();
    }

    private void accept(long binding) {
        var request = new AcceptFamilyInvitationRequest();
        request.setFamilyDisplayName("Care at acceptance");
        request.setRelationshipType("OTHER");
        patients.acceptInvitation(family, binding, request);
    }

    private String app(String subject) {
        return "Bearer " + tokens.generateAccessToken(subject, "APP", "privacy11", List.of("PATIENT"));
    }

    private String professional(long id, long tenant, String role) {
        return "Bearer " + tokens.generateProfessionalAccessToken("synthetic", id, tenant, "Synthetic", List.of(role), role);
    }

    private void denied(String url, String authorization) throws Exception {
        mvc.perform(get(url).header("Authorization", authorization))
                .andExpect(status().is4xxClientError()).andExpect(header().doesNotExist("Location"))
                .andExpect(result -> assertThat(result.getResponse().getContentAsString())
                        .doesNotContain("privacy11-synthetic", "historical.png", "X-Amz-"));
    }

    @Test
    void historicalAssetRequiresLiveParentAccessEvenAfterRebinding() throws Exception {
        String key = "historical.png";
        db.update("""
                INSERT INTO file_asset(bucket,object_key,original_filename,mime_type,size_bytes,storage_provider,
                    public_url,uploaded_by_type,uploaded_by_id,business_type,tenant_id,create_time,update_time)
                VALUES ('privacy11',?,'synthetic.png','image/png',19,'S3_COMPATIBLE','https://obsolete.invalid/',
                    'PATIENT',?,'PRESCRIPTION',1,UTC_TIMESTAMP(),UTC_TIMESTAMP())
                ON DUPLICATE KEY UPDATE uploaded_by_id=VALUES(uploaded_by_id)
                """, key, patients.requireAppAccount(owner).getId());
        db.update("""
                INSERT INTO prescription(patient_id,source_type,uploaded_file_asset_id,submitted_by_type,submitted_by_id,
                    tenant_id,create_time,update_time)
                SELECT ?,'IMAGE',id,'PATIENT',uploaded_by_id,1,UTC_TIMESTAMP(),UTC_TIMESTAMP() FROM file_asset WHERE object_key=?
                """, patient, key);
        db.update("""
                INSERT INTO prescription_attachment(prescription_id,file_asset_id,attachment_type,tenant_id,create_time,update_time)
                SELECT id,uploaded_file_asset_id,'IMAGE',1,UTC_TIMESTAMP(),UTC_TIMESTAMP() FROM prescription WHERE patient_id=?
                """, patient);
        long binding = invite(owner, family);
        accept(binding);
        String url = prescriptions.getPrescriptions(family, null, 1, 10).getList().get(0).getAttachments().get(0).getDownloadUrl();
        assertThat(url).startsWith("/app-api/").endsWith("?bindingId=" + binding);
        var auth = app(family);
        mvc.perform(get(url).header("Authorization", auth)).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                .andExpect(content().string("privacy11-synthetic"));
        String ownerUrl = url.split("\\?")[0];
        denied(ownerUrl, app(other));
        denied(ownerUrl, auth);
        denied(ownerUrl, "Bearer " + tokens.generateRefreshToken(owner, "APP", "privacy11", List.of("PATIENT")));
        denied(ownerUrl, professional(21, 1, "pharmacist"));
        String adminUrl = ownerUrl.replace("/app-api/", "/admin-api/");
        denied(adminUrl, app(owner));
        for (long id : List.of(21L, 22L, 23L)) {
            db.update("""
                    INSERT IGNORE INTO pharmacist_profile(id,system_user_id,real_name,tenant_id,create_time,update_time)
                    VALUES (?,?,'Test pharmacist',?,UTC_TIMESTAMP(),UTC_TIMESTAMP())
                    """, id, id, id == 23 ? 2 : 1);
        }
        mvc.perform(get(adminUrl).header("Authorization", professional(21, 1, "pharmacist"))).andExpect(status().isOk());
        denied(adminUrl, professional(22, 1, "pharmacist"));
        denied(adminUrl, professional(23, 2, "pharmacist"));
        denied(adminUrl, professional(11, 1, "doctor"));
        String hospitalId = patients.requireAccessContext(owner).patient().getHospitalPatientId();
        for (long id : List.of(21L, 22L, 23L)) {
            int expected = id == 21 ? 1 : 0;
            mvc.perform(get("/admin-api/prescriptions").param("keyword", hospitalId)
                    .header("Authorization", professional(id, id == 23 ? 2 : 1, "pharmacist")))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(expected))
                    .andExpect(jsonPath("$.data.list.length()").value(expected));
        }
        assertThat(prescriptions.getPrescriptions(other, null, 1, 10).getTotal()).isZero();
        patients.unbindFamilyBinding(owner, binding);
        denied(url, auth);
        mvc.perform(get(ownerUrl).header("Authorization", app(owner))).andExpect(status().isOk());
        long next = invite(owner, family);
        accept(next);
        denied(url, auth);
        mvc.perform(get(ownerUrl + "?bindingId=" + next).header("Authorization", auth)).andExpect(status().isOk());
        var old = new CheckinSubmitRequest();
        old.setDoseTaskId(1L);
        old.setResult("TAKEN");
        old.setCareBindingId(binding);
        assertThatThrownBy(() -> medication.submitCheckin(family, old)).hasMessage("PATIENT_ACCESS_REVOKED");
        patients.unbindFamilyBinding(family, next);
        denied(ownerUrl + "?bindingId=" + next, auth);
    }

    @Test
    void audioRangeRequiresCurrentOrderAndDoctorAssignment() throws Exception {
        for (long id : List.of(11L, 12L)) {
            db.update("""
                    INSERT IGNORE INTO doctor_profile(id,system_user_id,real_name,tenant_id,create_time,update_time)
                    VALUES (?,?,'Test doctor',1,UTC_TIMESTAMP(),UTC_TIMESTAMP())
                    """, id, id);
        }
        var request = new HelpOrderDTO();
        request.setTitle("Audio test");
        request.setCategory("OTHER");
        long order = orders.create(owner, request).getId();
        long event = db.queryForObject("SELECT id FROM help_order_event WHERE help_order_id=?", Long.class, order);
        db.update("""
                INSERT IGNORE INTO file_asset(bucket,object_key,original_filename,mime_type,size_bytes,storage_provider,
                    uploaded_by_type,uploaded_by_id,business_type,tenant_id,create_time,update_time)
                VALUES ('privacy11','voice.wav','voice.wav','audio/wav',19,'S3_COMPATIBLE',
                    'PATIENT',?,'HELP_ORDER_AUDIO',1,UTC_TIMESTAMP(),UTC_TIMESTAMP())
                """, patients.requireAppAccount(owner).getId());
        db.update("""
                INSERT INTO help_order_event_attachment(help_order_event_id,file_asset_id,attachment_type,create_time,update_time)
                SELECT ?,id,'AUDIO',UTC_TIMESTAMP(),UTC_TIMESTAMP() FROM file_asset WHERE object_key='voice.wav'
                """, event);
        long attachment = db.queryForObject("SELECT id FROM help_order_event_attachment WHERE help_order_event_id=?", Long.class, event);
        String path = "/help-orders/" + order + "/events/" + event + "/attachments/" + attachment + "/download";
        String doctor = professional(11, 1, "doctor");
        denied("/admin-api" + path, doctor);
        denied("/app-api" + path, app(other));
        db.update("UPDATE help_order SET status='WAITING_DOCTOR',assigned_doctor_id=11 WHERE id=?", order);
        denied("/admin-api" + path, professional(12, 1, "doctor"));
        mvc.perform(get("/admin-api" + path).header("Authorization", doctor).header("Range", "bytes=0-6"))
                .andExpect(status().isPartialContent()).andExpect(header().string("Content-Range", "bytes 0-6/19"))
                .andExpect(content().string("privacy"));
        long binding = invite(owner, family);
        accept(binding);
        String familyPath = "/app-api" + path + "?bindingId=" + binding;
        String authorization = app(family);
        mvc.perform(get(familyPath).header("Authorization", authorization)).andExpect(status().isOk());
        patients.unbindFamilyBinding(owner, binding);
        denied(familyPath, authorization);
        db.update("UPDATE help_order SET assigned_doctor_id=12 WHERE id=?", order);
        denied("/admin-api" + path, doctor);
    }

    @Test
    void revokedAccountLosesInboxAndLiveRecipientsWithoutAffectingSecondCarer() {
        long first = invite(owner, family);
        accept(first);
        String second = prefix + "4";
        long next = invite(owner, second);
        var request = new AcceptFamilyInvitationRequest();
        request.setFamilyDisplayName("Second carer");
        request.setRelationshipType("OTHER");
        patients.acceptInvitation(second, next, request);
        long account = patients.requireAppAccount(family).getId();
        long remaining = patients.requireAppAccount(second).getId();
        db.update("""
                INSERT INTO notification_log(target_type,target_id,channel,business_type,business_id,
                    delivery_status,tenant_id,create_time,update_time)
                VALUES ('PATIENT',?,'WEBSOCKET','MEDICATION_STATE_CHANGED',1,'PENDING',1,UTC_TIMESTAMP(),UTC_TIMESTAMP())
                """, patient);
        long notification = db.queryForObject("""
                SELECT id FROM notification_log WHERE target_type='PATIENT' AND target_id=?
                AND business_type='MEDICATION_STATE_CHANGED'
                """, Long.class, patient);
        assertThat(notifications.visibleToAppAccount(1L, account, notification)).isTrue();
        assertThat(bindings.notificationRecipients(1L, patient)).contains(account, remaining);
        patients.unbindFamilyBinding(owner, first);
        assertThat(bindings.notificationRecipients(1L, patient)).contains(remaining).doesNotContain(account);
        assertThat(notifications.appInbox(1L, account, 0L)).noneMatch(n -> n.getId().equals(notification));
        assertThat(notifications.visibleToAppAccount(1L, remaining, notification)).isTrue();
        assertThat(notifications.visibleToAppAccount(2L, remaining, notification)).isFalse();
    }

    @Test
    void invitationsDoNotGrantCareAndAcceptanceSupersedesOtherInvitations() {
        long first = invite(owner, family);
        assertThatThrownBy(() -> patients.requireAccessContext(family)).isInstanceOf(BusinessException.class);
        patients.rejectInvitation(family, first);
        long cancelled = invite(owner, family);
        patients.unbindFamilyBinding(owner, cancelled);
        long expired = invite(owner, family);
        db.update("UPDATE patient_family_binding SET expires_at=UTC_TIMESTAMP()-INTERVAL 1 HOUR WHERE id=?", expired);
        for (long id : List.of(first, cancelled, expired)) {
            assertThatThrownBy(() -> accept(id)).isInstanceOf(BusinessException.class);
        }
        long superseded = invite(other, family);
        long active = invite(owner, family);
        accept(active);
        assertThat(db.queryForObject("SELECT status FROM patient_family_binding WHERE id=?", String.class, superseded))
                .isEqualTo("SUPERSEDED");
        assertThatThrownBy(() -> patients.unbindFamilyBinding(other, active)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> invite(family, prefix + "4")).isInstanceOf(BusinessException.class);
        assertThat(patients.requireAccessContext(family).patient().getId()).isEqualTo(patient);
    }

    @Test
    void unbindSerializesWithCareWritesAndPreservesAudit() throws Exception {
        long binding = invite(owner, family);
        accept(binding);
        db.update("""
                INSERT INTO medication_plan(patient_id,plan_name,status,version_no,source_type,effective_from,
                    created_by_pharmacist_id,tenant_id,create_time,update_time)
                VALUES (?,'Synthetic plan','ACTIVE',1,'MANUAL',UTC_TIMESTAMP(),21,1,UTC_TIMESTAMP(),UTC_TIMESTAMP())
                """, patient);
        db.update("""
                INSERT INTO medication_plan_item(plan_id,drug_name,dosage,frequency_code,time_points_json,
                    tenant_id,create_time,update_time)
                SELECT id,'Synthetic item','1','QD',JSON_ARRAY('08:00'),1,UTC_TIMESTAMP(),UTC_TIMESTAMP()
                FROM medication_plan WHERE patient_id=?
                """, patient);
        db.update("""
                INSERT INTO medication_dose_task(patient_id,plan_id,plan_item_id,task_date,scheduled_at,status,
                    locked_after,drug_name,dosage,frequency_code,tenant_id,create_time,update_time)
                SELECT p.patient_id,p.id,i.id,UTC_DATE(),UTC_TIMESTAMP(),'PENDING',UTC_TIMESTAMP()+INTERVAL 1 DAY,
                    i.drug_name,i.dosage,i.frequency_code,1,UTC_TIMESTAMP(),UTC_TIMESTAMP()
                FROM medication_plan p JOIN medication_plan_item i ON i.plan_id=p.id WHERE p.patient_id=?
                """, patient);
        var checkin = new CheckinSubmitRequest();
        checkin.setDoseTaskId(db.queryForObject("SELECT id FROM medication_dose_task WHERE patient_id=?", Long.class, patient));
        checkin.setCareBindingId(binding);
        checkin.setClientRequestId(UUID.randomUUID().toString());
        checkin.setResult("TAKEN");
        var profile = new AppPatientProfileUpdateRequest();
        profile.setName("Original attribution");
        var order = new HelpOrderDTO();
        order.setTitle("Care order");
        order.setCategory("OTHER");
        var writing = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var write = pool.submit(() -> new TransactionTemplate(transactions).execute(status -> {
                medication.submitCheckin(family, checkin);
                profiles.updateProfile(family, profile);
                var created = orders.create(family, order);
                writing.countDown();
                try {
                    assertThat(release.await(10, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException e) {
                    throw new IllegalStateException(e);
                }
                return created.getId();
            }));
            if (!writing.await(8, TimeUnit.SECONDS)) write.get(1, TimeUnit.SECONDS);
            var unbind = pool.submit(() -> patients.unbindFamilyBinding(family, binding));
            org.awaitility.Awaitility.await().atMost(5, TimeUnit.SECONDS).until(() ->
                    db.queryForObject("SELECT COUNT(*) FROM performance_schema.data_lock_waits", Integer.class) > 0);
            release.countDown();
            long orderId = write.get(10, TimeUnit.SECONDS);
            assertThat(unbind.get(10, TimeUnit.SECONDS)).isTrue();
            assertThat(orders.getDetail(owner, orderId).getTitle()).isEqualTo("Care order");
            assertThatThrownBy(() -> orders.getDetail(other, orderId)).isInstanceOf(BusinessException.class);
            assertThatThrownBy(() -> orders.create(family, order)).hasMessage("PATIENT_ACCESS_REVOKED");
            assertThatThrownBy(() -> medication.submitCheckin(family, checkin)).hasMessage("PATIENT_ACCESS_REVOKED");
            assertThat(db.queryForObject("""
                    SELECT COUNT(*) FROM medication_checkin_record c
                    JOIN medication_dose_task t ON c.id=t.last_effective_checkin_id AND c.dose_task_id=t.id
                    WHERE t.patient_id=? AND c.is_effective=1 AND c.operator_type='FAMILY'
                    """, Integer.class, patient)).isOne();
            profile.setName("Revoked");
            assertThatThrownBy(() -> profiles.updateProfile(family, profile)).hasMessage("PATIENT_ACCESS_REVOKED");
            assertThat(db.queryForObject("SELECT name FROM patient WHERE id=?", String.class, patient)).isEqualTo("Original attribution");
            assertThat(db.queryForObject("SELECT COUNT(*) FROM help_order WHERE patient_id=?", Integer.class, patient)).isOne();
            assertThat(db.queryForObject("""
                    SELECT COUNT(*) FROM patient_care_operation WHERE binding_id=? AND operator_name='Care at acceptance'
                    AND resource_type IN ('CHECKIN','PROFILE','HELP_ORDER')
                    """, Integer.class, binding)).isEqualTo(3);
            assertThat(db.queryForObject("""
                    SELECT COUNT(*) FROM notification_log WHERE business_id=? AND business_type='HELP_ORDER_SUBMITTED'
                    """, Integer.class, orderId)).isOne();
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }
}
