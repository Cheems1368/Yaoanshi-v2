package com.yaoanshi.pharmacist;

import org.junit.Test;
import static org.junit.Assert.*;

public class NotificationPolicyTest {
    @Test public void replayAndSocketDeliveryMustNotAlertTwice() {
        NotificationPolicy policy = new NotificationPolicy();
        assertTrue(policy.firstDelivery(1, "HELP_ORDER_PATIENT_REPLY"));
        assertFalse(policy.firstDelivery(1, "HELP_ORDER_PATIENT_REPLY"));
        assertTrue(policy.firstDelivery(2, "HELP_ORDER_DOCTOR_DECISION"));
        assertTrue(policy.firstDelivery(4, "NEW_MEDICATION_REVIEW"));
        assertFalse(policy.firstDelivery(3, "HELP_ORDER_REPLY"));
    }
    @Test public void onlyAnActuallyVisibleOrderSuppressesSound() {
        assertFalse(NotificationPolicy.shouldAlert(true, 10, 10));
        assertTrue(NotificationPolicy.shouldAlert(false, 10, 10));
        assertTrue(NotificationPolicy.shouldAlert(true, 11, 10));
    }
}
