package com.medicine.service.admin;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.medicine.api.dto.ddi.AdminDdiRiskCardDTO;
import com.medicine.api.dto.ddi.AdminDdiScreenResult;
import com.medicine.api.dto.medication.DoseTaskDTO;
import com.medicine.api.dto.medication.MedicationPlanDTO;
import com.medicine.common.exception.BusinessException;
import com.medicine.common.exception.ErrorCode;
import com.medicine.domain.identity.Patient;
import com.medicine.domain.identity.PharmacistProfile;
import com.medicine.domain.medication.DoseAdherenceRow;
import com.medicine.domain.medication.MedicationDoseTask;
import com.medicine.domain.medication.MedicationPlan;
import com.medicine.domain.medication.MedicationPlanItem;
import com.medicine.repository.helporder.HelpOrderMapper;
import com.medicine.repository.identity.PatientMapper;
import com.medicine.repository.medication.MedicationDoseTaskMapper;
import com.medicine.repository.medication.MedicationPlanEventMapper;
import com.medicine.repository.medication.MedicationPlanItemMapper;
import com.medicine.repository.medication.MedicationPlanMapper;
import com.medicine.service.app.AppDdiScreeningService;
import com.medicine.service.auth.JwtClaims;
import com.medicine.service.auth.ProfessionalIdentityService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AdminMedicationPlanServiceTest {

    private static final Instant AS_OF = Instant.parse("2026-12-16T18:00:00Z");
    private static final LocalDateTime CUTOFF_UTC = LocalDateTime.ofInstant(AS_OF, ZoneOffset.UTC);

    @Mock
    private MedicationPlanMapper medicationPlanMapper;

    @Mock
    private MedicationPlanItemMapper medicationPlanItemMapper;

    @Mock
    private MedicationPlanEventMapper medicationPlanEventMapper;

    @Mock
    private MedicationDoseTaskMapper medicationDoseTaskMapper;

    @Mock
    private ProfessionalIdentityService professionalIdentityService;

    @Mock
    private AppDdiScreeningService appDdiScreeningService;

    @Mock
    private HelpOrderMapper helpOrderMapper;

    @Mock
    private AdminSelfReportedMedicationService reports;

    @Mock
    private PatientMapper patients;

    private AdminMedicationPlanService adminMedicationPlanService;

    @BeforeEach
    void setUp() {
        var adherenceService = new AdminMedicationAdherenceService(medicationDoseTaskMapper, Clock.fixed(AS_OF, ZoneOffset.UTC));
        adminMedicationPlanService = new AdminMedicationPlanService(medicationPlanMapper, medicationPlanItemMapper,
                medicationPlanEventMapper, medicationDoseTaskMapper, professionalIdentityService, appDdiScreeningService,
                helpOrderMapper, reports, new ObjectMapper(), adherenceService, patients);
    }

    @Test
    void shouldRejectAdherenceExportForUnavailablePlan() {
        JwtClaims claims = pharmacistClaims();

        assertThatThrownBy(() -> adminMedicationPlanService.buildAdherenceReport(
                claims, 300L, null, "2026-12-10", "2026-12-16"))
                .isInstanceOf(BusinessException.class)
                .hasMessage("MED_PLAN_NOT_FOUND");
        verifyNoInteractions(patients, medicationDoseTaskMapper);
    }

    @Test
    void shouldReturnBlankAdherenceWhenNoDosesAreDue() {
        JwtClaims claims = pharmacistClaims();
        stubReportAccess(claims);

        String csv = adminMedicationPlanService.buildAdherenceReport(claims, 300L, null, "2026-12-10", "2026-12-16");

        assertThat(csv.lines().toList().get(1)).isEqualTo("300,2026-12-10,2026-12-16,0,0,,0,0,0,0,2026-12-17T02:00:00+08:00,0,0,0,");
    }

    @Test
    void shouldCheckPatientAccessBeforeQueryingAdherence() {
        JwtClaims claims = pharmacistClaims();
        stubReportAccess(claims, null);

        assertThatThrownBy(() -> adminMedicationPlanService.buildAdherenceReport(claims, 300L, "7", null, null))
                .isInstanceOf(BusinessException.class)
                .hasMessage(ErrorCode.PATIENT_MANAGEMENT_PERMISSION_DENIED.getMessage());
        verifyNoInteractions(medicationDoseTaskMapper);
    }

    @Test
    void deniesAccessToOtherPharmacistsPatientThroughEveryPlanEntryPoint() {
        JwtClaims claims = pharmacistClaims();
        stubReportAccess(claims, 102L);
        when(patients.lockByIdAndTenant(1L, 201L)).thenReturn(patient(102L));
        MedicationPlanDTO request = new MedicationPlanDTO();
        request.setPatientId(201L);

        assertThatThrownBy(() -> adminMedicationPlanService.getPlan(claims, 300L))
                .isInstanceOf(BusinessException.class).hasMessage("PATIENT_MANAGEMENT_PERMISSION_DENIED");
        assertThatThrownBy(() -> adminMedicationPlanService.getPlanTasks(claims, 300L, null, null))
                .isInstanceOf(BusinessException.class).hasMessage("PATIENT_MANAGEMENT_PERMISSION_DENIED");
        assertThatThrownBy(() -> adminMedicationPlanService.ddiCheckForPlan(claims, 300L))
                .isInstanceOf(BusinessException.class).hasMessage("PATIENT_MANAGEMENT_PERMISSION_DENIED");
        assertThatThrownBy(() -> adminMedicationPlanService.createPlan(claims, request))
                .isInstanceOf(BusinessException.class).hasMessage("PATIENT_MANAGEMENT_PERMISSION_DENIED");
        assertThatThrownBy(() -> adminMedicationPlanService.updatePlan(claims, 300L, request))
                .isInstanceOf(BusinessException.class).hasMessage("PATIENT_MANAGEMENT_PERMISSION_DENIED");
        assertThatThrownBy(() -> adminMedicationPlanService.activatePlan(claims, 300L, null))
                .isInstanceOf(BusinessException.class).hasMessage("PATIENT_MANAGEMENT_PERMISSION_DENIED");

        verifyNoInteractions(medicationPlanItemMapper, medicationPlanEventMapper, medicationDoseTaskMapper, appDdiScreeningService);
    }

    @ParameterizedTest
    @CsvSource({
            "7,,,2026-12-11,2026-12-17",
            "30,,,2026-11-18,2026-12-17",
            ",,,2026-11-18,2026-12-17",
            ",,2026-12-14,2026-11-15,2026-12-14",
            ",2026-12-14,,2026-12-14,2026-12-17"
    })
    void shouldResolveReportDatesInBeijing(String days, String dateFrom, String dateTo, String from, String to) {
        JwtClaims claims = pharmacistClaims();
        stubReportAccess(claims);

        String csv = adminMedicationPlanService.buildAdherenceReport(claims, 300L, days, dateFrom, dateTo);

        assertThat(csv.lines().toList().get(1)).startsWith("300," + from + "," + to + ",");
        verify(medicationDoseTaskMapper).selectAdherenceRows(1L, 201L, 300L, LocalDate.parse(from), LocalDate.parse(to), CUTOFF_UTC);
    }

    @ParameterizedTest
    @CsvSource({"8,,", "7,2026-12-10,", "30,,2026-12-16", ",2026-12-17,2026-12-16", ",bad-date,2026-12-16"})
    void shouldRejectInvalidReportDates(String days, String dateFrom, String dateTo) {
        JwtClaims claims = pharmacistClaims();
        stubReportAccess(claims);

        assertThatThrownBy(() -> adminMedicationPlanService.buildAdherenceReport(claims, 300L, days, dateFrom, dateTo))
                .isInstanceOfSatisfying(BusinessException.class, error -> assertThat(error.getCode()).isEqualTo(400));
        verifyNoInteractions(medicationDoseTaskMapper);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ACTIVE", "STOPPED", "REPLACED", "DRAFT", "MULTIPLE"})
    void retryOrConflictNeverRebuildsTasks(String status) {
        JwtClaims claims = pharmacistClaims();
        when(professionalIdentityService.getOrCreatePharmacistProfile(claims)).thenReturn(pharmacistProfile());
        MedicationPlan plan = new MedicationPlan();
        plan.setId(300L);
        plan.setTenantId(1L);
        plan.setPatientId(201L);
        plan.setStatus("MULTIPLE".equals(status) ? "ACTIVE" : status);
        when(patients.lockByIdAndTenant(1L, 201L)).thenReturn(patient(101L));
        when(medicationPlanMapper.selectById(1L, 300L)).thenReturn(plan);
        when(medicationPlanMapper.selectByIdForUpdate(1L, 300L)).thenReturn(plan);
        when(medicationPlanMapper.activeIds(1L, 201L)).thenReturn(switch (status) {
            case "ACTIVE" -> List.of(300L);
            case "MULTIPLE" -> List.of(299L, 300L);
            default -> List.of(299L);
        });
        if ("ACTIVE".equals(status)) {
            assertThat(adminMedicationPlanService.activatePlan(claims, 300L, null).getId()).isEqualTo(300L);
        } else {
            assertThatThrownBy(() -> adminMedicationPlanService.activatePlan(claims, 300L, null))
                    .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getCode()).isEqualTo(409));
        }
        if ("ACTIVE".equals(status)) verify(medicationPlanEventMapper).selectByPlanId(1L, 300L);
        verifyNoMoreInteractions(medicationPlanEventMapper);
        verifyNoInteractions(medicationDoseTaskMapper, reports, appDdiScreeningService);
    }

    @ParameterizedTest
    @ValueSource(strings = {"empty", "blank", "exception", "null", "missingAlerts", "nullCard", "emptyCardKey", "blankCardKey"})
    void shouldRejectIncompleteScreeningBeforeActivation(String failure) {
        JwtClaims claims = pharmacistClaims();
        when(professionalIdentityService.getOrCreatePharmacistProfile(claims)).thenReturn(pharmacistProfile());
        MedicationPlan plan = new MedicationPlan();
        plan.setId(300L);
        plan.setTenantId(1L);
        when(patients.lockByIdAndTenant(1L, 201L)).thenReturn(patient(101L));
        when(medicationPlanMapper.selectByIdForUpdate(1L, 300L)).thenReturn(plan);
        plan.setPatientId(201L);
        plan.setStatus("DRAFT");
        when(medicationPlanMapper.selectById(1L, 300L)).thenReturn(plan);
        MedicationPlanItem item = new MedicationPlanItem();
        item.setDrugName("blank".equals(failure) ? " " : "Aspirin");
        when(medicationPlanItemMapper.selectByPlanId(1L, 300L))
                .thenReturn("empty".equals(failure) ? List.of() : List.of(item));
        if ("exception".equals(failure)) {
            when(appDdiScreeningService.screenPlanDrugsDetailed(1L, 201L, List.of("Aspirin"), java.util.Set.of()))
                    .thenThrow(new IllegalStateException("internal details"));
        } else if (List.of("missingAlerts", "nullCard", "emptyCardKey", "blankCardKey").contains(failure)) {
            AdminDdiScreenResult invalid = new AdminDdiScreenResult();
            if (!"missingAlerts".equals(failure)) {
                AdminDdiRiskCardDTO card = new AdminDdiRiskCardDTO();
                if ("blankCardKey".equals(failure)) card.setCardKey(" ");
                invalid.setAlerts(java.util.Collections.singletonList("nullCard".equals(failure) ? null : card));
            }
            when(appDdiScreeningService.screenPlanDrugsDetailed(1L, 201L, List.of("Aspirin"), java.util.Set.of()))
                    .thenReturn(invalid);
        }

        assertThatThrownBy(() -> adminMedicationPlanService.activatePlan(claims, 300L, null))
                .isInstanceOfSatisfying(BusinessException.class, error -> assertThat(error.getCode()).isEqualTo(40038))
                .hasMessage("MED_PLAN_DDI_SCREENING_FAILED");
        assertThat(plan.getStatus()).isEqualTo("DRAFT");
        assertThat(plan.getConfirmedAt()).isNull();
        verify(medicationPlanMapper).selectById(1L, 300L);
        verify(medicationPlanMapper).selectByIdForUpdate(1L, 300L);
        verify(medicationPlanMapper).activeIds(1L, 201L);
        verifyNoMoreInteractions(medicationPlanMapper);
        verifyNoInteractions(medicationDoseTaskMapper, medicationPlanEventMapper);
    }

    @Test
    void rejectsUnacknowledgedRiskBeforeUpdatingPlanOrDoses() {
        JwtClaims claims = pharmacistClaims();
        when(professionalIdentityService.getOrCreatePharmacistProfile(claims)).thenReturn(pharmacistProfile());
        MedicationPlan draft = new MedicationPlan();
        draft.setId(300L);
        draft.setTenantId(1L);
        draft.setPatientId(201L);
        draft.setStatus("DRAFT");
        when(medicationPlanMapper.selectById(1L, 300L)).thenReturn(draft);
        when(medicationPlanMapper.selectByIdForUpdate(1L, 300L)).thenReturn(draft);
        when(patients.lockByIdAndTenant(1L, 201L)).thenReturn(patient(101L));
        MedicationPlanItem item = new MedicationPlanItem();
        item.setDrugName("Aspirin");
        when(medicationPlanItemMapper.selectByPlanId(1L, 300L)).thenReturn(List.of(item));
        AdminDdiRiskCardDTO risk = new AdminDdiRiskCardDTO();
        risk.setCardKey("risk-1");
        AdminDdiScreenResult screening = new AdminDdiScreenResult();
        screening.setAlerts(List.of(risk));
        when(appDdiScreeningService.screenPlanDrugsDetailed(1L, 201L, List.of("Aspirin"), java.util.Set.of()))
                .thenReturn(screening);

        assertThatThrownBy(() -> adminMedicationPlanService.activatePlan(claims, 300L, null))
                .isInstanceOf(BusinessException.class).hasMessage("DDI_CONFIRM_REQUIRED");
        assertThat(draft.getStatus()).isEqualTo("DRAFT");
        verify(medicationPlanMapper, org.mockito.Mockito.never()).update(any());
        verifyNoInteractions(medicationDoseTaskMapper, medicationPlanEventMapper);
    }

    @Test
    void editsDraftInPlaceAndChecksTransferSourcesBeforeAuditing() {
        JwtClaims claims = pharmacistClaims();
        when(professionalIdentityService.getOrCreatePharmacistProfile(claims)).thenReturn(pharmacistProfile());
        MedicationPlan draft = new MedicationPlan();
        draft.setId(300L);
        draft.setTenantId(1L);
        draft.setPatientId(201L);
        draft.setStatus("DRAFT");
        draft.setEffectiveFrom(CUTOFF_UTC);
        when(medicationPlanMapper.selectById(1L, 300L)).thenReturn(draft);
        when(medicationPlanMapper.selectByIdForUpdate(1L, 300L)).thenReturn(draft);
        when(patients.lockByIdAndTenant(1L, 201L)).thenReturn(patient(101L));
        when(medicationPlanMapper.update(draft)).thenReturn(1);
        when(patients.selectByIdAndTenant(1L, 201L)).thenReturn(patient(101L));
        when(medicationPlanEventMapper.insert(any())).thenReturn(1);
        MedicationPlanDTO request = new MedicationPlanDTO();
        request.setPlanName("Revised");
        MedicationPlanDTO.ItemDTO item = new MedicationPlanDTO.ItemDTO();
        item.setDrugName("Aspirin");
        item.setDosage("1");
        item.setFrequencyCode("QD");
        item.setTimePoints(List.of("08:00"));
        item.setSourceSelfReportedMedicationId(40L);
        request.setItems(List.of(item));

        assertThat(adminMedicationPlanService.updatePlan(claims, 300L, request).getId()).isEqualTo(300L);
        verify(medicationPlanMapper, org.mockito.Mockito.never()).insert(any());
        var order = org.mockito.Mockito.inOrder(medicationPlanItemMapper, reports, medicationPlanEventMapper);
        order.verify(medicationPlanItemMapper).softDeleteByPlanId(eq(1L), eq(300L), eq("admin-med-plan"), any());
        order.verify(medicationPlanItemMapper).insert(any());
        order.verify(reports).validateSources(eq(claims), eq(draft), any(), eq(false));
        order.verify(medicationPlanEventMapper).insert(org.mockito.ArgumentMatchers.argThat(
                event -> "DRAFT_UPDATED".equals(event.getEventType()) && event.getPlanId().equals(300L)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"ACTIVE", "DRAFT"})
    void rejectsDirectTransferAndDuplicateDraftSourcesBeforeWriting(String status) {
        JwtClaims claims = pharmacistClaims();
        when(professionalIdentityService.getOrCreatePharmacistProfile(claims)).thenReturn(pharmacistProfile());
        when(patients.lockByIdAndTenant(1L, 201L)).thenReturn(patient(101L));
        MedicationPlanDTO request = new MedicationPlanDTO();
        request.setPatientId(201L);
        request.setPlanName("draft");
        request.setStatus(status);
        var item = new MedicationPlanDTO.ItemDTO();
        item.setSourceSelfReportedMedicationId(101L);
        request.setItems("ACTIVE".equals(status) ? List.of(item) : List.of(item, item));

        assertThatThrownBy(() -> adminMedicationPlanService.createPlan(claims, request))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("ACTIVE".equals(status) ? "先保存草稿" : "只能关联一个");
        verify(medicationPlanMapper).selectLatestByPatientId(1L, 201L);
        verifyNoMoreInteractions(medicationPlanMapper);
        verifyNoInteractions(medicationPlanItemMapper, medicationDoseTaskMapper, medicationPlanEventMapper);
    }

    @Test
    void shouldMapDoseTasksWithinExplicitDateRange() {
        JwtClaims claims = pharmacistClaims();
        stubReportAccess(claims);
        when(medicationDoseTaskMapper.selectByPlanIdAndDateRange(1L, 300L, LocalDate.parse("2026-03-01"), LocalDate.parse("2026-03-02")))
                .thenReturn(List.of(doseTask()));

        List<DoseTaskDTO> result = adminMedicationPlanService.getPlanTasks(claims, 300L, "2026-03-01", "2026-03-02");

        assertThat(result).hasSize(1);
        assertThat(result.get(0).getDrugName()).isEqualTo("Aspirin");
        assertThat(result.get(0).getScheduledAt()).isEqualTo("2026-03-01T08:00:00Z");
    }

    @Test
    void shouldBuildAdherenceReportFromTheUniqueMatchingEffectiveCheckin() {
        JwtClaims claims = pharmacistClaims();
        stubReportAccess(claims);
        LocalDate taskDate = LocalDate.parse("2026-03-02");
        when(medicationDoseTaskMapper.selectAdherenceRows(1L, 201L, 300L, LocalDate.parse("2026-03-01"),
                LocalDate.parse("2026-03-07"), CUTOFF_UTC)).thenReturn(List.of(
                new DoseAdherenceRow(taskDate, 1L, 1, 1L, "TAKEN"),
                new DoseAdherenceRow(taskDate, 2L, 1, 2L, "ON_TIME"),
                new DoseAdherenceRow(taskDate, 3L, 1, 3L, "DELAYED"),
                new DoseAdherenceRow(taskDate, 4L, 1, 4L, "MISSED"),
                new DoseAdherenceRow(taskDate, 5L, 1, 5L, "SKIPPED"),
                new DoseAdherenceRow(taskDate, null, 0, null, null),
                new DoseAdherenceRow(taskDate, 7L, 0, null, null),
                new DoseAdherenceRow(taskDate, 8L, 1, 80L, "TAKEN"),
                new DoseAdherenceRow(taskDate, null, 1, 9L, "TAKEN"),
                new DoseAdherenceRow(taskDate, 10L, 2, 10L, "TAKEN"),
                new DoseAdherenceRow(taskDate, 11L, 1, 11L, "UNKNOWN")
        ));

        String report = adminMedicationPlanService.buildAdherenceReport(claims, 300L, null, "2026-03-01", "2026-03-07");

        assertThat(report.lines()).containsExactly(
                "planId,from,to,totalTasks,completedTasks,adherenceRate,missedTasks,skippedTasks,unrecordedTasks,reviewTasks,asOf,onTimeDueTasks,onTimeTakenTasks,earlyOver60Minutes,selfReportedOnTimeRate",
                "300,2026-03-01,2026-03-07,11,3,27.27,1,1,1,5,2026-12-17T02:00:00+08:00,0,0,0,"
        );
    }

    @Test
    void shouldRejectInvalidDateFormatWhenQueryingDoseTasks() {
        JwtClaims claims = pharmacistClaims();
        stubReportAccess(claims);

        assertThatThrownBy(() -> adminMedicationPlanService.getPlanTasks(claims, 300L, "bad-date", "2026-03-07"))
                .isInstanceOf(java.time.format.DateTimeParseException.class);
    }

    @Test
    void sameTenantAdminCanReadButCannotChangePlanAndOtherTenantCannotRead() {
        JwtClaims admin = pharmacistClaims();
        admin.setRoles(List.of("tenant_admin"));
        MedicationPlan plan = new MedicationPlan();
        plan.setId(300L);
        plan.setPatientId(201L);
        plan.setTenantId(1L);
        when(medicationPlanMapper.selectById(1L, 300L)).thenReturn(plan);
        when(patients.selectByIdAndTenant(1L, 201L)).thenReturn(patient(null));
        when(patients.lockByIdAndTenant(1L, 201L)).thenReturn(patient(null));

        assertThat(adminMedicationPlanService.getPlan(admin, 300L).getId()).isEqualTo(300L);
        assertThatThrownBy(() -> adminMedicationPlanService.stopPlan(admin, 300L))
                .isInstanceOf(BusinessException.class).hasMessage("PATIENT_MANAGEMENT_PERMISSION_DENIED");

        admin.setTenantId(2L);
        assertThatThrownBy(() -> adminMedicationPlanService.getPlan(admin, 300L))
                .isInstanceOf(BusinessException.class).hasMessage("MED_PLAN_NOT_FOUND");
        verifyNoInteractions(professionalIdentityService, medicationDoseTaskMapper);
        verify(medicationPlanEventMapper, org.mockito.Mockito.never()).insert(any());
    }

    private void stubReportAccess(JwtClaims claims) {
        stubReportAccess(claims, 101L);
    }

    private void stubReportAccess(JwtClaims claims, Long owner) {
        when(professionalIdentityService.getOrCreatePharmacistProfile(claims)).thenReturn(pharmacistProfile());
        when(patients.selectByIdAndTenant(1L, 201L)).thenReturn(patient(owner));
        MedicationPlan plan = new MedicationPlan();
        plan.setId(300L);
        plan.setTenantId(1L);
        plan.setPatientId(201L);
        when(medicationPlanMapper.selectById(1L, 300L)).thenReturn(plan);
    }

    private Patient patient(Long owner) {
        Patient patient = new Patient();
        patient.setId(201L);
        patient.setTenantId(1L);
        patient.setBoundByPharmacistId(owner);
        return patient;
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

    private MedicationDoseTask doseTask() {
        MedicationDoseTask task = new MedicationDoseTask();
        task.setId(1L);
        task.setPatientId(201L);
        task.setPlanId(300L);
        task.setPlanItemId(400L);
        task.setTaskDate(LocalDate.parse("2026-03-01"));
        task.setScheduledAt(LocalDateTime.of(2026, 3, 1, 8, 0));
        task.setStatus("PENDING");
        task.setNotificationStatus("PENDING");
        task.setDrugName("Aspirin");
        task.setDosage("1 tablet");
        task.setFrequencyCode("BID");
        return task;
    }

}
