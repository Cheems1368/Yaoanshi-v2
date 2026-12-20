package com.medicine.service.app;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.medicine.api.dto.medication.CheckinCorrectRequest;
import com.medicine.api.dto.medication.CheckinRecordDTO;
import com.medicine.api.dto.medication.CheckinSubmitRequest;
import com.medicine.common.exception.BusinessException;
import com.medicine.domain.identity.AppAccount;
import com.medicine.domain.identity.Patient;
import com.medicine.domain.identity.PatientFamilyBinding;
import com.medicine.domain.medication.MedicationCheckinRecord;
import com.medicine.domain.medication.MedicationDoseTask;
import com.medicine.repository.identity.PatientFamilyBindingMapper;
import com.medicine.repository.medication.MedicationCheckinRecordMapper;
import com.medicine.repository.medication.MedicationDoseTaskMapper;
import com.medicine.repository.medication.MedicationPlanEventMapper;
import com.medicine.repository.medication.MedicationPlanItemMapper;
import com.medicine.repository.medication.MedicationPlanMapper;
import com.medicine.service.auth.AppPatientService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.ArrayList;
import com.medicine.domain.medication.MedicationPlan;
import com.medicine.domain.medication.MedicationPlanItem;
import com.medicine.domain.medication.MedicationTaskFactory;
import java.time.LocalTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;

@ExtendWith(MockitoExtension.class)
class AppMedicationServiceTest {
    @Mock private org.springframework.context.ApplicationEventPublisher events;

    @org.mockito.Mock
    private com.medicine.service.app.CareOperationService careOperations;

    @Mock
    private MedicationPlanMapper medicationPlanMapper;

    @Mock
    private MedicationPlanItemMapper medicationPlanItemMapper;

    @Mock
    private MedicationPlanEventMapper medicationPlanEventMapper;

    @Mock
    private MedicationDoseTaskMapper medicationDoseTaskMapper;

    @Mock
    private MedicationCheckinRecordMapper medicationCheckinRecordMapper;

    @Mock
    private PatientFamilyBindingMapper patientFamilyBindingMapper;

    @Mock
    private AppPatientService appPatientService;

    @Spy
    private ObjectMapper objectMapper = new ObjectMapper();

    @InjectMocks
    private AppMedicationService appMedicationService;

    @Test
    void familyReplayMustMatchCurrentBindingBeforeReadingAnyRecord() {
        var owner = accessContext();
        var current = new PatientFamilyBinding();
        current.setId(42L);
        when(appPatientService.requireAccessContext("family")).thenReturn(
                new AppPatientService.AccessContext(owner.appAccount(), owner.patient(), "FAMILY", current));
        var submit = new CheckinSubmitRequest();
        submit.setCareBindingId(41L);
        submit.setDoseTaskId(601L);
        assertThatThrownBy(() -> appMedicationService.submitCheckin("family", submit))
                .isInstanceOf(BusinessException.class).hasMessage("PATIENT_ACCESS_REVOKED");
        assertThatThrownBy(() -> appMedicationService.correctCheckin("family", 701L, new CheckinCorrectRequest()))
                .isInstanceOf(BusinessException.class).hasMessage("PATIENT_ACCESS_REVOKED");
        org.mockito.Mockito.verifyNoInteractions(medicationCheckinRecordMapper, medicationDoseTaskMapper, careOperations, events);
    }

    @Test
    void shouldRejectCorrectionWhenEditWindowExpired() {
        when(appPatientService.requireAccessContext("13800138000")).thenReturn(accessContext());
        when(medicationCheckinRecordMapper.selectById(1L, 701L)).thenReturn(checkinRecord(701L, 601L, true));
        when(medicationDoseTaskMapper.selectByIdForUpdate(1L, 601L)).thenReturn(doseTask(601L, LocalDateTime.now(ZoneOffset.UTC).minusMinutes(1)));

        CheckinCorrectRequest request = new CheckinCorrectRequest();
        request.setResult("TAKEN");

        assertThatThrownBy(() -> appMedicationService.correctCheckin("13800138000", 701L, request))
                .isInstanceOf(BusinessException.class)
                .hasMessage("DOSE_TASK_EDIT_WINDOW_EXPIRED");
    }

