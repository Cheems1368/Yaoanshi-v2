package com.medicine.service.admin;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.medicine.api.dto.ddi.AdminDdiScreenResult;
import com.medicine.api.dto.medication.PlanActivationRequest;
import com.medicine.domain.identity.Patient;
import com.medicine.domain.identity.PharmacistProfile;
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
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class MedicationPlanCutoverTest {
    @Test
    void switchesAtBeijingMidnightAndIncludesOnlyTheBoundaryDose() {
        var plans = mock(MedicationPlanMapper.class);
        var items = mock(MedicationPlanItemMapper.class);
        var events = mock(MedicationPlanEventMapper.class);
        var tasks = mock(MedicationDoseTaskMapper.class);
        var identity = mock(ProfessionalIdentityService.class);
        var screen = mock(AppDdiScreeningService.class);
        var orders = mock(HelpOrderMapper.class);
        var patients = mock(PatientMapper.class);
        var service = new AdminMedicationPlanService(plans, items, events, tasks, identity, screen,
                orders, mock(AdminSelfReportedMedicationService.class), new ObjectMapper(),
                mock(AdminMedicationAdherenceService.class), patients);
        var claims = new JwtClaims();
        claims.setTenantId(1L);
        claims.setAccountType("PROFESSIONAL");
        var pharmacist = new PharmacistProfile();
        pharmacist.setId(8L);
        var patient = new Patient();
        patient.setBoundByPharmacistId(8L);
        when(identity.getOrCreatePharmacistProfile(claims)).thenReturn(pharmacist);
        when(patients.lockByIdAndTenant(1L, 2L)).thenReturn(patient);
        when(patients.selectByIdAndTenant(1L, 2L)).thenReturn(patient);
        var at = LocalDateTime.of(2026, 12, 13, 16, 0);
        var plan = new MedicationPlan();
        plan.setId(4L);
        plan.setPatientId(2L);
        plan.setTenantId(1L);
        plan.setStatus("DRAFT");
        plan.setEffectiveFrom(at.minusDays(1));
        plan.setEffectiveTo(at.plusSeconds(30));
        when(plans.selectById(1L, 4L)).thenReturn(plan);
        when(plans.selectByIdForUpdate(1L, 4L)).thenReturn(plan);
        when(plans.activeIds(1L, 2L)).thenReturn(List.of(3L));
        when(plans.replaceActive(1L, 2L, 3L, at)).thenReturn(1);
        when(plans.update(plan)).thenReturn(1);
        var item = new MedicationPlanItem();
        item.setDrugName("Test");
        item.setTimePointsJson("[\"23:59\",\"00:00\",\"00:01\"]");
        when(items.selectByPlanId(1L, 4L)).thenReturn(List.of(item));
        var clear = new AdminDdiScreenResult();
        clear.setAlerts(List.of());
        when(screen.screenPlanDrugsDetailed(1L, 2L, List.of("Test"), Set.of())).thenReturn(clear);
        when(events.insert(any())).thenReturn(1);
        when(tasks.insert(any())).thenReturn(1);
        try (var time = mockStatic(LocalDateTime.class, CALLS_REAL_METHODS)) {
            time.when(() -> LocalDateTime.now(ZoneOffset.UTC)).thenReturn(at);
            service.activatePlan(claims, 4L, new PlanActivationRequest(null, 3L));
        }
        verify(tasks).softDeleteFutureTasks(1L, 2L, 3L, "admin-med-plan", at);
        var task = ArgumentCaptor.forClass(MedicationDoseTask.class);
        verify(tasks).insert(task.capture());
        assertThat(task.getValue().getScheduledAt()).isEqualTo(at);
        assertThat(task.getValue().getTaskDate()).isEqualTo(at.toLocalDate().plusDays(1));
        assertThat(plan.getEffectiveFrom()).isEqualTo(at);
    }
}
