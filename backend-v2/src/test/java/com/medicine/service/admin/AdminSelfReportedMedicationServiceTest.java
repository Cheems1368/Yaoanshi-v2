package com.medicine.service.admin;

import com.medicine.api.dto.medication.SelfReportedMedicationDTO;
import com.medicine.common.exception.BusinessException;
import com.medicine.domain.helporder.HelpOrder;
import com.medicine.domain.identity.PharmacistProfile;
import com.medicine.domain.medication.MedicationPlan;
import com.medicine.domain.medication.MedicationPlanItem;
import com.medicine.domain.medication.SelfReportedMedication;
import com.medicine.repository.helporder.HelpOrderEventMapper;
import com.medicine.repository.helporder.HelpOrderMapper;
import com.medicine.repository.medication.MedicationPlanItemMapper;
import com.medicine.repository.medication.MedicationPlanMapper;
import com.medicine.repository.medication.SelfReportedMedicationMapper;
import com.medicine.service.auth.JwtClaims;
import com.medicine.service.auth.ProfessionalIdentityService;
import com.medicine.service.notification.NotificationDispatchService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AdminSelfReportedMedicationServiceTest {

    @org.mockito.Mock
    private com.medicine.service.app.CareOperationService careOperations;

    @Mock
    private SelfReportedMedicationMapper selfReportedMedicationMapper;
    @Mock
    private HelpOrderMapper helpOrderMapper;
    @Mock
    private HelpOrderEventMapper helpOrderEventMapper;
    @Mock
    private MedicationPlanItemMapper medicationPlanItemMapper;
    @Mock
    private MedicationPlanMapper medicationPlanMapper;
    @Mock
    private ProfessionalIdentityService professionalIdentityService;
    @Mock
    private NotificationDispatchService notificationDispatchService;

    @Captor
    private ArgumentCaptor<Map<String, Object>> payloadCaptor;

    private AdminSelfReportedMedicationService service;

    private JwtClaims claims;
    private PharmacistProfile pharmacist;

    @BeforeEach
    void setUp() {
        org.mockito.Mockito.lenient().when(helpOrderEventMapper.insert(any())).thenReturn(1);
        service = new AdminSelfReportedMedicationService(
                org.mockito.Mockito.mock(com.medicine.service.app.SelfReportScreening.class),
                org.mockito.Mockito.mock(com.medicine.repository.identity.PatientMapper.class),
                careOperations,
                selfReportedMedicationMapper,
                helpOrderMapper,
                helpOrderEventMapper,
                medicationPlanItemMapper,
                medicationPlanMapper,
                professionalIdentityService,
                notificationDispatchService
        );

        claims = new JwtClaims();
        claims.setSubject("pharmacist-1");
        claims.setTenantId(1L);

        pharmacist = new PharmacistProfile();
        pharmacist.setId(10L);
        when(professionalIdentityService.getOrCreatePharmacistProfile(claims)).thenReturn(pharmacist);
    }

    // ---- acknowledge ----

    @Test
    void acknowledge_pendingRecord_changesStatusToActiveAndNotifiesPatient() {
        SelfReportedMedication srm = pendingSrm(1L, 42L, "阿司匹林");
        stubAccessibleWorkOrder(srm);

        SelfReportedMedicationDTO result = service.acknowledge(claims, 99L, 1L);

        assertThat(result.getStatus()).isEqualTo("ACTIVE");

        ArgumentCaptor<String> businessTypeCaptor = ArgumentCaptor.forClass(String.class);
        verify(notificationDispatchService).createAndDispatch(
                eq(1L), anyString(),
                eq("PATIENT"), eq(42L),
                businessTypeCaptor.capture(), eq(1L),
                argThat(p -> "阿司匹林".equals(p.get("drugName"))),
                any(LocalDateTime.class));
        assertThat(businessTypeCaptor.getValue()).isEqualTo("SELF_MEDICATION_ACKNOWLEDGED");
    }

    @Test
    void acknowledge_nonPendingRecord_throwsBusinessException() {
        SelfReportedMedication srm = pendingSrm(1L, 42L, "布洛芬");
        srm.setStatus("ACTIVE");
        stubAccessibleWorkOrder(srm);

        BusinessException ex = catchThrowableOfType(
                () -> service.acknowledge(claims, 99L, 1L),
                BusinessException.class);

        assertThat(ex).isNotNull();
        verify(notificationDispatchService, never()).createAndDispatch(
                any(), any(), any(), any(), any(), any(), any(), any());
    }

    // ---- reject ----

    @Test
    void reject_pendingRecord_changesStatusToStoppedAndNotifiesPatient() {
        SelfReportedMedication srm = pendingSrm(1L, 42L, "布洛芬");
        stubAccessibleWorkOrder(srm);

        SelfReportedMedicationDTO result = service.reject(claims, 99L, 1L, "与处方药有相互作用");

        assertThat(result.getStatus()).isEqualTo("STOPPED");

        ArgumentCaptor<String> businessTypeCaptor = ArgumentCaptor.forClass(String.class);
        verify(notificationDispatchService).createAndDispatch(
                eq(1L), anyString(),
                eq("PATIENT"), eq(42L),
                businessTypeCaptor.capture(), eq(1L),
                payloadCaptor.capture(),
                any(LocalDateTime.class));
        assertThat(businessTypeCaptor.getValue()).isEqualTo("SELF_MEDICATION_REJECTED");
        assertThat(payloadCaptor.getValue()).containsEntry("drugName", "布洛芬");
        assertThat(payloadCaptor.getValue()).containsEntry("reason", "与处方药有相互作用");
    }

    @Test
    void reject_withoutReason_notificationPayloadHasNoDrugName() {
        SelfReportedMedication srm = pendingSrm(1L, 42L, "维生素C");
        stubAccessibleWorkOrder(srm);

        service.reject(claims, 99L, 1L, null);

        verify(notificationDispatchService).createAndDispatch(
                any(), any(), any(), any(), any(), any(),
                payloadCaptor.capture(), any());
        assertThat(payloadCaptor.getValue()).containsKey("drugName");
        assertThat(payloadCaptor.getValue()).doesNotContainKey("reason");
    }

    @Test
    void reject_transferredRecord_throwsBusinessException() {
        SelfReportedMedication srm = pendingSrm(1L, 42L, "布洛芬");
        srm.setStatus("TRANSFERRED");
        stubAccessibleWorkOrder(srm);

        BusinessException ex = catchThrowableOfType(
                () -> service.reject(claims, 99L, 1L, "reason"),
                BusinessException.class);

        assertThat(ex).isNotNull();
        verify(notificationDispatchService, never()).createAndDispatch(
                any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void reject_activeRecord_stopsAndPreservesHistoryWithPatientNotification() {
        SelfReportedMedication srm = pendingSrm(1L, 42L, "布洛芬");
        srm.setStatus("ACTIVE");
        stubAccessibleWorkOrder(srm);

        SelfReportedMedicationDTO result = service.reject(claims, 99L, 1L, "药师核验后停用");

        assertThat(result.getStatus()).isEqualTo("STOPPED");
        verify(selfReportedMedicationMapper).update(srm);
        verify(helpOrderEventMapper).insert(argThat(event ->
                event.getContent().contains("药师核验后停用")));
        verify(notificationDispatchService).createAndDispatch(
                eq(1L), anyString(), eq("PATIENT"), eq(42L),
                eq("SELF_MEDICATION_REJECTED"), eq(1L),
                argThat(payload -> "药师核验后停用".equals(payload.get("reason"))), any());
    }

    @Test
    void acknowledge_recordFromDifferentWorkOrder_isRejected() {
        SelfReportedMedication srm = pendingSrm(1L, 42L, "阿司匹林");
        srm.setWorkOrderId(100L);
        when(helpOrderMapper.selectById(1L, 99L)).thenReturn(accessibleWorkOrder());
        when(selfReportedMedicationMapper.selectById(1L, 1L)).thenReturn(srm);

        BusinessException ex = catchThrowableOfType(
                () -> service.acknowledge(claims, 99L, 1L),
                BusinessException.class);

        assertThat(ex).isNotNull();
        verify(selfReportedMedicationMapper, never()).update(any());
    }

    @Test
    void list_workOrderOwnedByAnotherPharmacist_isRejected() {
        HelpOrder order = accessibleWorkOrder();
        order.setStatus("PHARMACIST_IN_PROGRESS");
        order.setCurrentHandlerType("PHARMACIST");
        order.setCurrentHandlerId(20L);
        order.setResponsiblePharmacistId(20L);
        when(helpOrderMapper.selectById(1L, 99L)).thenReturn(order);

        BusinessException ex = catchThrowableOfType(
                () -> service.listForWorkOrder(claims, 99L),
                BusinessException.class);

        assertThat(ex).isNotNull();
        verify(selfReportedMedicationMapper, never()).selectByWorkOrderId(any(), any());
    }

    @Test
    void markTransferred_planItemForDifferentPatient_isRejected() {
        SelfReportedMedication srm = pendingSrm(1L, 42L, "阿司匹林");
        stubAccessibleWorkOrder(srm);
        MedicationPlanItem item = new MedicationPlanItem();
        item.setId(501L);
        item.setPlanId(601L);
        MedicationPlan plan = new MedicationPlan();
        plan.setId(601L);
        plan.setPatientId(43L);
        when(medicationPlanItemMapper.selectById(1L, 501L)).thenReturn(item);
        when(medicationPlanMapper.selectById(1L, 601L)).thenReturn(plan);

        BusinessException ex = catchThrowableOfType(
                () -> service.markTransferred(claims, 99L, 1L, 501L),
                BusinessException.class);

        assertThat(ex).isNotNull();
        verify(selfReportedMedicationMapper, never()).update(any());
    }

    @Test
    void markTransferred_unboundPlanItem_isRejected() {
        SelfReportedMedication srm = pendingSrm(1L, 42L, "阿司匹林");
        stubAccessibleWorkOrder(srm);
        MedicationPlanItem item = new MedicationPlanItem();
        item.setId(501L);
        item.setPlanId(601L);
        MedicationPlan plan = new MedicationPlan();
        plan.setId(601L);
        plan.setPatientId(42L);
        when(medicationPlanItemMapper.selectById(1L, 501L)).thenReturn(item);
        when(medicationPlanMapper.selectById(1L, 601L)).thenReturn(plan);

        plan.setStatus("ACTIVE");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.markTransferred(claims, 99L, 1L, 501L))
                .isInstanceOf(BusinessException.class);
        verify(selfReportedMedicationMapper, never()).update(any());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = { "WAITING_DOCTOR", "CLOSED", "REJECTED" })
    void shouldRejectMedicationReviewWhenTheOrderIsReadOnly(String status) {
        HelpOrder order = accessibleWorkOrder();
        order.setStatus(status);
        order.setResponsiblePharmacistId(pharmacist.getId());
        when(helpOrderMapper.selectById(1L, 99L)).thenReturn(order);
        BusinessException acknowledgeError = catchThrowableOfType(() -> service.acknowledge(claims, 99L, 1L), BusinessException.class);
        BusinessException rejectError = catchThrowableOfType(() -> service.reject(claims, 99L, 1L, "reason"), BusinessException.class);
        assertThat(acknowledgeError).hasMessage("HELP_ORDER_STATUS_CONFLICT");
        assertThat(rejectError).hasMessage("HELP_ORDER_STATUS_CONFLICT");
        verify(selfReportedMedicationMapper, never()).update(any());
    }

    // ---- helpers ----

    @Test
    void sourceValidationRejectsDrugMismatchAndDuplicateSource() {
        SelfReportedMedication source = pendingSrm(1L, 42L, "Drug A");
        stubAccessibleWorkOrder(source);
        MedicationPlan plan = new MedicationPlan();
        plan.setPatientId(42L);
        MedicationPlanItem item = new MedicationPlanItem();
        item.setSourceSelfReportedMedicationId(1L);
        item.setDrugName("Drug B");
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                service.validateSources(claims, plan, java.util.List.of(item), false))
                .isInstanceOf(BusinessException.class);
        item.setDrugName("Drug A");
        assertThat(service.validateSources(claims, plan, java.util.List.of(item), false)).hasSize(1);
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                service.validateSources(claims, plan, java.util.List.of(item, item), false))
                .isInstanceOf(BusinessException.class);
    }

    private void stubAccessibleWorkOrder(SelfReportedMedication srm) {
        srm.setWorkOrderId(99L);
        when(helpOrderMapper.selectById(1L, 99L)).thenReturn(accessibleWorkOrder());
        when(selfReportedMedicationMapper.selectById(1L, 1L)).thenReturn(srm);
    }

    @Test
    void failedScreeningBlocksEveryReleaseRoute() {
        HelpOrder order = accessibleWorkOrder();
        order.setScreeningStatus("PENDING_RECHECK");
        when(helpOrderMapper.selectById(1L, 99L)).thenReturn(order);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.acknowledge(claims, 99L, 1L))
                .hasMessage("DDI_RECHECK_REQUIRED");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.getTransferPrefill(claims, 99L, 1L))
                .hasMessage("DDI_RECHECK_REQUIRED");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.markTransferred(claims, 99L, 1L, 2L))
                .hasMessage("DDI_RECHECK_REQUIRED");
        verifyNoInteractions(selfReportedMedicationMapper);
    }

    private HelpOrder accessibleWorkOrder() {
        HelpOrder order = new HelpOrder();
        order.setId(99L);
        order.setCategory("NEW_MEDICATION_REVIEW");
        order.setPatientId(42L);
        order.setStatus("SUBMITTED");
        order.setScreeningStatus("COMPLETED");
        return order;
    }

    private SelfReportedMedication pendingSrm(Long tenantId, Long patientId, String drugName) {
        SelfReportedMedication srm = new SelfReportedMedication();
        srm.setId(1L);
        srm.setTenantId(tenantId);
        srm.setPatientId(patientId);
        srm.setDrugName(drugName);
        srm.setStatus("PENDING");
        srm.setOperatorType("PATIENT");
        srm.setOperatorAccountId(patientId);
        return srm;
    }
}
