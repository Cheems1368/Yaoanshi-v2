package com.medicine.api.dto.medication;

import java.util.List;

public record MedicationReminderWindowDTO(Long patientId, Long planId, Integer planVersion,
        String windowStart, String windowEnd, List<DoseTaskDTO> tasks) {
}
