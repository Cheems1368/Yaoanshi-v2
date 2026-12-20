package com.medicine.service.admin;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.medicine.api.controller.AdminMedicationPlanController;
import com.medicine.api.controller.AdminPatientController;
import com.medicine.common.exception.ErrorCode;
import com.medicine.common.exception.GlobalExceptionHandler;
import com.medicine.domain.identity.PharmacistProfile;
import com.medicine.service.auth.JwtClaims;
import com.medicine.service.auth.ProfessionalIdentityService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@EnabledIfEnvironmentVariable(named = "ADHERENCE_MYSQL_PORT", matches = "24651|24656")
@SpringBootTest
@ActiveProfiles("local")
@Import(AdherenceMySqlTest.FixedClockConfiguration.class)
class AdherenceMySqlTest {

    private static final long TENANT = 1L;
    private static final long OTHER_TENANT = 2L;
    private static final long PHARMACIST = 1010L;
    private static final long FAMILY_ACCOUNT = 1012L;
    private static final String AS_OF = "2026-12-17T02:00:03+08:00";
    private static final LocalDate TODAY = LocalDate.parse("2026-12-17");
    private static final Instant CUTOFF = Instant.parse("2026-12-16T18:00:03Z");
    private static final LocalDateTime UTC_CUTOFF = LocalDateTime.ofInstant(CUTOFF, ZoneOffset.UTC);
    private static final String CSV_HEADER = "planId,from,to,totalTasks,completedTasks,adherenceRate,"
            + "missedTasks,skippedTasks,unrecordedTasks,reviewTasks,asOf,onTimeDueTasks,onTimeTakenTasks,earlyOver60Minutes,selfReportedOnTimeRate";
    private static final String PLAN_URL = "/admin-api/medication-plans/{id}/adherence-report";
    private static final String PATIENT_URL = "/admin-api/patients/{id}";

