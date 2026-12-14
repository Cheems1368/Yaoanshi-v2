package com.medicine.service.admin;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.medicine.api.dto.ddi.AdminDdiScreenResult;
import com.medicine.api.dto.medication.DoseTaskDTO;
import com.medicine.api.dto.medication.MedicationPlanDTO;
import com.medicine.common.exception.BusinessException;
import com.medicine.domain.identity.PharmacistProfile;
import com.medicine.domain.medication.MedicationDoseTask;
import com.medicine.domain.medication.MedicationPlan;
import com.medicine.domain.medication.MedicationPlanItem;
import com.medicine.repository.medication.MedicationDoseTaskMapper;
import com.medicine.repository.medication.MedicationPlanEventMapper;
import com.medicine.repository.medication.MedicationPlanItemMapper;
import com.medicine.repository.medication.MedicationPlanMapper;
import com.medicine.service.app.AppDdiScreeningService;
import com.medicine.service.auth.JwtClaims;
import com.medicine.service.auth.ProfessionalIdentityService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AdminMedicationPlanServiceTest {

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
    private com.medicine.repository.helporder.HelpOrderMapper helpOrderMapper;

    @Mock
    private AdminSelfReportedMedicationService reports;

    @Spy
    private ObjectMapper objectMapper = new ObjectMapper();

    @InjectMocks
    private AdminMedicationPlanService adminMedicationPlanService;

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
        when(helpOrderMapper.lockPatient(1L, 201L)).thenReturn(201L);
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
    @ValueSource(strings = {"empty", "blank", "exception", "null", "missingAlerts"})
    void shouldRejectIncompleteScreeningBeforeActivation(String failure) {
        JwtClaims claims = pharmacistClaims();
        when(professionalIdentityService.getOrCreatePharmacistProfile(claims)).thenReturn(pharmacistProfile());
        MedicationPlan plan = new MedicationPlan();
        plan.setId(300L);
        plan.setTenantId(1L);
        when(helpOrderMapper.lockPatient(1L, 201L)).thenReturn(201L);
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
        } else if ("missingAlerts".equals(failure)) {
            when(appDdiScreeningService.screenPlanDrugsDetailed(1L, 201L, List.of("Aspirin"), java.util.Set.of()))
                    .thenReturn(new AdminDdiScreenResult());
        }

        assertThatThrownBy(() -> adminMedicationPlanService.activatePlan(claims, 300L, null))
                .isInstanceOfSatisfying(BusinessException.class, error -> assertThat(error.getCode()).isEqualTo(40036))
                .hasMessage("MED_PLAN_DDI_SCREENING_FAILED");
        assertThat(plan.getStatus()).isEqualTo("DRAFT");
        assertThat(plan.getConfirmedAt()).isNull();
        verify(medicationPlanMapper).selectById(1L, 300L);
        verify(medicationPlanMapper).selectByIdForUpdate(1L, 300L);
        verify(medicationPlanMapper).activeIds(1L, 201L);
        verifyNoMoreInteractions(medicationPlanMapper);
        verifyNoInteractions(medicationDoseTaskMapper, medicationPlanEventMapper);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ACTIVE", "DRAFT"})
    void rejectsDirectTransferAndDuplicateDraftSourcesBeforeWriting(String status) {
        JwtClaims claims = pharmacistClaims();
        when(professionalIdentityService.getOrCreatePharmacistProfile(claims)).thenReturn(pharmacistProfile());
        when(helpOrderMapper.lockPatient(1L, 201L)).thenReturn(201L);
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
        when(professionalIdentityService.getOrCreatePharmacistProfile(claims)).thenReturn(pharmacistProfile());
        when(medicationDoseTaskMapper.selectByPlanIdAndDateRange(1L, 300L, LocalDate.parse("2026-03-01"), LocalDate.parse("2026-03-02")))
                .thenReturn(List.of(doseTask()));

        List<DoseTaskDTO> result = adminMedicationPlanService.getPlanTasks(claims, 300L, "2026-03-01", "2026-03-02");

        assertThat(result).hasSize(1);
        assertThat(result.get(0).getDrugName()).isEqualTo("Aspirin");
        assertThat(result.get(0).getScheduledAt()).isEqualTo("2026-03-01T08:00:00Z");
    }

    @Test
    void shouldBuildAdherenceReportFromDoseTaskStatus() {
        JwtClaims claims = pharmacistClaims();
        when(professionalIdentityService.getOrCreatePharmacistProfile(claims)).thenReturn(pharmacistProfile());
        when(medicationDoseTaskMapper.selectByPlanIdAndDateRange(1L, 300L, LocalDate.parse("2026-03-01"), LocalDate.parse("2026-03-07")))
                .thenReturn(List.of(doseTaskWithStatus("COMPLETED"), doseTaskWithStatus("MISSED"), doseTaskWithStatus("COMPLETED")));

        String report = adminMedicationPlanService.buildAdherenceReport(claims, 300L, "2026-03-01", "2026-03-07");

        assertThat(report).contains("planId,from,to,totalTasks,completedTasks,adherenceRate");
        assertThat(report).contains("300,2026-03-01,2026-03-07,3,2,66.67");
    }

    @Test
    void shouldRejectInvalidDateFormatWhenQueryingDoseTasks() {
        JwtClaims claims = pharmacistClaims();
        when(professionalIdentityService.getOrCreatePharmacistProfile(claims)).thenReturn(pharmacistProfile());

        assertThatThrownBy(() -> adminMedicationPlanService.getPlanTasks(claims, 300L, "bad-date", "2026-03-07"))
                .isInstanceOf(RuntimeException.class);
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

    private MedicationDoseTask doseTaskWithStatus(String status) {
        MedicationDoseTask task = doseTask();
        task.setStatus(status);
        return task;
    }
}
