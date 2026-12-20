package com.medicine.api.dto.medication;

import java.util.List;
import java.util.Map;

public class PlanActivationRequest {
    private List<DosageConfirmation> dosageConfirmations;
    private Long expectedActivePlanId;

    public record DosageConfirmation(Long planItemId, Long sourceSelfReportedMedicationId,
                                     String originalDosage, String targetDosage) {}

    public PlanActivationRequest() {}

    public PlanActivationRequest(List<DosageConfirmation> dosageConfirmations, Long expectedActivePlanId) {
        this.dosageConfirmations = dosageConfirmations;
        this.expectedActivePlanId = expectedActivePlanId;
    }

    public List<DosageConfirmation> getDosageConfirmations() { return dosageConfirmations; }
    public void setDosageConfirmations(List<DosageConfirmation> value) { dosageConfirmations = value; }
    public Long getExpectedActivePlanId() { return expectedActivePlanId; }
    public void setExpectedActivePlanId(Long value) { expectedActivePlanId = value; }

    private List<String> acknowledgedRiskKeys;
    private Map<Long, String> firstExecutionAtByItemId;
    private String conflictReason;

    public Map<Long, String> getFirstExecutionAtByItemId() {
        return firstExecutionAtByItemId;
    }

    public void setFirstExecutionAtByItemId(Map<Long, String> firstExecutionAtByItemId) {
        this.firstExecutionAtByItemId = firstExecutionAtByItemId;
    }

    public String getConflictReason() {
        return conflictReason;
    }

    public void setConflictReason(String conflictReason) {
        this.conflictReason = conflictReason;
    }

    public List<String> getAcknowledgedRiskKeys() {
        return acknowledgedRiskKeys;
    }

    public void setAcknowledgedRiskKeys(List<String> acknowledgedRiskKeys) {
        this.acknowledgedRiskKeys = acknowledgedRiskKeys;
    }
}
