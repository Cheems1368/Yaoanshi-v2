package com.medicine.service.admin;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.medicine.api.dto.ddi.AdminDdiScreenResult;
import com.medicine.api.dto.medication.DoseAdherenceDTO;
import com.medicine.api.dto.medication.DoseTaskDTO;
import com.medicine.api.dto.medication.MedicationPlanDTO;
import com.medicine.api.dto.medication.PlanActivationRequest;
import com.medicine.api.dto.medication.PlanActivationRequest.DosageConfirmation;
import com.medicine.common.exception.BusinessException;
import com.medicine.common.exception.ErrorCode;
import com.medicine.domain.common.BaseEntity;
import com.medicine.domain.identity.Patient;
import com.medicine.domain.medication.MedicationDoseTask;
import com.medicine.domain.medication.MedicationPlan;
import com.medicine.domain.medication.MedicationPlanEvent;
import com.medicine.domain.medication.MedicationPlanItem;
import com.medicine.repository.helporder.HelpOrderMapper;
import com.medicine.repository.identity.PatientMapper;
import com.medicine.repository.medication.MedicationDoseTaskMapper;
import com.medicine.repository.medication.MedicationPlanEventMapper;
import com.medicine.repository.medication.MedicationPlanItemMapper;
import com.medicine.repository.medication.MedicationPlanMapper;
import com.medicine.service.app.AppDdiScreeningService;
import com.medicine.service.auth.JwtClaims;
import com.medicine.service.auth.ProfessionalIdentityService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import com.medicine.domain.medication.MedicationTaskFactory;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.regex.Pattern;

@Service
public class AdminMedicationPlanService {

    private static final Pattern HH_MM_PATTERN = Pattern.compile("^([01]\\d|2[0-3]):[0-5]\\d$");

    private static final Set<String> ADMIN_ROLES = Set.of("admin", "tenant_admin", "super_admin");

    private final MedicationPlanMapper medicationPlanMapper;
    private final MedicationPlanItemMapper medicationPlanItemMapper;
    private final MedicationPlanEventMapper medicationPlanEventMapper;
    private final MedicationDoseTaskMapper medicationDoseTaskMapper;
    private final ProfessionalIdentityService professionalIdentityService;
    private final AppDdiScreeningService appDdiScreeningService;
    private final HelpOrderMapper helpOrderMapper;
    private final AdminSelfReportedMedicationService reports;
    private final ObjectMapper objectMapper;
    private final AdminMedicationAdherenceService adherenceService;
    private final PatientMapper patientMapper;

