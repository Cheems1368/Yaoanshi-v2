package com.medicine.api.dto.medication;

import java.util.List;

public record PlanActivationRequest(List<DosageConfirmation> dosageConfirmations, Long expectedActivePlanId) {
    public record DosageConfirmation(Long planItemId, Long sourceSelfReportedMedicationId,
                                     String originalDosage, String targetDosage) {}
}