    @TestConfiguration(proxyBeanMethods = false)
    static class FixedClockConfiguration {
        @Bean
        @Primary
        Clock adherenceTestClock() {
            return Clock.fixed(CUTOFF, ZoneOffset.UTC);
        }
    }

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        String port = System.getenv("ADHERENCE_MYSQL_PORT");
        for (String source : List.of("medicine.datasource", "medicine.legacy-auth-datasource")) {
            registry.add(source + ".url", () -> "jdbc:mysql://127.0.0.1:" + port
                    + "/adherence10?allowPublicKeyRetrieval=true&useSSL=false&connectionTimeZone=UTC");
            registry.add(source + ".username", () -> "root");
            registry.add(source + ".password", () -> "");
        }
    }

    @Autowired AdminMedicationPlanController planController;
    @Autowired AdminPatientController patientController;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper objectMapper;
    @MockBean ProfessionalIdentityService identity;

    private MockMvc mvc;
    private TestingAuthenticationToken authentication;

    @BeforeEach
    void setUp() {
        JwtClaims claims = new JwtClaims();
        claims.setTenantId(TENANT);
        claims.setAccountType("PROFESSIONAL");
        PharmacistProfile profile = new PharmacistProfile();
        profile.setId(PHARMACIST);
        when(identity.getOrCreatePharmacistProfile(claims)).thenReturn(profile);
        authentication = new TestingAuthenticationToken("pharmacist", "test");
        authentication.setDetails(claims);
        mvc = MockMvcBuilders.standaloneSetup(planController, patientController)
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    @Test
    void classifiesDueTasksConsistentlyAcrossPlanCsvAndPatientSummary() throws Exception {
        Plan future = plan(patient(TENANT, PHARMACIST), TENANT, "ACTIVE", 1);
        record(task(future, 0, UTC_CUTOFF, "PENDING", false), future, "ON_TIME");
        task(future, 0, UTC_CUTOFF.plusSeconds(1), "PENDING", false);
        for (int day = 1; day <= 5; day++) {
            task(future, day, UTC_CUTOFF.plusDays(day), "PENDING", false);
        }

        Plan cancelled = plan(patient(TENANT, PHARMACIST), TENANT, "ACTIVE", 1);
        record(task(cancelled, 0, UTC_CUTOFF.minusHours(1), "COMPLETED", false), cancelled, "TAKEN");
        record(task(cancelled, 0, UTC_CUTOFF.minusHours(1), "MISSED", false), cancelled, "MISSED");
        task(cancelled, 0, UTC_CUTOFF.minusHours(1), "PENDING", false);
        task(cancelled, 0, UTC_CUTOFF.plusHours(18), "PENDING", false);
        task(cancelled, 0, UTC_CUTOFF.minusHours(1), "CANCELLED", false);

        Plan unrecorded = plan(patient(TENANT, PHARMACIST), TENANT, "ACTIVE", 1);
        due(unrecorded, -1);
        Plan skipped = plan(patient(TENANT, PHARMACIST), TENANT, "ACTIVE", 1);
        record(due(skipped, -1), skipped, "ON_TIME");
        record(due(skipped, -1), skipped, "SKIPPED");

        Plan zero = plan(patient(TENANT, PHARMACIST), TENANT, "ACTIVE", 1);
        task(zero, 0, UTC_CUTOFF.plusSeconds(1), "PENDING", false);
        task(zero, -1, UTC_CUTOFF.minusDays(1), "CANCELLED", false);
        task(zero, -1, UTC_CUTOFF.minusDays(1), "PENDING", true);

        long patient = patient(TENANT, PHARMACIST);
        Plan previous = plan(patient, TENANT, "REPLACED", 1);
        Plan current = plan(patient, TENANT, "ACTIVE", 2);
        Plan foreign = plan(patient(OTHER_TENANT, PHARMACIST), OTHER_TENANT, "ACTIVE", 1);
        Plan otherAssignment = plan(patient(TENANT, PHARMACIST + 1), TENANT, "ACTIVE", 1);
        seedCrossPlanHistory(previous, current, otherAssignment, foreign);

        Map<String, JsonNode> evidence = new LinkedHashMap<>();
        evidence.put("planFuture7", planReport(future, 7, new Counts(1, 1, 0, 0, 0, 0, "100.00")));
        evidence.put("planFuture30", planReport(future, 30, new Counts(1, 1, 0, 0, 0, 0, "100.00")));
        evidence.put("planCancelled7", planReport(cancelled, 7, new Counts(3, 1, 1, 0, 1, 0, "33.33")));
        evidence.put("planUnrecorded7", planReport(unrecorded, 7, new Counts(1, 0, 0, 0, 1, 0, "0.00")));
        evidence.put("planSkipped7", planReport(skipped, 7, new Counts(2, 1, 0, 1, 0, 0, "50.00")));
        evidence.put("planZero7", planReport(zero, 7, Counts.EMPTY));
        Counts currentExpected = new Counts(10, 1, 0, 0, 2, 7, "10.00");
        evidence.put("planAggregate7", planReport(current, 7, currentExpected));
        evidence.put("planAggregate30", planReport(current, 30, currentExpected));
        evidence.put("planPrevious7", planReport(previous, 7, new Counts(1, 1, 0, 0, 0, 0, "100.00")));
        evidence.put("planPrevious30", planReport(previous, 30, new Counts(3, 1, 1, 1, 0, 0, "33.33")));
        evidence.put("patientDetail", patientReport(patient,
                new Counts(11, 2, 0, 0, 2, 7, "18.18"), new Counts(13, 2, 1, 1, 2, 7, "15.38")));
        evidence.put("patientZeroDetail", patientReport(zero.patientId(), Counts.EMPTY, Counts.EMPTY));

        assertThat(success(get(PLAN_URL, current.id()))).isEqualTo(evidence.get("planAggregate30"));
        assertThat(success(get(PLAN_URL, current.id()).param("dateFrom", "2026-12-11").param("dateTo", TODAY.toString())))
                .isEqualTo(evidence.get("planAggregate7"));
        failure(get(PLAN_URL, current.id()).param("days", "8"), 400);
        failure(get(PLAN_URL, current.id()).param("days", "7").param("dateTo", TODAY.toString()), 400);
        failure(get(PLAN_URL, foreign.id()), ErrorCode.MED_PLAN_NOT_FOUND.getCode());
        failure(get(PATIENT_URL, foreign.patientId()), ErrorCode.PATIENT_NOT_FOUND.getCode());
        failure(get(PLAN_URL, otherAssignment.id()), ErrorCode.PATIENT_MANAGEMENT_PERMISSION_DENIED.getCode());
        failure(get(PATIENT_URL, otherAssignment.patientId()), ErrorCode.PATIENT_MANAGEMENT_PERMISSION_DENIED.getCode());

        String directory = System.getenv("ADHERENCE_EVIDENCE_DIR");
        if (directory != null && !directory.isBlank()) {
            Path target = Files.createDirectories(Path.of(directory));
            objectMapper.writerWithDefaultPrettyPrinter().writeValue(
                    target.resolve("responses-" + System.getenv("ADHERENCE_MYSQL_PORT") + ".json").toFile(), evidence);
        }
    }

    private void seedCrossPlanHistory(Plan previous, Plan current, Plan otherPatient, Plan foreignTenant) {
        task(current, -1, UTC_CUTOFF.minusDays(1), "COMPLETED", false);
        checkin(due(current, -1), current, "ON_TIME", true, true, null);

        long corrected = due(current, -1);
        long original = checkin(corrected, current, "MISSED", false, false, null);
        pointer(corrected, checkin(corrected, current, "TAKEN", true, false, original, "FAMILY", FAMILY_ACCOUNT));

        long wrongTask = due(current, -1);
        checkin(wrongTask, current, "ON_TIME", true, false, null);
        pointer(wrongTask, checkin(corrected, current, "ON_TIME", false, false, null));
        record(due(current, -1), new Plan(current.id(), otherPatient.patientId(), TENANT), "ON_TIME");
        record(due(current, -1), new Plan(current.id(), current.patientId(), foreignTenant.tenant()), "ON_TIME");
        record(due(current, -1), current, "UNKNOWN_LEGACY");
        long duplicate = due(current, -1);
        record(duplicate, current, "ON_TIME");
        checkin(duplicate, current, "DELAYED", true, false, null, "FAMILY", FAMILY_ACCOUNT);
        checkin(due(current, -1), current, "ON_TIME", true, false, null);
        pointer(due(current, -1), Long.MAX_VALUE);

        record(due(previous, -6), previous, "DELAYED");
        record(due(previous, -7), previous, "MISSED");
        record(due(previous, -29), previous, "SKIPPED");
        record(due(previous, -30), previous, "ON_TIME");
        record(task(previous, -1, UTC_CUTOFF.minusDays(1), "COMPLETED", true), previous, "ON_TIME");

        // Inject task rows whose ownership conflicts with the requested plan or tenant.
        Plan strayPatient = new Plan(current.id(), otherPatient.patientId(), TENANT);
        Plan strayTenant = new Plan(current.id(), current.patientId(), foreignTenant.tenant());
        record(due(strayPatient, -1), strayPatient, "ON_TIME");
        record(due(strayTenant, -1), strayTenant, "ON_TIME");
    }

    private JsonNode planReport(Plan plan, int days, Counts counts) throws Exception {
        JsonNode response = success(get(PLAN_URL, plan.id()).param("days", Integer.toString(days)));
        String row = String.join(",", Long.toString(plan.id()), TODAY.minusDays(days - 1L).toString(), TODAY.toString(),
                Integer.toString(counts.total()), Integer.toString(counts.completed()), counts.rate(),
                Integer.toString(counts.missed()), Integer.toString(counts.skipped()), Integer.toString(counts.unrecorded()),
                Integer.toString(counts.review()), AS_OF,
                Integer.toString(counts.total()), "0", "0", counts.total() == 0 ? "" : "0.00");
        assertThat(response.path("data").asText().lines()).containsExactly(CSV_HEADER, row);
        return response;
    }

    private JsonNode patientReport(long patient, Counts sevenDay, Counts thirtyDay) throws Exception {
        JsonNode response = success(get(PATIENT_URL, patient));
        JsonNode summary = response.path("data").path("adherenceSummary");
        assertThat(summary.path("status").asText()).isEqualTo(thirtyDay.total() == 0 ? "NOT_AVAILABLE" : "AVAILABLE");
        assertWindow(summary.path("sevenDay"), 7, sevenDay);
        assertWindow(summary.path("thirtyDay"), 30, thirtyDay);
        var anonymized = objectMapper.createObjectNode();
        anonymized.set("code", response.path("code"));
        anonymized.set("msg", response.path("msg"));
        anonymized.putObject("data").set("adherenceSummary", summary);
        return anonymized;
    }

    private void assertWindow(JsonNode window, int days, Counts counts) {
        assertThat(window.path("from").asText()).isEqualTo(TODAY.minusDays(days - 1L).toString());
        assertThat(window.path("to").asText()).isEqualTo(TODAY.toString());
        assertThat(window.path("asOf").asText()).isEqualTo(AS_OF);
        assertThat(window.path("totalTasks").asInt(-1)).isEqualTo(counts.total());
        assertThat(window.path("completedTasks").asInt(-1)).isEqualTo(counts.completed());
        assertThat(window.path("missedTasks").asInt(-1)).isEqualTo(counts.missed());
        assertThat(window.path("skippedTasks").asInt(-1)).isEqualTo(counts.skipped());
        assertThat(window.path("unrecordedTasks").asInt(-1)).isEqualTo(counts.unrecorded());
        assertThat(window.path("reviewTasks").asInt(-1)).isEqualTo(counts.review());
        JsonNode rate = window.path("adherenceRate");
        if (counts.total() == 0) {
            assertThat(rate.isNull()).isTrue();
        } else {
            assertThat(rate.decimalValue()).isEqualByComparingTo(new BigDecimal(counts.rate()));
        }
    }

    private JsonNode success(MockHttpServletRequestBuilder request) throws Exception {
        byte[] body = mvc.perform(request.principal(authentication)).andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200)).andReturn().getResponse().getContentAsByteArray();
        return objectMapper.readTree(body);
    }

    private void failure(MockHttpServletRequestBuilder request, int businessCode) throws Exception {
        mvc.perform(request.principal(authentication)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(businessCode));
    }

    private long patient(long tenant, long pharmacist) {
        return insert("""
                INSERT INTO patient (hospital_patient_id, mobile, name, bound_by_pharmacist_id, tenant_id, create_time, update_time)
                VALUES (?, '00000000000', 'Synthetic patient', ?, ?, UTC_TIMESTAMP(), UTC_TIMESTAMP())
                """, "ad10-" + UUID.randomUUID(), pharmacist, tenant);
    }

    private Plan plan(long patient, long tenant, String status, int version) {
        long planId = insert("""
                INSERT INTO medication_plan (patient_id, plan_name, status, version_no, source_type, effective_from,
                    created_by_pharmacist_id, tenant_id, create_time, update_time)
                VALUES (?, 'Synthetic plan', ?, ?, 'MANUAL', ?, ?, ?, UTC_TIMESTAMP(), UTC_TIMESTAMP())
                """, patient, status, version, UTC_CUTOFF.minusDays(40), PHARMACIST, tenant);
        return new Plan(planId, patient, tenant);
    }

    private long due(Plan plan, int daysFromToday) {
        return task(plan, daysFromToday, UTC_CUTOFF.plusDays(daysFromToday), "PENDING", false);
    }

    private long task(Plan plan, int daysFromToday, LocalDateTime scheduled, String status, boolean deleted) {
        long itemId = insert("""
                INSERT INTO medication_plan_item (plan_id, drug_name, dosage, frequency_code, time_points_json,
                    tenant_id, create_time, update_time)
                VALUES (?, 'Synthetic item', '1', 'QD', JSON_ARRAY('02:00'), ?, UTC_TIMESTAMP(), UTC_TIMESTAMP())
                """, plan.id(), plan.tenant());
        return insert("""
                INSERT INTO medication_dose_task (patient_id, plan_id, plan_item_id, task_date, scheduled_at, status,
                    locked_after, drug_name, dosage, frequency_code, deleted, tenant_id, create_time, update_time)
                VALUES (?, ?, ?, ?, ?, ?, ?, 'Synthetic item', '1', 'QD', ?, ?, UTC_TIMESTAMP(), UTC_TIMESTAMP())
                """, plan.patientId(), plan.id(), itemId, TODAY.plusDays(daysFromToday), scheduled,
                status, scheduled.plusDays(1), deleted, plan.tenant());
    }

    private void record(long task, Plan plan, String result) {
        pointer(task, checkin(task, plan, result, true, false, null));
    }

    private void pointer(long task, long record) {
        jdbc.update("UPDATE medication_dose_task SET last_effective_checkin_id = ? WHERE id = ?", record, task);
    }

    private long checkin(long task, Plan plan, String result, boolean effective, boolean deleted, Long supersedes) {
        return checkin(task, plan, result, effective, deleted, supersedes, "PATIENT", plan.patientId());
    }

    private long checkin(long task, Plan plan, String result, boolean effective, boolean deleted, Long supersedes,
                         String operatorType, long operatorId) {
        return insert("""
                INSERT INTO medication_checkin_record (dose_task_id, patient_id, operator_type, operator_id, result,
                    is_correction, supersedes_record_id, is_effective, deleted, tenant_id, create_time, update_time)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, UTC_TIMESTAMP(), UTC_TIMESTAMP())
                """, task, plan.patientId(), operatorType, operatorId, result, supersedes != null, supersedes, effective,
                deleted, plan.tenant());
    }

    private long insert(String sql, Object... arguments) {
        var keys = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            var statement = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
            for (int index = 0; index < arguments.length; index++) {
                statement.setObject(index + 1, arguments[index]);
            }
            return statement;
        }, keys);
        return keys.getKey().longValue();
    }

    private record Plan(long id, long patientId, long tenant) { }

    private record Counts(int total, int completed, int missed, int skipped, int unrecorded, int review, String rate) {
        private static final Counts EMPTY = new Counts(0, 0, 0, 0, 0, 0, "");
    }
}