    @Test
    void shouldSupersedeEffectiveCheckinWhenCorrectionSucceeds() {
        when(appPatientService.requireAccessContext("13800138000")).thenReturn(accessContext());
        when(medicationCheckinRecordMapper.selectById(1L, 701L)).thenReturn(checkinRecord(701L, 601L, true));

        MedicationDoseTask task = doseTask(601L, LocalDateTime.now(ZoneOffset.UTC).plusHours(2));
        when(medicationDoseTaskMapper.selectByIdForUpdate(1L, 601L)).thenReturn(task);
        doAnswer(invocation -> {
            MedicationCheckinRecord record = invocation.getArgument(0);
            record.setId(702L);
            return 1;
        }).when(medicationCheckinRecordMapper).insert(any(MedicationCheckinRecord.class));

        CheckinCorrectRequest request = new CheckinCorrectRequest();
        request.setResult("MISSED");
        request.setSkipReason("PATIENT_REPORTED");
        request.setNote("late correction");

        CheckinRecordDTO result = appMedicationService.correctCheckin("13800138000", 701L, request);

        verify(medicationCheckinRecordMapper).markIneffectiveByDoseTaskId(eq(1L), eq(601L), eq("app-checkin-correct"), any(LocalDateTime.class));
        verify(medicationDoseTaskMapper).updateStatus(task);
        assertThat(task.getLastEffectiveCheckinId()).isEqualTo(702L);
        assertThat(task.getStatus()).isEqualTo("MISSED");
        assertThat(result.getId()).isEqualTo(702L);
        assertThat(result.getCorrection()).isTrue();
        assertThat(result.getSupersedesRecordId()).isEqualTo(701L);
        assertThat(result.getEffective()).isTrue();
    }

    @Test
    void shouldReturnUpcomingReminderStageBeforeScheduledTime() {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        when(appPatientService.requireAccessContext("13800138000")).thenReturn(accessContext());
        when(patientFamilyBindingMapper.countActiveByPatientId(1L, 201L)).thenReturn(1);
        when(medicationDoseTaskMapper.selectTodayByPatientId(eq(1L), eq(201L), any(LocalDate.class)))
                .thenReturn(List.of(doseTask(601L, "PENDING", now.plusMinutes(10))));

        var result = appMedicationService.getTodayDoseTasks("13800138000", null);

        assertThat(result).hasSize(1);
        assertThat(result.get(0).getReminderStage()).isEqualTo("UPCOMING");
        assertThat(result.get(0).getOverdueMinutes()).isZero();
        assertThat(result.get(0).getFamilyReminderDue()).isFalse();
        assertThat(result.get(0).getFamilyBindingCount()).isEqualTo(1);
    }

    @Test
    void shouldReturnDueReminderStageBeforeFamilyDelay() {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        when(appPatientService.requireAccessContext("13800138000")).thenReturn(accessContext());
        when(patientFamilyBindingMapper.countActiveByPatientId(1L, 201L)).thenReturn(1);
        when(medicationDoseTaskMapper.selectTodayByPatientId(eq(1L), eq(201L), any(LocalDate.class)))
                .thenReturn(List.of(doseTask(601L, "PENDING", now.minusMinutes(10))));

        var result = appMedicationService.getTodayDoseTasks("13800138000", null);

        assertThat(result.get(0).getReminderStage()).isEqualTo("DUE");
        assertThat(result.get(0).getOverdueMinutes()).isBetween(10L, 11L);
        assertThat(result.get(0).getFamilyReminderDue()).isFalse();
    }

