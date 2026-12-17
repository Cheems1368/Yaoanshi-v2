package com.medicine.api.dto.medication;

import java.math.BigDecimal;

public record DoseAdherenceDTO(String from, String to, String asOf, long totalTasks, long completedTasks,
                               BigDecimal adherenceRate, long missedTasks, long skippedTasks,
                               long unrecordedTasks, long reviewTasks) {
}
