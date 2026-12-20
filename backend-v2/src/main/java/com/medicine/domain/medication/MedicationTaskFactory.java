package com.medicine.domain.medication;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;

public final class MedicationTaskFactory {
    public static final ZoneId PLAN_ZONE = ZoneId.of("Asia/Shanghai");
    private MedicationTaskFactory() { }

    public static MedicationDoseTask create(MedicationPlan plan, MedicationPlanItem item,
            LocalDate date, LocalTime time, LocalDateTime now, String operator) {
        MedicationDoseTask task = new MedicationDoseTask();
        task.setPatientId(plan.getPatientId());
        task.setPlanId(plan.getId());
        task.setPlanItemId(item.getId());
        task.setTaskDate(date);
        task.setScheduledAt(date.atTime(time).atZone(PLAN_ZONE).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime());
        task.setStatus("PENDING");
        task.setNotificationStatus("PENDING");
        task.setLockedAfter(task.getScheduledAt().plusHours(24));
        task.setDrugName(item.getDrugName());
        task.setDosage(item.getDosage());
        task.setFrequencyCode(item.getFrequencyCode());
        task.setRoute(item.getRoute());
        task.setMealRelation(item.getMealRelation());
        task.setInstructions(item.getInstructions());
        task.setCreator(operator);
        task.setUpdater(operator);
        task.setCreateTime(now);
        task.setUpdateTime(now);
        task.setDeleted(false);
        task.setTenantId(plan.getTenantId());
        return task;
    }
}
