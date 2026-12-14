package com.medicine.service.notification;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Map;

@Component
public class CareContextNotificationListener {
    private final NotificationDispatchService notifications;
    public CareContextNotificationListener(NotificationDispatchService notifications) { this.notifications = notifications; }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void changed(CareContextChanged event) {
        notifications.createAndDispatch(1L, "family-context", "APP_ACCOUNT", event.accountId(),
                event.businessType(), event.bindingId(), Map.of(), LocalDateTime.now(ZoneOffset.UTC));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void medicationChanged(CareMedicationChanged event) {
        notifications.createAndDispatch(1L, "care-medication", "PATIENT", event.patientId(),
                "MEDICATION_STATE_CHANGED", event.taskId(), Map.of(), LocalDateTime.now(ZoneOffset.UTC));
    }
}
