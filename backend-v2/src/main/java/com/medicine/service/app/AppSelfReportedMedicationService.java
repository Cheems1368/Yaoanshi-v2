package com.medicine.service.app;

import com.medicine.api.dto.ddi.AppDdiScreenResult;
import com.medicine.api.dto.medication.SelfReportedMedicationCreateRequest;
import com.medicine.api.dto.medication.SelfReportedMedicationDTO;
import com.medicine.common.exception.BusinessException;
import com.medicine.common.exception.ErrorCode;
import com.medicine.domain.helporder.HelpOrder;
import com.medicine.domain.helporder.HelpOrderEvent;
import com.medicine.domain.identity.Patient;
import com.medicine.domain.medication.SelfReportedMedication;
import com.medicine.repository.helporder.HelpOrderEventMapper;
import com.medicine.repository.helporder.HelpOrderMapper;
import com.medicine.repository.medication.SelfReportedMedicationMapper;
import com.medicine.service.auth.AppPatientService;
import com.medicine.service.notification.NotificationDispatchService;
import org.springframework.stereotype.Service;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

@Service
public class AppSelfReportedMedicationService {

    private final SelfReportScreening screening;
    private final ApplicationEventPublisher events;
    private final CareOperationService careOperations;

    private static final long DEFAULT_TENANT_ID = 1L;
    private static final String OPERATOR_TAG = "app-self-report";

    private final SelfReportedMedicationMapper selfReportedMedicationMapper;
    private final HelpOrderMapper helpOrderMapper;
    private final HelpOrderEventMapper helpOrderEventMapper;
    private final AppPatientService appPatientService;

    public AppSelfReportedMedicationService(
            CareOperationService careOperations,
            SelfReportedMedicationMapper selfReportedMedicationMapper,
            HelpOrderMapper helpOrderMapper,
            HelpOrderEventMapper helpOrderEventMapper,
            SelfReportScreening screening,
            ApplicationEventPublisher events,
            AppPatientService appPatientService
    ) {
        this.careOperations = careOperations;
        this.selfReportedMedicationMapper = selfReportedMedicationMapper;
        this.helpOrderMapper = helpOrderMapper;
        this.helpOrderEventMapper = helpOrderEventMapper;
        this.screening = screening;
        this.events = events;
        this.appPatientService = appPatientService;
    }

    public record Submission(List<SelfReportedMedicationDTO> rows, AppDdiScreenResult confirmation) {}

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Submission create(String subject, SelfReportedMedicationCreateRequest request) {
        AppPatientService.AccessContext context = appPatientService.requireAccessContext(subject);
        Patient patient = context.patient();
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);

        if (request == null || request.getDrugs() == null || request.getDrugs().isEmpty()
                || request.getDrugs().stream().anyMatch(d -> d == null || !StringUtils.hasText(d.getDrugName()))) {
            throw new BusinessException(400, "BAD_REQUEST");
        }

        Long tenant = patient.getTenantId() == null ? DEFAULT_TENANT_ID : patient.getTenantId();
        helpOrderMapper.lockPatient(tenant, patient.getId());
        var names = request.getDrugs().stream().map(d -> d.getDrugName().trim()).toList();
        String token = request.getConfirmationToken();
        String hash = StringUtils.hasText(token) ? screening.digest("replay", patient, token) : null;
        if (hash != null) {
            Long prior = helpOrderMapper.confirmedOrder(tenant, hash);
            if (prior != null) {
                var rows = selfReportedMedicationMapper.selectByWorkOrderId(tenant, prior);
                if (!names.equals(rows.stream().map(SelfReportedMedication::getDrugName).toList())) {
                    throw new BusinessException(409, "DDI_CONFIRMATION_ALREADY_USED");
                }
                return new Submission(rows.stream().map(this::toDto).toList(), null);
            }
        }
        var result = screening.evaluate(tenant, patient, names, null);
        if (result != null && !result.getAlerts().isEmpty() && !screening.confirmed(patient, names, result, token)) {
            screening.issue(patient, names, result);
            return new Submission(List.of(), result);
        }
        HelpOrder order = new HelpOrder();
        order.setOrderNo(generateOrderNo());
        order.setPatientId(patient.getId());
        order.setSubmittedByType(context.operatorType());
        order.setSubmittedById(context.appAccount().getId());
        order.setCategory("NEW_MEDICATION_REVIEW");
        order.setTitle(buildTitle(request));
        order.setDescription(StringUtils.hasText(request.getNotes()) ? request.getNotes().trim() : buildTitle(request));
        order.setStatus("SUBMITTED");
        order.setConfirmationHash(hash);
        screening.apply(order, result, now);
        order.setRequiresOfflineEmergency(false);
        order.setCurrentHandlerType(null);
        order.setCurrentHandlerId(null);
        order.setResponsiblePharmacistId(patient.getBoundByPharmacistId());
        order.setAssignedDoctorId(null);
        order.setFirstRespondedAt(null);
        order.setClosedAt(null);
        order.setRejectReason(null);
        com.medicine.service.helporder.HelpOrderServicePolicy.startPharmacistWindow(order, now);
        applyAudit(order, OPERATOR_TAG, now);
        order.setTenantId(tenant);
        helpOrderMapper.insert(order);
        careOperations.record(context, "HELP_ORDER", order.getId());