    @Test
    void shouldReturnFamilyReminderDueWhenOverdueAndFamilyBound() {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        when(appPatientService.requireAccessContext("13800138000")).thenReturn(accessContext());
        when(patientFamilyBindingMapper.countActiveByPatientId(1L, 201L)).thenReturn(2);
        when(medicationDoseTaskMapper.selectTodayByPatientId(eq(1L), eq(201L), any(LocalDate.class)))
                .thenReturn(List.of(doseTask(601L, "PENDING", now.minusMinutes(31))));

        var result = appMedicationService.getTodayDoseTasks("13800138000", null);

        assertThat(result.get(0).getReminderStage()).isEqualTo("FAMILY_REMINDER_DUE");
        assertThat(result.get(0).getOverdueMinutes()).isGreaterThanOrEqualTo(31L);
        assertThat(result.get(0).getFamilyReminderDue()).isTrue();
        assertThat(result.get(0).getFamilyBindingCount()).isEqualTo(2);
    }

    @Test
    void shouldReturnOverdueWhenNoFamilyBound() {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        when(appPatientService.requireAccessContext("13800138000")).thenReturn(accessContext());
        when(patientFamilyBindingMapper.countActiveByPatientId(1L, 201L)).thenReturn(0);
        when(medicationDoseTaskMapper.selectTodayByPatientId(eq(1L), eq(201L), any(LocalDate.class)))
                .thenReturn(List.of(doseTask(601L, "PENDING", now.minusMinutes(31))));

        var result = appMedicationService.getTodayDoseTasks("13800138000", null);

        assertThat(result.get(0).getReminderStage()).isEqualTo("OVERDUE");
        assertThat(result.get(0).getFamilyReminderDue()).isFalse();
        assertThat(result.get(0).getFamilyBindingCount()).isZero();
    }

    @Test
    void shouldReturnHandledStageAfterTaskHandled() {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        when(appPatientService.requireAccessContext("13800138000")).thenReturn(accessContext());
        when(patientFamilyBindingMapper.countActiveByPatientId(1L, 201L)).thenReturn(1);
        when(medicationDoseTaskMapper.selectTodayByPatientId(eq(1L), eq(201L), any(LocalDate.class)))
                .thenReturn(List.of(doseTask(601L, "COMPLETED", now.minusMinutes(31))));

        var result = appMedicationService.getTodayDoseTasks("13800138000", null);

        assertThat(result.get(0).getReminderStage()).isEqualTo("HANDLED");
        assertThat(result.get(0).getFamilyReminderDue()).isFalse();
    }

    @Test
    void shouldReplaySameRequestWithoutCreatingAnotherRecord() {
        when(appPatientService.requireAccessContext("13800138000")).thenReturn(accessContext());
        LocalDateTime actualTakenAt = LocalDateTime.now(ZoneOffset.UTC).minusMinutes(5).withNano(0);
        MedicationDoseTask task = doseTask(601L, "PENDING", actualTakenAt);
        when(medicationDoseTaskMapper.selectByIdForUpdate(1L, 601L)).thenReturn(task);
        MedicationPlan plan = new MedicationPlan(); plan.setId(301L);
        when(medicationPlanMapper.selectActiveByPatientId(1L, 201L)).thenReturn(plan);
        String key = "018b3786-550e-48ed-a2b9-8f5b81783735";
        MedicationCheckinRecord prior = checkinRecord(701L, 601L, true);
        prior.setResult("TAKEN");
        prior.setActualTakenAt(actualTakenAt);
        when(medicationCheckinRecordMapper.selectByClientRequestId(1L, 101L, key, false)).thenReturn(null, prior);
        doAnswer(i -> { ((MedicationCheckinRecord)i.getArgument(0)).setId(701L); return 1; })
                .when(medicationCheckinRecordMapper).insert(any());
        CheckinSubmitRequest request = new CheckinSubmitRequest();
        request.setDoseTaskId(601L);
        request.setResult("TAKEN");
        request.setClientRequestId(key);
        request.setActualTakenAt(actualTakenAt.withNano(123_000_000).atOffset(ZoneOffset.UTC).toString());
        assertThat(appMedicationService.submitCheckin("13800138000", request).getId()).isEqualTo(701L);
        assertThat(appMedicationService.submitCheckin("13800138000", request).getId()).isEqualTo(701L);
        request.setActualTakenAt(actualTakenAt.plusSeconds(1).atOffset(ZoneOffset.UTC).toString());
        assertThatThrownBy(() -> appMedicationService.submitCheckin("13800138000", request))
                .isInstanceOf(BusinessException.class).hasMessage("CHECKIN_REQUEST_ID_REUSED");
        verify(medicationCheckinRecordMapper, times(1)).insert(any());
    }

