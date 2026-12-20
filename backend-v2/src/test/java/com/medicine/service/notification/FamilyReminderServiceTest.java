package com.medicine.service.notification;

import com.medicine.domain.identity.PatientFamilyBinding;
import com.medicine.domain.medication.MedicationDoseTask;
import com.medicine.domain.notification.FamilyReminderCandidate;
import com.medicine.repository.identity.PatientFamilyBindingMapper;
import com.medicine.repository.medication.MedicationDoseTaskMapper;
import com.medicine.repository.notification.FamilyReminderMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class FamilyReminderServiceTest {
    private final FamilyReminderMapper reminders = mock(FamilyReminderMapper.class);
    private final PatientFamilyBindingMapper bindings = mock(PatientFamilyBindingMapper.class);
    private final MedicationDoseTaskMapper tasks = mock(MedicationDoseTaskMapper.class);
    private final NotificationDispatchService notifications = mock(NotificationDispatchService.class);
    private final FamilyReminderService service = new FamilyReminderService(reminders, bindings, tasks, notifications);
    private MedicationDoseTask task;

    @BeforeEach
    void setup() {
        when(reminders.due()).thenReturn(List.of(new FamilyReminderCandidate(1L, 3L, 4L, 5L)));
        PatientFamilyBinding binding = new PatientFamilyBinding(); binding.setId(4L);
        when(bindings.selectActiveForCare(1L, 5L)).thenReturn(List.of(binding));
        task = new MedicationDoseTask(); task.setId(1L); task.setStatus("PENDING");
        task.setScheduledAt(LocalDateTime.now(ZoneOffset.UTC).minusMinutes(31));
        when(tasks.selectByIdForUpdate(1L, 1L)).thenReturn(task);
    }

    @Test
    void sendsOnceForEachBindingAndDose() {
        when(reminders.reserve(4L, 1L)).thenReturn(1, 0);
        service.scan(); service.scan();
        verify(notifications, times(1)).createAndDispatch(eq(1L), anyString(), eq("APP_ACCOUNT"), eq(5L),
                eq("MEDICATION_FAMILY_REMINDER"), eq(1L), anyMap(), any());
    }

    @Test
    void doesNotRemindBeforeThirtyMinutes() {
        task.setScheduledAt(LocalDateTime.now(ZoneOffset.UTC).minusMinutes(29));
        service.scan();
        verifyNoInteractions(notifications);
    }

    @Test
    void suppressesAlreadyHandledOrCancelledTasks() {
        task.setStatus("COMPLETED"); service.scan();
        task.setStatus("CANCELLED"); service.scan();
        verifyNoInteractions(notifications);
    }

    @Test
    void checksBindingAgainBeforeDispatch() {
        when(bindings.selectActiveForCare(1L, 5L)).thenReturn(List.of());
        service.scan();
        verifyNoInteractions(notifications);
    }
}
