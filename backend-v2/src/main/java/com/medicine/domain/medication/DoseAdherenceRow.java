package com.medicine.domain.medication;

import java.time.LocalDate;

public record DoseAdherenceRow(LocalDate taskDate, Long lastEffectiveCheckinId, long effectiveRecords,
                               Long effectiveCheckinId, String result) {
}