    @Test
    void missedAndSkippedReplayUsePersistedResultAndSkipReason() {
        when(appPatientService.requireAccessContext("13800138000")).thenReturn(accessContext());
        String key = "018b3786-550e-48ed-a2b9-8f5b81783735";
        var prior = checkinRecord(701L, 601L, true);
        when(medicationCheckinRecordMapper.selectByClientRequestId(1L, 101L, key, false)).thenReturn(prior);
        var request = new CheckinSubmitRequest();
        request.setDoseTaskId(601L);
        request.setClientRequestId(key);
        request.setActualTakenAt("2026-10-06T00:00:00Z");
        for (String result : List.of("MISSED", "SKIPPED")) {
            request.setResult(result);
            prior.setResult(result);
            assertThat(appMedicationService.submitCheckin("13800138000", request).getId()).isEqualTo(701L);
        }
        request.setSkipReason("changed");
        assertThatThrownBy(() -> appMedicationService.submitCheckin("13800138000", request))
                .isInstanceOf(BusinessException.class).hasMessage("CHECKIN_REQUEST_ID_REUSED");
        verify(medicationCheckinRecordMapper, never()).insert(any());
    }

    @Test
    void rejectsInvalidTakenTimeAndKeepsSkipReasonWithoutTakenTime() {
        when(appPatientService.requireAccessContext("13800138000")).thenReturn(accessContext());
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        when(medicationDoseTaskMapper.selectByIdForUpdate(1L, 601L))
                .thenReturn(doseTask(601L, "PENDING", now.minusHours(1)));
        var request = new CheckinSubmitRequest();
        request.setDoseTaskId(601L);
        request.setResult("TAKEN");
        for (var outside : List.of(now.plusHours(1), now.minusHours(26))) {
            request.setActualTakenAt(outside.atOffset(ZoneOffset.UTC).toString());
            assertThatThrownBy(() -> appMedicationService.submitCheckin("13800138000", request))
                    .isInstanceOf(BusinessException.class).hasMessage("ACTUAL_TAKEN_AT_INVALID");
        }
        verify(medicationCheckinRecordMapper, never()).insert(any());
        request.setResult("SKIPPED");
        request.setSkipReason("synthetic reason");
        var captor = org.mockito.ArgumentCaptor.forClass(MedicationCheckinRecord.class);
        appMedicationService.submitCheckin("13800138000", request);
        verify(medicationCheckinRecordMapper).insert(captor.capture());
        assertThat(captor.getValue().getActualTakenAt()).isNull();
        assertThat(captor.getValue().getSkipReason()).isEqualTo("synthetic reason");
    }

    @Test
    void blocksCancelledAndExpiredTasksBeforeUpdatingHistory() {
        when(appPatientService.requireAccessContext("13800138000")).thenReturn(accessContext());
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        when(medicationDoseTaskMapper.selectByIdForUpdate(1L, 601L))
                .thenReturn(doseTask(601L, "CANCELLED", now), doseTask(601L, "PENDING", now.minusDays(2)));
        var request = new CheckinSubmitRequest();
        request.setDoseTaskId(601L);
        request.setResult("MISSED");
        assertThatThrownBy(() -> appMedicationService.submitCheckin("13800138000", request))
                .isInstanceOf(BusinessException.class).hasMessage("DOSE_TASK_CANCELLED");
        assertThatThrownBy(() -> appMedicationService.submitCheckin("13800138000", request))
                .isInstanceOf(BusinessException.class).hasMessage("DOSE_TASK_EDIT_WINDOW_EXPIRED");
        verify(medicationCheckinRecordMapper, never()).insert(any());
    }

