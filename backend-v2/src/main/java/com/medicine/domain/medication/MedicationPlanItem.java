package com.medicine.domain.medication;

import com.medicine.domain.common.BaseEntity;
import java.time.LocalDateTime;

public class MedicationPlanItem extends BaseEntity {

    private Long planId;
    private Long sourceSelfReportedMedicationId;
    public Long getSourceSelfReportedMedicationId() { return sourceSelfReportedMedicationId; }
    public void setSourceSelfReportedMedicationId(Long sourceSelfReportedMedicationId) { this.sourceSelfReportedMedicationId = sourceSelfReportedMedicationId; }

    private String sourceDosage;
    public String getSourceDosage() { return sourceDosage; }
    public void setSourceDosage(String sourceDosage) { this.sourceDosage = sourceDosage; }

    private String drugName;
    private String drugSpec;
    private String dosage;
    private String frequencyCode;
    private String timePointsJson;
    private String mealRelation;
    private String route;
    private String instructions;
    private Integer sortOrder;
    private LocalDateTime firstExecutionAt;

    public LocalDateTime getFirstExecutionAt() {
        return firstExecutionAt;
    }

    public void setFirstExecutionAt(LocalDateTime firstExecutionAt) {
        this.firstExecutionAt = firstExecutionAt;
    }

    public Long getPlanId() {
        return planId;
    }

    public void setPlanId(Long planId) {
        this.planId = planId;
    }

    public String getDrugName() {
        return drugName;
    }

    public void setDrugName(String drugName) {
        this.drugName = drugName;
    }

    public String getDrugSpec() {
        return drugSpec;
    }

    public void setDrugSpec(String drugSpec) {
        this.drugSpec = drugSpec;
    }

    public String getDosage() {
        return dosage;
    }

    public void setDosage(String dosage) {
        this.dosage = dosage;
    }

    public String getFrequencyCode() {
        return frequencyCode;
    }

    public void setFrequencyCode(String frequencyCode) {
        this.frequencyCode = frequencyCode;
    }

    public String getTimePointsJson() {
        return timePointsJson;
    }

    public void setTimePointsJson(String timePointsJson) {
        this.timePointsJson = timePointsJson;
    }

    public String getMealRelation() {
        return mealRelation;
    }

    public void setMealRelation(String mealRelation) {
        this.mealRelation = mealRelation;
    }

    public String getRoute() {
        return route;
    }

    public void setRoute(String route) {
        this.route = route;
    }

    public String getInstructions() {
        return instructions;
    }

    public void setInstructions(String instructions) {
        this.instructions = instructions;
    }

    public Integer getSortOrder() {
        return sortOrder;
    }

    public void setSortOrder(Integer sortOrder) {
        this.sortOrder = sortOrder;
    }
}
