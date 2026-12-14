package com.yaoanshi.pharmacist;

import java.util.HashSet;
import java.util.Set;

final class NotificationPolicy {
    private final Set<Long> seen = new HashSet<>();
    static String title(String type) {
        switch (type) {
            case "HELP_ORDER_SUBMITTED":
            case "NEW_MEDICATION_REVIEW": return "有新工单";
            case "HELP_ORDER_PATIENT_REPLY": return "患者有新回复";
            case "HELP_ORDER_DOCTOR_DECISION": return "医生已给出结论";
            default: return "";
        }
    }
    boolean firstDelivery(long id, String type) {
        return id > 0 && !title(type).isEmpty() && seen.add(id);
    }
    static boolean shouldAlert(boolean foreground, long visibleOrder, long orderId) {
        return !foreground || visibleOrder != orderId;
    }
}