    @Test
    void rejectsMissingCheckinAndTaskRangesLongerThanSevenDays() {
        assertThatThrownBy(() -> appMedicationService.submitCheckin("13800138000", null))
                .isInstanceOf(BusinessException.class).hasMessage("BAD_REQUEST");
        when(appPatientService.requireAccessContext("13800138000")).thenReturn(accessContext());
        assertThatThrownBy(() -> appMedicationService.getDoseTasks("13800138000", "2026-01-01", "2026-01-08"))
                .isInstanceOf(BusinessException.class).hasMessage("DOSE_TASK_DATE_RANGE_INVALID");
        org.mockito.Mockito.verifyNoInteractions(medicationDoseTaskMapper);
    }

    @Test
    void shouldRejectChangedRecordBeforeOverwritingFamilyCheckin() {
        when(appPatientService.requireAccessContext("13800138000")).thenReturn(accessContext());
        MedicationDoseTask task = doseTask(601L, "MISSED", LocalDateTime.now(ZoneOffset.UTC));
        task.setLastEffectiveCheckinId(701L);
        when(medicationDoseTaskMapper.selectByIdForUpdate(1L, 601L)).thenReturn(task);
        MedicationPlan plan = new MedicationPlan(); plan.setId(301L);
        when(medicationPlanMapper.selectActiveByPatientId(1L, 201L)).thenReturn(plan);
        CheckinSubmitRequest request = new CheckinSubmitRequest();
        request.setDoseTaskId(601L);
        request.setResult("TAKEN");
        request.setClientRequestId("018b3786-550e-48ed-a2b9-8f5b81783735");
        assertThatThrownBy(() -> appMedicationService.submitCheckin("13800138000", request))
                .hasMessage("CHECKIN_SYNC_CONFLICT");
        verify(medicationCheckinRecordMapper, never()).insert(any());
    }

    @Test
    void shouldReplayCorrectionCommittedWhileWaitingForTaskLock() {
        when(appPatientService.requireAccessContext("13800138000")).thenReturn(accessContext());
        when(medicationCheckinRecordMapper.selectById(1L, 701L)).thenReturn(checkinRecord(701L, 601L, true));
        MedicationDoseTask task = doseTask(601L, "MISSED", LocalDateTime.now(ZoneOffset.UTC).plusHours(2));
        task.setLastEffectiveCheckinId(702L);
        when(medicationDoseTaskMapper.selectByIdForUpdate(1L, 601L)).thenReturn(task);
        MedicationPlan plan = new MedicationPlan();
        plan.setId(301L);
        when(medicationPlanMapper.selectActiveByPatientId(1L, 201L)).thenReturn(plan);
        String key = "018b3786-550e-48ed-a2b9-8f5b81783735";
        MedicationCheckinRecord prior = checkinRecord(702L, 601L, true);
        prior.setSupersedesRecordId(701L);
        prior.setResult("MISSED");
        when(medicationCheckinRecordMapper.selectByClientRequestId(1L, 101L, key, false)).thenReturn(null);
        when(medicationCheckinRecordMapper.selectByClientRequestId(1L, 101L, key, true)).thenReturn(prior);

        CheckinCorrectRequest request = new CheckinCorrectRequest();
        request.setClientRequestId(key);
        request.setExpectedLastEffectiveCheckinId(701L);
        request.setResult("MISSED");
        assertThat(appMedicationService.correctCheckin("13800138000", 701L, request).getId()).isEqualTo(702L);
        verify(medicationCheckinRecordMapper, never()).insert(any());
        verify(medicationDoseTaskMapper, never()).updateStatus(any());
    }

