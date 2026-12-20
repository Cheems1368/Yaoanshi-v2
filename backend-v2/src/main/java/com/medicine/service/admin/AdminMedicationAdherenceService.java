package com.medicine.service.admin;

import com.medicine.api.dto.identity.PatientAdherenceSummaryDTO;
import com.medicine.api.dto.medication.DoseAdherenceDTO;
import com.medicine.common.exception.BusinessException;
import com.medicine.domain.medication.DoseAdherenceRow;
import com.medicine.domain.medication.MedicationTaskFactory;
import com.medicine.repository.medication.MedicationDoseTaskMapper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;

@Service
public class AdminMedicationAdherenceService {

    private final MedicationDoseTaskMapper taskMapper;
    private final Clock clock;

    @Autowired
    public AdminMedicationAdherenceService(MedicationDoseTaskMapper taskMapper, ObjectProvider<Clock> clockProvider) {
        this(taskMapper, clockProvider.getIfAvailable(Clock::systemUTC));
    }

    AdminMedicationAdherenceService(MedicationDoseTaskMapper taskMapper, Clock clock) {
        this.taskMapper = taskMapper;
        this.clock = clock;
    }

    PatientAdherenceSummaryDTO summarizePatient(Long tenantId, Long patientId) {
        OffsetDateTime asOf = cutoff();
        LocalDate to = asOf.toLocalDate();
        LocalDate thirtyDayFrom = to.minusDays(29);
        List<DoseAdherenceRow> rows = readRows(tenantId, patientId, null, thirtyDayFrom, to, asOf);
        DoseAdherenceDTO thirtyDay = summarize(rows, thirtyDayFrom, to, asOf);
        DoseAdherenceDTO sevenDay = summarize(rows, to.minusDays(6), to, asOf);

        PatientAdherenceSummaryDTO summary = new PatientAdherenceSummaryDTO();
        summary.setStatus(thirtyDay.totalTasks() == 0 ? "NOT_AVAILABLE" : "AVAILABLE");
        summary.setSevenDay(sevenDay);
        summary.setThirtyDay(thirtyDay);
        summary.setSevenDayAdherence(sevenDay.adherenceRate() == null ? null : sevenDay.adherenceRate().doubleValue());
        summary.setThirtyDayAdherence(thirtyDay.adherenceRate() == null ? null : thirtyDay.adherenceRate().doubleValue());
        return summary;
    }

    DoseAdherenceDTO summarizePlan(Long tenantId, Long patientId, Long planId, String days,
                                   String dateFrom, String dateTo) {
        OffsetDateTime asOf = cutoff();
        if (days != null && (dateFrom != null || dateTo != null || !List.of("7", "30").contains(days))) {
            throw new BusinessException(400, "BAD_REQUEST");
        }

        LocalDate from;
        LocalDate to;
        try {
            to = dateTo == null ? asOf.toLocalDate() : LocalDate.parse(dateTo);
            from = dateFrom == null ? to.minusDays("7".equals(days) ? 6 : 29) : LocalDate.parse(dateFrom);
        } catch (DateTimeException e) {
            throw new BusinessException(400, "BAD_REQUEST");
        }
        if (from.isAfter(to)) {
            throw new BusinessException(400, "BAD_REQUEST");
        }
        return summarize(readRows(tenantId, patientId, planId, from, to, asOf), from, to, asOf);
    }

    private OffsetDateTime cutoff() {
        return clock.instant().truncatedTo(ChronoUnit.SECONDS)
                .atZone(MedicationTaskFactory.PLAN_ZONE).toOffsetDateTime();
    }

    private List<DoseAdherenceRow> readRows(Long tenantId, Long patientId, Long planId, LocalDate from,
                                            LocalDate to, OffsetDateTime asOf) {
        LocalDateTime cutoffUtc = asOf.withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime();
        return taskMapper.selectAdherenceRows(tenantId, patientId, planId, from, to, cutoffUtc);
    }

    private DoseAdherenceDTO summarize(List<DoseAdherenceRow> rows, LocalDate from, LocalDate to, OffsetDateTime asOf) {
        long completed = 0;
        long missed = 0;
        long skipped = 0;
        long unrecorded = 0;
        long review = 0;
        for (DoseAdherenceRow row : rows) {
            if (row.taskDate().isBefore(from)) {
                continue;
            }
            if (row.effectiveRecords() == 0 && row.lastEffectiveCheckinId() == null) {
                unrecorded++;
            } else if (row.effectiveRecords() != 1 || row.lastEffectiveCheckinId() == null
                    || !Objects.equals(row.lastEffectiveCheckinId(), row.effectiveCheckinId())
                    || row.result() == null) {
                review++;
            } else {
                switch (row.result()) {
                    case "TAKEN", "ON_TIME", "DELAYED" -> completed++;
                    case "MISSED" -> missed++;
                    case "SKIPPED" -> skipped++;
                    default -> review++;
                }
            }
        }
        long total = completed + missed + skipped + unrecorded + review;
        BigDecimal rate = total == 0 ? null : BigDecimal.valueOf(completed).movePointRight(2)
                .divide(BigDecimal.valueOf(total), 2, RoundingMode.HALF_UP);
        return new DoseAdherenceDTO(from.toString(), to.toString(), asOf.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME),
                total, completed, rate, missed, skipped, unrecorded, review);
    }
}
