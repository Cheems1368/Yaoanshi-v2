package com.medicine.service.notification;

import com.medicine.repository.identity.PatientFamilyBindingMapper;
import com.medicine.repository.medication.MedicationDoseTaskMapper;
import com.medicine.repository.notification.FamilyReminderMapper;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Map;

@Service
public class FamilyReminderService {
    private final FamilyReminderMapper reminders;
    private final PatientFamilyBindingMapper bindings;
    private final MedicationDoseTaskMapper tasks;
    private final NotificationDispatchService notifications;

    public FamilyReminderService(FamilyReminderMapper reminders, PatientFamilyBindingMapper bindings,
            MedicationDoseTaskMapper tasks, NotificationDispatchService notifications) {
        this.reminders = reminders;
        this.bindings = bindings;
        this.tasks = tasks;
        this.notifications = notifications;
    }

    @Scheduled(fixedDelay = 30000, initialDelay = 15000)
    @Transactional
    public void scan() {
        bindings.expireInvitations(1L);
        for (var candidate : reminders.due()) {
            var active = bindings.selectActiveForCare(1L, candidate.accountId());
            if (active.size() != 1 || !candidate.bindingId().equals(active.get(0).getId())) continue;
            var task = tasks.selectByIdForUpdate(1L, candidate.taskId());
            LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
            if (task == null || !"PENDING".equals(task.getStatus()) || task.getScheduledAt() == null
                    || task.getScheduledAt().plusMinutes(30).isAfter(now)) continue;
            if (reminders.reserve(candidate.bindingId(), candidate.taskId()) != 1) continue;
            notifications.createAndDispatch(1L, "family-reminder", "APP_ACCOUNT", candidate.accountId(),
                    "MEDICATION_FAMILY_REMINDER", candidate.taskId(),
                    Map.of("bindingId", candidate.bindingId(), "patientId", candidate.patientId()), now);
        }
    }
}