    @Test
    void shouldRejectOfflineCorrectionAfterAnotherCheckinBecameEffective() {
        when(appPatientService.requireAccessContext("13800138000")).thenReturn(accessContext());
        when(medicationCheckinRecordMapper.selectById(1L, 701L)).thenReturn(checkinRecord(701L, 601L, false));
        MedicationDoseTask task = doseTask(601L, "TAKEN", LocalDateTime.now(ZoneOffset.UTC).plusHours(2));
        task.setLastEffectiveCheckinId(702L);
        when(medicationDoseTaskMapper.selectByIdForUpdate(1L, 601L)).thenReturn(task);
        MedicationPlan plan = new MedicationPlan();
        plan.setId(301L);
        when(medicationPlanMapper.selectActiveByPatientId(1L, 201L)).thenReturn(plan);

        CheckinCorrectRequest request = new CheckinCorrectRequest();
        request.setResult("MISSED");
        request.setExpectedLastEffectiveCheckinId(701L);
        request.setClientRequestId("018b3786-550e-48ed-a2b9-8f5b81783735");
        assertThatThrownBy(() -> appMedicationService.correctCheckin("13800138000", 701L, request))
                .isInstanceOf(BusinessException.class).hasMessage("CHECKIN_SYNC_CONFLICT")
                .extracting("code").isEqualTo(409);
        verify(medicationCheckinRecordMapper, never()).markIneffectiveByDoseTaskId(any(), any(), any(), any());
        verify(medicationCheckinRecordMapper, never()).insert(any());
        verify(medicationDoseTaskMapper, never()).updateStatus(any());
    }

    @Test
    void shouldRejectReusedRequestIdWithDifferentCheckinResult() {
        when(appPatientService.requireAccessContext("13800138000")).thenReturn(accessContext());
        String key = "018b3786-550e-48ed-a2b9-8f5b81783735";
        MedicationCheckinRecord prior = checkinRecord(701L, 601L, true);
        prior.setResult("TAKEN");
        when(medicationCheckinRecordMapper.selectByClientRequestId(1L, 101L, key, false)).thenReturn(prior);

        CheckinSubmitRequest request = new CheckinSubmitRequest();
        request.setDoseTaskId(601L);
        request.setClientRequestId(key);
        request.setResult("MISSED");
        assertThatThrownBy(() -> appMedicationService.submitCheckin("13800138000", request))
                .isInstanceOf(BusinessException.class).hasMessage("CHECKIN_REQUEST_ID_REUSED")
                .extracting("code").isEqualTo(409);
        verify(medicationDoseTaskMapper, never()).selectByIdForUpdate(any(), any());
        verify(medicationCheckinRecordMapper, never()).insert(any());
    }

    @Test
    void shouldConvertBeijingWallTimeAcrossUtcMidnight() {
        MedicationPlan plan = new MedicationPlan();
        MedicationPlanItem item = new MedicationPlanItem();
        var task = MedicationTaskFactory.create(plan, item, LocalDate.of(2026, 10, 6),
                LocalTime.of(0, 5), LocalDateTime.now(ZoneOffset.UTC), "test");
        assertThat(task.getTaskDate()).isEqualTo(LocalDate.of(2026, 10, 6));
        assertThat(task.getScheduledAt()).isEqualTo(LocalDateTime.of(2026, 10, 5, 16, 5));
        assertThat(task.getLockedAfter()).isEqualTo(LocalDateTime.of(2026, 10, 6, 16, 5));
    }

    @Test
    void shouldFillSevenDaysForLongRunningPlanWithoutDuplicates() {
        when(appPatientService.requireAccessContext("13800138000")).thenReturn(accessContext());
        MedicationPlan plan = new MedicationPlan();
        plan.setId(301L); plan.setPatientId(201L); plan.setTenantId(1L);
        plan.setVersionNo(2); plan.setStatus("ACTIVE");
        plan.setEffectiveFrom(LocalDateTime.now(ZoneOffset.UTC).minusDays(90));
        when(medicationPlanMapper.selectActiveByPatientId(1L, 201L)).thenReturn(plan);
        when(medicationPlanMapper.selectByIdForUpdate(1L, 301L)).thenReturn(plan);
        MedicationPlanItem item = new MedicationPlanItem();
        item.setId(401L); item.setTimePointsJson("[\"08:00\",\"20:00\"]");
        when(medicationPlanItemMapper.selectByPlanId(1L, 301L)).thenReturn(List.of(item));
        List<MedicationDoseTask> saved = new ArrayList<>();
        when(medicationDoseTaskMapper.selectByPlanIdAndDateRange(eq(1L), eq(301L), any(), any()))
                .thenAnswer(i -> List.copyOf(saved));
        doAnswer(i -> { saved.add(i.getArgument(0)); return 1; }).when(medicationDoseTaskMapper).insert(any());
        assertThat(appMedicationService.getReminderWindow("13800138000").tasks()).hasSize(14);
        assertThat(appMedicationService.getReminderWindow("13800138000").tasks()).hasSize(14);
        verify(medicationDoseTaskMapper, times(14)).insert(any());
    }