    public AdminMedicationPlanService(
            MedicationPlanMapper medicationPlanMapper,
            MedicationPlanItemMapper medicationPlanItemMapper,
            MedicationPlanEventMapper medicationPlanEventMapper,
            MedicationDoseTaskMapper medicationDoseTaskMapper,
            ProfessionalIdentityService professionalIdentityService,
            AppDdiScreeningService appDdiScreeningService,
            HelpOrderMapper helpOrderMapper,
            AdminSelfReportedMedicationService reports,
            ObjectMapper objectMapper,
            AdminMedicationAdherenceService adherenceService,
            PatientMapper patientMapper
    ) {
        this.medicationPlanMapper = medicationPlanMapper;
        this.medicationPlanItemMapper = medicationPlanItemMapper;
        this.medicationPlanEventMapper = medicationPlanEventMapper;
        this.medicationDoseTaskMapper = medicationDoseTaskMapper;
        this.professionalIdentityService = professionalIdentityService;
        this.appDdiScreeningService = appDdiScreeningService;
        this.helpOrderMapper = helpOrderMapper;
        this.reports = reports;
        this.objectMapper = objectMapper;
        this.adherenceService = adherenceService;
        this.patientMapper = patientMapper;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public MedicationPlanDTO createPlan(JwtClaims claims, MedicationPlanDTO request) {
        if (request == null || request.getPatientId() == null) throw new BusinessException(400, "BAD_REQUEST");
        Long pharmacistId = requirePlanAccess(claims, request.getPatientId(), true);
        MedicationPlan latest = medicationPlanMapper.selectLatestByPatientId(tenant(claims), request.getPatientId());
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        MedicationPlan plan = new MedicationPlan();
        plan.setPatientId(request.getPatientId());
        plan.setPlanName(requireText(request.getPlanName()));
        plan.setVersionNo(latest == null ? 1 : latest.getVersionNo() + 1);
        String requestedStatus = normalizeStatus(request.getStatus(), "DRAFT");
        var sources = validateDraftItems(request.getItems());
        if (!sources.isEmpty() && !"DRAFT".equals(requestedStatus)) {
            throw new BusinessException(400, "转入自报药物请先保存草稿，再确认启用");
        }
        boolean activate = "ACTIVE".equals(requestedStatus);
        if (!activate && !"DRAFT".equals(requestedStatus)) throw new BusinessException(400, "仅可创建草稿或启用新计划");
        plan.setStatus(activate ? "DRAFT" : requestedStatus);
        plan.setSourceType(StringUtils.hasText(request.getSourceType()) ? request.getSourceType().trim() : "MANUAL");
        plan.setSourcePrescriptionId(request.getSourcePrescriptionId());
        plan.setEffectiveFrom(parseDateTime(request.getEffectiveFrom(), now).withNano(0));
        plan.setEffectiveTo(parseDateTime(request.getEffectiveTo(), null));
        plan.setNotes(blankToNull(request.getNotes()));
        plan.setCreatedByPharmacistId(pharmacistId);
        applyAudit(tenant(claims), plan, "admin-med-plan", now);
        medicationPlanMapper.insert(plan);
        replaceItems(plan, request.getItems(), now);
        appendEvent(plan.getTenantId(), plan.getId(), "CREATED", request.getNotes(), "PHARMACIST", pharmacistId, now);
        if (activate) {
            activateInternal(claims, plan, items(plan), pharmacistId, currentId(plan), new PlanActivationRequest(null, request.getExpectedActivePlanId()));
        } else if (!sources.isEmpty()) {
            reports.validateSources(claims, plan, items(plan), false);
        }
        return getPlan(claims, plan.getId());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public MedicationPlanDTO updatePlan(JwtClaims claims, Long id, MedicationPlanDTO request) {
        if (request == null) throw new BusinessException(400, "BAD_REQUEST");
        Long tenantId = tenant(claims);
        MedicationPlan existing = requirePlan(claims, id);
        Long pharmacistId = requirePlanAccess(claims, existing.getPatientId(), true);
        existing = medicationPlanMapper.selectByIdForUpdate(tenantId, id);
        if (existing == null) {
            throw new BusinessException(ErrorCode.MED_PLAN_NOT_FOUND.getCode(), ErrorCode.MED_PLAN_NOT_FOUND.getMessage());
        }
        if ("DRAFT".equals(existing.getStatus()) && "DRAFT".equals(normalizeStatus(request.getStatus(), "DRAFT"))) {
            validateDraftItems(request.getItems());
            LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
            if (StringUtils.hasText(request.getPlanName())) existing.setPlanName(request.getPlanName().trim());
            if (StringUtils.hasText(request.getSourceType())) existing.setSourceType(request.getSourceType().trim());
            if (request.getSourcePrescriptionId() != null) existing.setSourcePrescriptionId(request.getSourcePrescriptionId());
            existing.setEffectiveFrom(parseDateTime(request.getEffectiveFrom(), existing.getEffectiveFrom()).withNano(0));
            existing.setEffectiveTo(parseDateTime(request.getEffectiveTo(), existing.getEffectiveTo()));
            existing.setNotes(blankToNull(request.getNotes()));
            existing.setUpdater("admin-med-plan");
            existing.setUpdateTime(now);
            if (medicationPlanMapper.update(existing) != 1) throw new BusinessException(409, "计划版本已变化，请刷新后重试");
            medicationPlanItemMapper.softDeleteByPlanId(tenantId, id, "admin-med-plan", now);
            replaceItems(existing, request.getItems(), now);
            if (request.getItems().stream().anyMatch(item -> item.getSourceSelfReportedMedicationId() != null)) {
                reports.validateSources(claims, existing, items(existing), false);
            }
            appendEvent(tenantId, id, "DRAFT_UPDATED", request.getNotes(), "PHARMACIST", pharmacistId, now);
            return getPlan(claims, id);
        }
        MedicationPlanDTO copy = new MedicationPlanDTO();
        copy.setPatientId(existing.getPatientId());
        copy.setPlanName(StringUtils.hasText(request.getPlanName()) ? request.getPlanName() : existing.getPlanName());
        copy.setStatus(request.getStatus());
        copy.setExpectedActivePlanId(request.getExpectedActivePlanId());
        copy.setSourceType(StringUtils.hasText(request.getSourceType()) ? request.getSourceType() : existing.getSourceType());
        copy.setSourcePrescriptionId(request.getSourcePrescriptionId() == null ? existing.getSourcePrescriptionId() : request.getSourcePrescriptionId());
        copy.setEffectiveFrom(StringUtils.hasText(request.getEffectiveFrom()) ? request.getEffectiveFrom() : formatDateTime(existing.getEffectiveFrom()));
        copy.setEffectiveTo(StringUtils.hasText(request.getEffectiveTo()) ? request.getEffectiveTo() : formatDateTime(existing.getEffectiveTo()));
        copy.setNotes(request.getNotes());
        copy.setItems(request.getItems());
        return createPlan(claims, copy);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public MedicationPlanDTO activatePlan(JwtClaims claims, Long id, PlanActivationRequest request) {
        MedicationPlan existing = requirePlan(claims, id);
        Long pharmacistId = requirePlanAccess(claims, existing.getPatientId(), true);
        MedicationPlan plan = medicationPlanMapper.selectByIdForUpdate(tenant(claims), id);
        if (plan == null || !existing.getPatientId().equals(plan.getPatientId())) {
            throw new BusinessException(400, "计划已变化，请刷新");
        }
        Long activeId = currentId(plan);
        if (id.equals(activeId)) {
            plan.setPatientName(existing.getPatientName());
            return toPlanDto(plan);
        }
        activateInternal(claims, plan, items(plan), pharmacistId, activeId, request);
        return getPlan(claims, id);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public MedicationPlanDTO stopPlan(JwtClaims claims, Long id) {
        MedicationPlan existing = requirePlan(claims, id);
        Long pharmacistId = requirePlanAccess(claims, existing.getPatientId(), true);
        MedicationPlan plan = medicationPlanMapper.selectByIdForUpdate(tenant(claims), id);
        if (plan == null || !Objects.equals(existing.getPatientId(), plan.getPatientId())) {
            throw new BusinessException(ErrorCode.MED_PLAN_NOT_FOUND.getCode(), ErrorCode.MED_PLAN_NOT_FOUND.getMessage());
        }
        if ("STOPPED".equals(plan.getStatus())) return toPlanDto(plan);
        if (!"ACTIVE".equals(plan.getStatus())) throw new BusinessException(409, "PLAN_NOT_ACTIVE");
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        plan.setStatus("STOPPED");
        plan.setUpdateTime(now);
        plan.setUpdater("admin-med-plan");
        medicationPlanMapper.update(plan);
        medicationDoseTaskMapper.cancelFutureTasksForPlan(plan.getTenantId(), plan.getPatientId(), plan.getId(), now, "admin-med-plan");
        appendEvent(plan.getTenantId(), plan.getId(), "STOPPED", "Plan stopped", "PHARMACIST", pharmacistId, now);
        return toPlanDto(plan);
    }

    public List<DoseTaskDTO> getActivationConflicts(JwtClaims claims, Long id) {
        MedicationPlan plan = requireAccessiblePlan(claims, id);
        return findActivationConflicts(plan, LocalDateTime.now(ZoneOffset.UTC));
    }

    private List<DoseTaskDTO> findActivationConflicts(MedicationPlan plan, LocalDateTime now) {
        MedicationPlan old = medicationPlanMapper.selectActiveByPatientId(plan.getTenantId(), plan.getPatientId());
        if (old == null || old.getId().equals(plan.getId())) return List.of();
        return medicationDoseTaskMapper.selectFutureTakenTasks(plan.getTenantId(), plan.getPatientId(), old.getId(), now)
                .stream().map(this::toDoseTaskDto).toList();
    }

    private void applyFirstExecutions(MedicationPlan plan, PlanActivationRequest request, LocalDateTime now, Long pharmacistId) {
        List<MedicationPlanItem> items = medicationPlanItemMapper.selectByPlanId(plan.getTenantId(), plan.getId());
        Map<Long, String> selections = request == null ? null : request.getFirstExecutionAtByItemId();
        if (selections == null || selections.size() != items.size() || !StringUtils.hasText(request.getConflictReason())) {
            throw new BusinessException(409, "PLAN_FIRST_EXECUTION_REQUIRED");
        }
        for (MedicationPlanItem item : items) {
            String value = selections.get(item.getId());
            LocalDateTime selected;
            try {
                selected = parseDateTime(value, null);
            } catch (RuntimeException ex) {
                throw new BusinessException(400, "PLAN_FIRST_EXECUTION_INVALID");
            }
            if (selected == null || !selected.isAfter(now) ||
                    (plan.getEffectiveTo() != null && selected.isAfter(plan.getEffectiveTo()))) {
                throw new BusinessException(400, "PLAN_FIRST_EXECUTION_INVALID");
            }
            String localTimePoint = selected.atOffset(ZoneOffset.UTC).atZoneSameInstant(MedicationTaskFactory.PLAN_ZONE).toLocalTime().toString();
            if (!parseTimePoints(item.getTimePointsJson()).contains(localTimePoint)) {
                throw new BusinessException(400, "PLAN_FIRST_EXECUTION_INVALID");
            }
            item.setFirstExecutionAt(selected);
            item.setUpdater("admin-med-plan");
            item.setUpdateTime(now);
            medicationPlanItemMapper.updateFirstExecution(item);
        }
        appendEvent(plan.getTenantId(), plan.getId(), "FIRST_EXECUTION_SELECTED", request.getConflictReason().trim(),
                "PHARMACIST", pharmacistId, now);
    }

    @Transactional
    public void maintainPatientTasks(Long tenantId, Long patientId) {
        if (helpOrderMapper.lockPatient(tenantId, patientId) == null) return;
        MedicationPlan plan = medicationPlanMapper.selectActiveByPatientId(tenantId, patientId);
        if (plan != null) generateTasks(plan, items(plan), LocalDateTime.now(ZoneOffset.UTC));
    }

    public AdminDdiScreenResult ddiCheckForPlan(JwtClaims claims, Long id) {
        MedicationPlan plan = requireAccessiblePlan(claims, id);
        List<MedicationPlanItem> items = items(plan);
        if (!"ACTIVE".equals(plan.getStatus())) reports.validateSources(claims, plan, items, false);
        Long activeId = currentId(plan);
        AdminDdiScreenResult result = screenPlan(plan, items);
        result.setExpectedActivePlanId(activeId);
        return result;
    }

    private Long currentId(MedicationPlan plan) {
        List<Long> ids = medicationPlanMapper.activeIds(plan.getTenantId(), plan.getPatientId());
        if (ids.size() > 1) throw new BusinessException(409, "存在多份生效计划，请先人工核对");
        return ids.isEmpty() ? null : ids.get(0);
    }

    private List<MedicationPlanItem> items(MedicationPlan plan) {
        return medicationPlanItemMapper.selectByPlanId(plan.getTenantId(), plan.getId());
    }

    private AdminDdiScreenResult screenPlan(MedicationPlan plan, List<MedicationPlanItem> items) {
        ErrorCode failure = ErrorCode.MED_PLAN_DDI_SCREENING_FAILED;
        try {
            List<String> drugNames = items.stream()
                    .map(MedicationPlanItem::getDrugName)
                    .filter(StringUtils::hasText)
                    .distinct()
                    .toList();
            if (!drugNames.isEmpty()) {
                AdminDdiScreenResult result = appDdiScreeningService.screenPlanDrugsDetailed(
                        plan.getTenantId(), plan.getPatientId(), drugNames, items.stream()
                                .map(MedicationPlanItem::getSourceSelfReportedMedicationId)
                                .filter(Objects::nonNull).collect(Collectors.toSet()));
                if (result != null && result.getAlerts() != null
                        && result.getAlerts().stream().allMatch(card -> card != null && StringUtils.hasText(card.getCardKey()))) {
                    return result;
                }
            }
        } catch (RuntimeException ex) {
            throw new BusinessException(failure.getCode(), failure.getMessage());
        }
        throw new BusinessException(failure.getCode(), failure.getMessage());
    }

    public MedicationPlanDTO getPlan(JwtClaims claims, Long id) {
        return toPlanDto(requireAccessiblePlan(claims, id));
    }

    public List<DoseTaskDTO> getPlanTasks(JwtClaims claims, Long id, String dateFrom, String dateTo) {
        MedicationPlan plan = requireAccessiblePlan(claims, id);
        LocalDate from = StringUtils.hasText(dateFrom) ? LocalDate.parse(dateFrom) : LocalDate.now().minusDays(7);
        LocalDate to = StringUtils.hasText(dateTo) ? LocalDate.parse(dateTo) : LocalDate.now().plusDays(30);
        return medicationDoseTaskMapper.selectByPlanIdAndDateRange(tenant(claims), plan.getId(), from, to).stream().map(this::toDoseTaskDto).toList();
    }

    public String buildAdherenceReport(JwtClaims claims, Long id, String days, String dateFrom, String dateTo) {
        MedicationPlan plan = requireAccessiblePlan(claims, id);
        DoseAdherenceDTO summary = adherenceService.summarizePlan(tenant(claims), plan.getPatientId(), plan.getId(),
                days, dateFrom, dateTo);
        var timing = new AdherenceService(medicationDoseTaskMapper).summarizeRange(tenant(claims),
                plan.getPatientId(), plan.getId(), LocalDate.parse(summary.from()), LocalDate.parse(summary.to()),
                OffsetDateTime.parse(summary.asOf()).withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime());
        return "planId,from,to,totalTasks,completedTasks,adherenceRate,missedTasks,skippedTasks,unrecordedTasks,reviewTasks,asOf,onTimeDueTasks,onTimeTakenTasks,earlyOver60Minutes,selfReportedOnTimeRate\n"
                + id + "," + summary.from() + "," + summary.to() + "," + summary.totalTasks() + "," + summary.completedTasks()
                + "," + (summary.adherenceRate() == null ? "" : summary.adherenceRate().toPlainString())
                + "," + summary.missedTasks() + "," + summary.skippedTasks() + "," + summary.unrecordedTasks()
                + "," + summary.reviewTasks() + "," + summary.asOf()
                + "," + timing.dueTasks() + "," + timing.onTimeTakenTasks() + "," + timing.earlyOver60Minutes()
                + "," + (timing.selfReportedOnTimeRate() == null ? "" :
                String.format(java.util.Locale.ROOT, "%.2f", timing.selfReportedOnTimeRate()));
    }

    private void activateInternal(JwtClaims claims, MedicationPlan plan, List<MedicationPlanItem> items,
                                  Long pharmacistId, Long activeId, PlanActivationRequest request) {
        if (!"DRAFT".equals(plan.getStatus())) throw new BusinessException(409, "该版本不可启用，请刷新后重新复核");
        if (!Objects.equals(activeId, request == null ? null : request.getExpectedActivePlanId())) {
            throw new BusinessException(409, "生效计划已变化，请刷新后重新复核");
        }
        var transfers = reports.validateSources(claims, plan, items, true);
        List<DosageConfirmation> confirmations = request == null || request.getDosageConfirmations() == null
                ? List.of() : request.getDosageConfirmations();
        var required = new HashSet<DosageConfirmation>();
        for (var transfer : transfers) {
            var source = transfer.source();
            var item = transfer.item();
            if (!Objects.equals(source.getDosage(), item.getDosage())) {
                required.add(new DosageConfirmation(item.getId(), source.getId(), source.getDosage(), item.getDosage()));
            }
        }
        if (confirmations.size() != required.size() || !required.equals(new HashSet<>(confirmations))) {
            throw new BusinessException(400, "请重新确认自报药物的原剂量和计划剂量");
        }
        var screening = screenPlan(plan, items);
        Set<String> requiredKeys = screening.getAlerts().stream().map(alert -> alert.getCardKey()).collect(Collectors.toSet());
        Set<String> confirmedKeys = request == null || request.getAcknowledgedRiskKeys() == null ? Set.of()
                : Set.copyOf(request.getAcknowledgedRiskKeys());
        if (!requiredKeys.equals(confirmedKeys)) throw new BusinessException(409, "DDI_CONFIRM_REQUIRED");
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC).withNano(0);
        List<DoseTaskDTO> conflicts = findActivationConflicts(plan, now);
        if (!conflicts.isEmpty()) {
            applyFirstExecutions(plan, request, now, pharmacistId);
            items = items(plan);
        }
        if (!requiredKeys.isEmpty()) {
            appendEvent(plan.getTenantId(), plan.getId(), "DDI_CONFIRMED", writeTimePoints(requiredKeys.stream().sorted().toList()),
                    "PHARMACIST", pharmacistId, now);
        }
        if (plan.getEffectiveFrom().isAfter(now)) {
            throw new BusinessException(400, "尚未到生效时间，请保留草稿，到时手动启用");
        }
        if (plan.getEffectiveTo() != null && plan.getEffectiveTo().isBefore(now)) {
            throw new BusinessException(400, "计划已过期，请调整有效期");
        }
        Long tenantId = plan.getTenantId();
        Long patientId = plan.getPatientId();
        if (activeId != null) {
            if (medicationPlanMapper.replaceActive(tenantId, patientId, activeId, now) != 1) {
                throw new BusinessException(409, "生效计划已变化，请刷新后重新复核");
            }
            medicationDoseTaskMapper.softDeleteFutureTasks(tenantId, patientId, activeId, "admin-med-plan", now);
            appendEvent(tenantId, activeId, "REPLACED", "Replaced by " + plan.getId(), "PHARMACIST", pharmacistId, now);
            plan.setEffectiveFrom(now);
        }
        plan.setStatus("ACTIVE");
        plan.setConfirmedAt(now);
        plan.setUpdater("admin-med-plan");
        plan.setUpdateTime(now);
        if (medicationPlanMapper.update(plan) != 1) throw new BusinessException(400, "计划启用失败");
        generateTasks(plan, items, now);
        transfers.forEach(transfer -> reports.completeTransfer(transfer, claims, pharmacistId, now));
        appendEvent(plan.getTenantId(), plan.getId(), "ACTIVATED", "Plan activated", "PHARMACIST", pharmacistId, now);
    }

    private void generateTasks(MedicationPlan plan, List<MedicationPlanItem> items, LocalDateTime now) {
        LocalDate start = plan.getEffectiveFrom().atOffset(ZoneOffset.UTC).atZoneSameInstant(MedicationTaskFactory.PLAN_ZONE).toLocalDate();
        LocalDate horizon = now.atOffset(ZoneOffset.UTC).atZoneSameInstant(MedicationTaskFactory.PLAN_ZONE).toLocalDate().plusDays(29);
        LocalDate end = plan.getEffectiveTo() == null ? horizon : plan.getEffectiveTo().atOffset(ZoneOffset.UTC).atZoneSameInstant(MedicationTaskFactory.PLAN_ZONE).toLocalDate();
        if (end.isBefore(start)) {
            end = start;
        }
        if (end.isAfter(horizon)) {
            end = horizon;
        }

        for (MedicationPlanItem item : items) {
            List<String> timePoints = parseTimePoints(item.getTimePointsJson());
            for (LocalDate cursor = start; !cursor.isAfter(end); cursor = cursor.plusDays(1)) {
                for (String timePoint : timePoints) {
                    LocalTime parsedTime;
                    try {
                        parsedTime = LocalTime.parse(timePoint.trim());
                    } catch (DateTimeParseException e) {
                        throw new BusinessException(ErrorCode.MED_PLAN_INVALID_TIME_POINT.getCode(),
                                "药品「" + item.getDrugName() + "」的服药时间「" + timePoint + "」格式错误，需为 HH:mm");
                    }
                    MedicationDoseTask task = MedicationTaskFactory.create(plan, item, cursor, parsedTime, now, "admin-med-plan");
                    if (item.getFirstExecutionAt() != null && task.getScheduledAt().isBefore(item.getFirstExecutionAt())) continue;
                    task.setDelayedGenerated(!task.getScheduledAt().isAfter(now));
                    if (!task.getScheduledAt().isAfter(now)) task.setNotificationStatus("NOT_REQUIRED");
                    if (task.getScheduledAt().isBefore(plan.getEffectiveFrom())
                            || (plan.getEffectiveTo() != null && task.getScheduledAt().isAfter(plan.getEffectiveTo()))) continue;
                    if (medicationDoseTaskMapper.insert(task) != 1) throw new BusinessException(400, "服药任务写入失败");
                }
            }
        }
    }

    private Set<Long> validateDraftItems(List<MedicationPlanDTO.ItemDTO> items) {
        if (items == null || items.isEmpty()) throw new BusinessException(400, "BAD_REQUEST");
        Set<Long> sources = new HashSet<>();
        for (var item : items) {
            if (item == null) throw new BusinessException(400, "BAD_REQUEST");
            Long id = item.getSourceSelfReportedMedicationId();
            if (id != null && !sources.add(id)) {
                throw new BusinessException(400, "同一自报来源只能关联一个计划项");
            }
        }
        return sources;
    }

    private void replaceItems(MedicationPlan plan, List<MedicationPlanDTO.ItemDTO> items, LocalDateTime now) {
        int sortOrder = 0;
        for (MedicationPlanDTO.ItemDTO itemDto : items) {
            validateTimePoints(itemDto.getTimePoints(), itemDto.getDrugName());
            MedicationPlanItem item = new MedicationPlanItem();
            item.setPlanId(plan.getId());
            item.setSourceSelfReportedMedicationId(itemDto.getSourceSelfReportedMedicationId());
            item.setDrugName(requireText(itemDto.getDrugName()));
            item.setDrugSpec(blankToNull(itemDto.getDrugSpec()));
            item.setDosage(requireText(itemDto.getDosage()));
            item.setFrequencyCode(requireText(itemDto.getFrequencyCode()));
            item.setTimePointsJson(writeTimePoints(itemDto.getTimePoints()));
            item.setMealRelation(blankToNull(itemDto.getMealRelation()));
            item.setRoute(blankToNull(itemDto.getRoute()));
            item.setInstructions(blankToNull(itemDto.getInstructions()));
            item.setSortOrder(sortOrder++);
            applyAudit(plan.getTenantId(), item, "admin-med-plan", now);
            medicationPlanItemMapper.insert(item);
        }
    }

    private void validateTimePoints(List<String> timePoints, String drugName) {
        if (timePoints == null || timePoints.isEmpty()) {
            throw new BusinessException(ErrorCode.MED_PLAN_INVALID_TIME_POINT.getCode(),
                    "药品「" + (drugName != null ? drugName.trim() : "") + "」缺少服药时间，请填写 HH:mm 格式，例如 08:00,20:00");
        }
        for (String tp : timePoints) {
            if (tp == null || !HH_MM_PATTERN.matcher(tp.trim()).matches()) {
                throw new BusinessException(ErrorCode.MED_PLAN_INVALID_TIME_POINT.getCode(),
                        "药品「" + (drugName != null ? drugName.trim() : "") + "」的服药时间「" + tp + "」格式错误，需为 HH:mm（24小时制），例如 08:00,20:00");
            }
        }
    }

    private void appendEvent(Long tenantId, Long planId, String eventType, String content, String operatorType, Long operatorId, LocalDateTime now) {
        MedicationPlanEvent event = new MedicationPlanEvent();
        event.setPlanId(planId);
        event.setEventType(eventType);
        event.setContent(blankToNull(content));
        event.setOperatorType(operatorType);
        event.setOperatorId(operatorId);
        applyAudit(tenantId, event, "admin-med-plan", now);
        if (medicationPlanEventMapper.insert(event) != 1) throw new BusinessException(400, "计划事件写入失败");
    }

    private Long tenant(JwtClaims claims) {
        if (claims == null || !claims.isProfessional() || claims.getTenantId() == null) {
            throw new BusinessException(ErrorCode.ADMIN_AUTH_INVALID.getCode(), ErrorCode.ADMIN_AUTH_INVALID.getMessage());
        }
        return claims.getTenantId();
    }

    private MedicationPlan requirePlan(JwtClaims claims, Long id) {
        MedicationPlan plan = medicationPlanMapper.selectById(tenant(claims), id);
        if (plan == null) {
            throw new BusinessException(ErrorCode.MED_PLAN_NOT_FOUND.getCode(), ErrorCode.MED_PLAN_NOT_FOUND.getMessage());
        }
        return plan;
    }

    private MedicationPlan requireAccessiblePlan(JwtClaims claims, Long id) {
        MedicationPlan plan = requirePlan(claims, id);
        requirePlanAccess(claims, plan.getPatientId(), false);
        return plan;
    }

    private Long requirePlanAccess(JwtClaims claims, Long patientId, boolean write) {
        Long tenantId = tenant(claims);
        Patient patient = write ? patientMapper.lockByIdAndTenant(tenantId, patientId)
                : patientMapper.selectByIdAndTenant(tenantId, patientId);
        if (patient == null) {
            throw new BusinessException(ErrorCode.PATIENT_NOT_FOUND.getCode(), ErrorCode.PATIENT_NOT_FOUND.getMessage());
        }
        boolean admin = claims.getRoles() != null && claims.getRoles().stream()
                .filter(Objects::nonNull)
                .map(role -> role.toLowerCase(java.util.Locale.ROOT))
                .anyMatch(ADMIN_ROLES::contains);
        if (admin && !write) return null;
        if (!admin) {
            Long pharmacistId = professionalIdentityService.getOrCreatePharmacistProfile(claims).getId();
            if (pharmacistId.equals(patient.getBoundByPharmacistId())) return pharmacistId;
        }
        throw new BusinessException(ErrorCode.PATIENT_MANAGEMENT_PERMISSION_DENIED.getCode(),
                ErrorCode.PATIENT_MANAGEMENT_PERMISSION_DENIED.getMessage());
    }

    private MedicationPlanDTO toPlanDto(MedicationPlan plan) {
        MedicationPlanDTO dto = new MedicationPlanDTO();
        dto.setId(plan.getId());
        dto.setPatientId(plan.getPatientId());
        dto.setPatientName(plan.getPatientName());
        dto.setPlanName(plan.getPlanName());
        dto.setVersionNo(plan.getVersionNo());
        dto.setStatus(plan.getStatus());
        dto.setSourceType(plan.getSourceType());
        dto.setSourcePrescriptionId(plan.getSourcePrescriptionId());
        dto.setEffectiveFrom(formatDateTime(plan.getEffectiveFrom()));
        dto.setEffectiveTo(formatDateTime(plan.getEffectiveTo()));
        dto.setNotes(plan.getNotes());
        dto.setCreatedByPharmacistId(plan.getCreatedByPharmacistId());
        dto.setConfirmedAt(formatDateTime(plan.getConfirmedAt()));
        dto.setCreatedAt(formatDateTime(plan.getCreateTime()));
        dto.setItems(items(plan).stream().map(item -> {
            MedicationPlanDTO.ItemDTO itemDto = new MedicationPlanDTO.ItemDTO();
            itemDto.setId(item.getId());
            itemDto.setSourceSelfReportedMedicationId(item.getSourceSelfReportedMedicationId());
            itemDto.setSourceDosage(item.getSourceDosage());
            itemDto.setDrugName(item.getDrugName());
            itemDto.setDrugSpec(item.getDrugSpec());
            itemDto.setDosage(item.getDosage());
            itemDto.setFrequencyCode(item.getFrequencyCode());
            itemDto.setTimePoints(parseTimePoints(item.getTimePointsJson()));
            itemDto.setMealRelation(item.getMealRelation());
            itemDto.setRoute(item.getRoute());
            itemDto.setInstructions(item.getInstructions());
            itemDto.setSortOrder(item.getSortOrder());
            return itemDto;
        }).toList());
        dto.setEvents(medicationPlanEventMapper.selectByPlanId(plan.getTenantId(), plan.getId()).stream().map(event -> {
            MedicationPlanDTO.EventDTO eventDto = new MedicationPlanDTO.EventDTO();
            eventDto.setId(event.getId());
            eventDto.setEventType(event.getEventType());
            eventDto.setContent(event.getContent());
            eventDto.setEventAt(formatDateTime(event.getCreateTime()));
            eventDto.setOperatorType(event.getOperatorType());
            eventDto.setOperatorId(event.getOperatorId());
            return eventDto;
        }).toList());
        return dto;
    }

    private DoseTaskDTO toDoseTaskDto(MedicationDoseTask task) {
        DoseTaskDTO dto = new DoseTaskDTO();
        dto.setId(task.getId());
        dto.setPatientId(task.getPatientId());
        dto.setPlanId(task.getPlanId());
        dto.setPlanItemId(task.getPlanItemId());
        dto.setTaskDate(task.getTaskDate() == null ? null : task.getTaskDate().toString());
        dto.setScheduledAt(formatDateTime(task.getScheduledAt()));
        dto.setStatus(task.getStatus());
        dto.setNotificationStatus(task.getNotificationStatus());
        dto.setLastEffectiveCheckinId(task.getLastEffectiveCheckinId());
        dto.setLockedAfter(formatDateTime(task.getLockedAfter()));
        dto.setDrugName(task.getDrugName());
        dto.setDosage(task.getDosage());
        dto.setFrequencyCode(task.getFrequencyCode());
        dto.setRoute(task.getRoute());
        dto.setMealRelation(task.getMealRelation());
        dto.setInstructions(task.getInstructions());
        return dto;
    }

    private List<String> parseTimePoints(String json) {
        try {
            return objectMapper.readValue(json, objectMapper.getTypeFactory().constructCollectionType(List.class, String.class));
        } catch (Exception ex) {
            return List.of();
        }
    }

    private String writeTimePoints(List<String> timePoints) {
        try {
            return objectMapper.writeValueAsString(timePoints == null ? List.of() : timePoints);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to serialize time points", ex);
        }
    }

    private String requireText(String value) {
        if (!StringUtils.hasText(value)) {
            throw new BusinessException(400, "BAD_REQUEST");
        }
        return value.trim();
    }

    private String normalizeStatus(String value, String fallback) {
        return StringUtils.hasText(value) ? value.trim().toUpperCase() : fallback;
    }

    private String blankToNull(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }

    private LocalDateTime parseDateTime(String value, LocalDateTime fallback) {
        if (!StringUtils.hasText(value)) {
            return fallback;
        }
        return OffsetDateTime.parse(value).withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime();
    }

    private String formatDateTime(LocalDateTime value) {
        return value == null ? null : value.toInstant(ZoneOffset.UTC).toString();
    }

    private void applyAudit(Long tenantId, BaseEntity entity, String operator, LocalDateTime now) {
        entity.setCreator(operator);
        entity.setCreateTime(now);
        entity.setUpdater(operator);
        entity.setUpdateTime(now);
        entity.setDeleted(false);
        entity.setTenantId(tenantId);
    }
}