        appendEvent(context, order.getId(), "SUBMITTED", null, "SUBMITTED",
                context.operatorType(), context.appAccount().getId(), order.getDescription(), now);

        // 2. Create one self_reported_medication record per drug
        List<SelfReportedMedication> created = request.getDrugs().stream()
                .map(entry -> {
                    SelfReportedMedication srm = new SelfReportedMedication();
                    srm.setPatientId(patient.getId());
                    srm.setDrugName(entry.getDrugName().trim());
                    srm.setDosage(StringUtils.hasText(entry.getDosage()) ? entry.getDosage().trim() : null);
                    srm.setStatus("PENDING");
                    srm.setNotes(StringUtils.hasText(request.getNotes()) ? request.getNotes().trim() : null);
                    srm.setOperatorType(context.operatorType());
                    srm.setOperatorAccountId(context.appAccount().getId());
                    srm.setWorkOrderId(order.getId());
                    applyAudit(srm, OPERATOR_TAG, now);
                    srm.setTenantId(tenant);
                    selfReportedMedicationMapper.insert(srm);
                    careOperations.record(context, "SELF_MEDICATION", srm.getId());
                    return srm;
                })
                .toList();

        events.publishEvent(new NotificationDispatchService.NewReview(tenant, patient.getBoundByPharmacistId(),
                order.getId(), order.getOrderNo(), patient.getId(), created.size(), now));
        return new Submission(created.stream().map(row -> toDto(row, order)).toList(), null);
    }

    public List<SelfReportedMedicationDTO> list(String subject) {
        AppPatientService.AccessContext context = appPatientService.requireAccessContext(subject);
        Long tenant = context.patient().getTenantId() == null ? DEFAULT_TENANT_ID : context.patient().getTenantId();
        return selfReportedMedicationMapper
                .selectByPatientId(tenant, context.patient().getId())
                .stream()
                .map(this::toDto)
                .toList();
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void withdraw(String subject, Long id) {
        AppPatientService.AccessContext context = appPatientService.requireAccessContext(subject);
        Long tenant = context.patient().getTenantId() == null ? DEFAULT_TENANT_ID : context.patient().getTenantId();
        helpOrderMapper.lockReportOrder(tenant, context.patient().getId(), id);
        SelfReportedMedication srm = selfReportedMedicationMapper.selectById(tenant, id);
        if (srm == null || !context.patient().getId().equals(srm.getPatientId())) {
            throw new BusinessException(ErrorCode.HELP_ORDER_NOT_FOUND.getCode(), ErrorCode.HELP_ORDER_NOT_FOUND.getMessage());
        }
        if (!"PENDING".equals(srm.getStatus())) {
            throw new BusinessException(400, "SELF_REPORT_NOT_WITHDRAWABLE");
        }
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        srm.setStatus("STOPPED");
        srm.setUpdater(OPERATOR_TAG);
        srm.setUpdateTime(now);
        selfReportedMedicationMapper.update(srm);
        careOperations.record(context, "SELF_MEDICATION", id);

        // Auto-close the work order if all medications in the batch are now stopped.
        if (srm.getWorkOrderId() != null) {
            int remaining = selfReportedMedicationMapper.countActiveByWorkOrderId(tenant, srm.getWorkOrderId());
            if (remaining == 0) {
                HelpOrder order = helpOrderMapper.selectById(tenant, srm.getWorkOrderId());
                if (order != null && ("SUBMITTED".equals(order.getStatus()) || "PHARMACIST_IN_PROGRESS".equals(order.getStatus()))) {
                    String previous = order.getStatus();
                    order.setStatus("CLOSED");
                    order.setClosedAt(now);
                    order.setRejectReason("患者已撤回全部自报药物");
                    order.setUpdater(OPERATOR_TAG);
                    order.setUpdateTime(now);
                    helpOrderMapper.updateState(order);
                    appendEvent(context, order.getId(), "CLOSED", previous, "CLOSED",
                            context.operatorType(), context.appAccount().getId(), "患者已撤回全部自报药物", now);
                }
            }
        }
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void stop(String subject, Long id) {
        AppPatientService.AccessContext context = appPatientService.requireAccessContext(subject);
        Long tenant = context.patient().getTenantId() == null ? DEFAULT_TENANT_ID : context.patient().getTenantId();
        helpOrderMapper.lockReportOrder(tenant, context.patient().getId(), id);
        SelfReportedMedication srm = selfReportedMedicationMapper.selectById(tenant, id);
        if (srm == null || !context.patient().getId().equals(srm.getPatientId())) {
            throw new BusinessException(ErrorCode.HELP_ORDER_NOT_FOUND.getCode(), ErrorCode.HELP_ORDER_NOT_FOUND.getMessage());
        }
        if (!"ACTIVE".equals(srm.getStatus())) {
            throw new BusinessException(400, "SELF_REPORT_NOT_STOPPABLE");
        }
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        srm.setStatus("STOPPED");
        srm.setUpdater(OPERATOR_TAG);
        srm.setUpdateTime(now);
        selfReportedMedicationMapper.update(srm);
        careOperations.record(context, "SELF_MEDICATION", id);
        careOperations.record(context, "SELF_MEDICATION", id);
    }

    private SelfReportedMedicationDTO toDto(SelfReportedMedication srm) {
        HelpOrder order = srm.getWorkOrderId() == null ? null : helpOrderMapper.selectById(srm.getTenantId(), srm.getWorkOrderId());
        return toDto(srm, order);
    }

    private SelfReportedMedicationDTO toDto(SelfReportedMedication srm, HelpOrder order) {
        SelfReportedMedicationDTO dto = new SelfReportedMedicationDTO();
        if (order != null) {
            dto.setScreeningStatus(order.getScreeningStatus());
            dto.setScreeningRiskLevel(order.getScreeningRiskLevel());
            dto.setScreeningCheckedAt(order.getScreeningCheckedAt());
        }
        dto.setCareOperator(careOperations.latest("SELF_MEDICATION", srm.getId()));
        dto.setId(srm.getId());
        dto.setPatientId(srm.getPatientId());
        dto.setDrugName(srm.getDrugName());
        dto.setDosage(srm.getDosage());
        dto.setStatus(srm.getStatus());
        dto.setNotes(srm.getNotes());
        dto.setOperatorType(srm.getOperatorType());
        dto.setOperatorAccountId(srm.getOperatorAccountId());
        dto.setWorkOrderId(srm.getWorkOrderId());
        dto.setTransferredPlanItemId(srm.getTransferredPlanItemId());
        dto.setCreatedAt(srm.getCreateTime() == null ? null : srm.getCreateTime().toInstant(ZoneOffset.UTC).toString());
        return dto;
    }

    private String buildTitle(SelfReportedMedicationCreateRequest request) {
        if (request.getDrugs().size() == 1) {
            return "新增自报药物：" + request.getDrugs().get(0).getDrugName().trim();
        }
        return "新增自报药物（" + request.getDrugs().size() + "种）：" +
                request.getDrugs().stream()
                                .map(d -> d.getDrugName().trim())
                        .limit(3)
                        .reduce((a, b) -> a + "、" + b)
                        .orElse("");
    }

    private String generateOrderNo() {
        return "NMR" + System.currentTimeMillis() + ThreadLocalRandom.current().nextInt(100, 1000);
    }

    private void appendEvent(AppPatientService.AccessContext context, Long helpOrderId, String eventType, String fromStatus, String toStatus,
                              String operatorType, Long operatorId, String content, LocalDateTime now) {
        HelpOrderEvent event = new HelpOrderEvent();
        event.setHelpOrderId(helpOrderId);
        event.setEventType(eventType);
        event.setFromStatus(fromStatus);
        event.setToStatus(toStatus);
        event.setOperatorType(operatorType);
        event.setOperatorId(operatorId == null ? 0L : operatorId);
        event.setContent(content);
        event.setAttachmentFileAssetId(null);
        event.setMetadataJson(null);
        applyAudit(event, OPERATOR_TAG, now);
        if (context.patient().getTenantId() != null) event.setTenantId(context.patient().getTenantId());
        helpOrderEventMapper.insert(event);
        careOperations.record(context, "HELP_EVENT", event.getId());
    }

    private void applyAudit(com.medicine.domain.common.BaseEntity entity, String operator, LocalDateTime now) {
        entity.setCreator(operator);
        entity.setCreateTime(now);
        entity.setUpdater(operator);
        entity.setUpdateTime(now);
        entity.setDeleted(false);
        entity.setTenantId(DEFAULT_TENANT_ID);
    }
}