    @Test
    void shouldRejectOfflineEntryForReplacedPlan() {
        when(appPatientService.requireAccessContext("13800138000")).thenReturn(accessContext());
        when(medicationDoseTaskMapper.selectByIdForUpdate(1L, 601L))
                .thenReturn(doseTask(601L, "PENDING", LocalDateTime.now(ZoneOffset.UTC)));
        MedicationPlan plan = new MedicationPlan(); plan.setId(999L);
        when(medicationPlanMapper.selectActiveByPatientId(1L, 201L)).thenReturn(plan);
        CheckinSubmitRequest request = new CheckinSubmitRequest();
        request.setDoseTaskId(601L); request.setResult("TAKEN");
        request.setClientRequestId("018b3786-550e-48ed-a2b9-8f5b81783735");
        assertThatThrownBy(() -> appMedicationService.submitCheckin("13800138000", request)).hasMessage("DOSE_TASK_CANCELLED");
        verify(medicationCheckinRecordMapper, never()).insert(any());
    }

    @Test
    void shouldReplayCommittedEntryEvenWhenTaskIsNoLongerAvailable() {
        when(appPatientService.requireAccessContext("13800138000")).thenReturn(accessContext());
        MedicationCheckinRecord prior = checkinRecord(701L, 601L, true);
        prior.setResult("TAKEN");
        prior.setActualTakenAt(LocalDateTime.of(2026, 10, 6, 0, 0));
        String key = "018b3786-550e-48ed-a2b9-8f5b81783735";
        when(medicationCheckinRecordMapper.selectByClientRequestId(1L, 101L, key, false)).thenReturn(prior);
        CheckinSubmitRequest request = new CheckinSubmitRequest();
        request.setDoseTaskId(601L); request.setResult("TAKEN"); request.setClientRequestId(key);
        assertThat(appMedicationService.submitCheckin("13800138000", request).getId()).isEqualTo(701L);
        verify(medicationDoseTaskMapper, never()).selectByIdForUpdate(any(), any());
    }

    private AppPatientService.AccessContext accessContext() {
        AppAccount account = new AppAccount();
        account.setId(101L);
        account.setMobile("13800138000");
        account.setAccountType("PATIENT");

        Patient patient = new Patient();
        patient.setId(201L);
        patient.setAppAccountId(101L);

        return new AppPatientService.AccessContext(account, patient, "PATIENT");
    }

    private MedicationCheckinRecord checkinRecord(Long id, Long doseTaskId, boolean effective) {
        MedicationCheckinRecord record = new MedicationCheckinRecord();
        record.setId(id);
        record.setDoseTaskId(doseTaskId);
        record.setPatientId(201L);
        record.setIsEffective(effective);
        return record;
    }

    private MedicationDoseTask doseTask(Long id, LocalDateTime lockedAfter) {
        MedicationDoseTask task = new MedicationDoseTask();
        task.setId(id);
        task.setPatientId(201L);
        task.setLockedAfter(lockedAfter);
        task.setStatus("COMPLETED");
        return task;
    }

    private MedicationDoseTask doseTask(Long id, String status, LocalDateTime scheduledAt) {
        MedicationDoseTask task = new MedicationDoseTask();
        task.setId(id);
        task.setPatientId(201L);
        task.setPlanId(301L);
        task.setPlanItemId(401L);
        task.setTaskDate(scheduledAt.toLocalDate());
        task.setScheduledAt(scheduledAt);
        task.setStatus(status);
        task.setNotificationStatus("PENDING");
        task.setLockedAfter(scheduledAt.plusHours(24));
        task.setDrugName("Amlodipine");
        task.setDosage("5mg");
        task.setFrequencyCode("QD");
        return task;
    }
}
