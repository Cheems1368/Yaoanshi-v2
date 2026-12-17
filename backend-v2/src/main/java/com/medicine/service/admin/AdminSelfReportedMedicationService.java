package com.medicine.service.admin;

import com.medicine.api.dto.medication.SelfReportedMedicationDTO;
import com.medicine.api.dto.medication.TransferPrefillDTO;
import com.medicine.common.exception.BusinessException;
import com.medicine.common.exception.ErrorCode;
import com.medicine.domain.helporder.HelpOrder;
import com.medicine.domain.helporder.HelpOrderEvent;
import com.medicine.domain.identity.PharmacistProfile;
import com.medicine.domain.medication.MedicationPlan;
import com.medicine.domain.medication.MedicationPlanItem;
import com.medicine.domain.medication.SelfReportedMedication;
import com.medicine.repository.helporder.HelpOrderEventMapper;
import com.medicine.repository.helporder.HelpOrderMapper;
import com.medicine.repository.medication.MedicationPlanItemMapper;
import com.medicine.repository.medication.MedicationPlanMapper;
import com.medicine.repository.medication.SelfReportedMedicationMapper;
import com.medicine.service.auth.JwtClaims;
import com.medicine.service.auth.ProfessionalIdentityService;
import com.medicine.service.notification.NotificationDispatchService;
import org.springframework.stereotype.Service;
import com.medicine.service.app.SelfReportScreening;
import com.medicine.repository.identity.PatientMapper;
import org.springframework.transaction.annotation.Isolation;
import com.medicine.service.app.CareOperationService;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.Map;
import java.util.Objects;

@Service
public class AdminSelfReportedMedicationService {

    private final SelfReportScreening screening;
    private final PatientMapper patients;
    private final CareOperationService careOperations;

    private static final long DEFAULT_TENANT_ID = 1L;
    private static final String OPERATOR_TAG = "admin-self-report";

    private final SelfReportedMedicationMapper selfReportedMedicationMapper;
    private final HelpOrderMapper helpOrderMapper;
    private final HelpOrderEventMapper helpOrderEventMapper;
    private final MedicationPlanItemMapper medicationPlanItemMapper;
    private final MedicationPlanMapper medicationPlanMapper;
    private final ProfessionalIdentityService professionalIdentityService;
    private final NotificationDispatchService notificationDispatchService;

    public AdminSelfReportedMedicationService(
            SelfReportScreening screening,
            PatientMapper patients,
            CareOperationService careOperations,
            SelfReportedMedicationMapper selfReportedMedicationMapper,
            HelpOrderMapper helpOrderMapper,
            HelpOrderEventMapper helpOrderEventMapper,
            MedicationPlanItemMapper medicationPlanItemMapper,
            MedicationPlanMapper medicationPlanMapper,
            ProfessionalIdentityService professionalIdentityService,
            NotificationDispatchService notificationDispatchService
    ) {
        this.screening = screening;
        this.patients = patients;
        this.careOperations = careOperations;
        this.selfReportedMedicationMapper = selfReportedMedicationMapper;
        this.helpOrderMapper = helpOrderMapper;
        this.helpOrderEventMapper = helpOrderEventMapper;
        this.medicationPlanItemMapper = medicationPlanItemMapper;
        this.medicationPlanMapper = medicationPlanMapper;
        this.professionalIdentityService = professionalIdentityService;
        this.notificationDispatchService = notificationDispatchService;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public String rescreen(JwtClaims claims, Long workOrderId) {
        helpOrderMapper.lockOrder(resolveTenantId(claims), workOrderId);
        var access = requireWorkOrderAccess(claims, workOrderId);
        HelpOrder order = access.order();
        ensureReviewIsOpen(order);
        var patient = patients.selectByIdAndTenant(access.tenantId(), order.getPatientId());
        if (patient == null || !"NEW_MEDICATION_REVIEW".equals(order.getCategory())) {
            throw new BusinessException(404, "HELP_ORDER_NOT_FOUND");
        }
        var names = selfReportedMedicationMapper.selectByWorkOrderId(access.tenantId(), workOrderId).stream()
                .filter(row -> patient.getId().equals(row.getPatientId()))
                .filter(row -> "ACTIVE".equals(row.getStatus()) || "PENDING".equals(row.getStatus()))
                .map(SelfReportedMedication::getDrugName).toList();
        if (names.isEmpty()) throw new BusinessException(409, "NO_REVIEWABLE_MEDICATION");
        var result = screening.evaluate(access.tenantId(), patient, names, workOrderId);
        var now = LocalDateTime.now(ZoneOffset.UTC);
        screening.apply(order, result, now);
        order.setUpdater(claims.getSubject());
        order.setUpdateTime(now);
        helpOrderMapper.updateScreening(order);
        addWorkOrderEvent(access.tenantId(), order, "DDI_RESCREEN", "PHARMACIST", access.pharmacistId(),
                order.getScreeningStatus(), now);
        return order.getScreeningStatus();
    }

    public List<SelfReportedMedicationDTO> listForWorkOrder(JwtClaims claims, Long workOrderId) {
        WorkOrderAccess access = requireWorkOrderAccess(claims, workOrderId);
        return selfReportedMedicationMapper
                .selectByWorkOrderId(access.tenantId(), workOrderId)
                .stream()
                .map(this::toDto)
                .toList();
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public SelfReportedMedicationDTO acknowledge(JwtClaims claims, Long workOrderId, Long id) {
        helpOrderMapper.lockOrder(resolveTenantId(claims), workOrderId);
        WorkOrderAccess access = requireWorkOrderAccess(claims, workOrderId);
        ensureReviewIsOpen(access.order());
        SelfReportScreening.requireCompleted(access.order());
        SelfReportedMedication srm = requireForWorkOrder(access, id);
        if (!"PENDING".equals(srm.getStatus())) {
            throw new BusinessException(400, "SELF_REPORT_NOT_PENDING");
        }
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        srm.setStatus("ACTIVE");
        srm.setUpdater(claims.getSubject());
        srm.setUpdateTime(now);
        selfReportedMedicationMapper.update(srm);
        recordPharmacistResponse(access.order(), now);
        addWorkOrderEvent(access.tenantId(), access.order(), "PHARMACIST_REPLY",
                "PHARMACIST", access.pharmacistId(), "已知晓并确认自报药物：" + srm.getDrugName(), now);
        notificationDispatchService.createAndDispatch(
                access.tenantId(), OPERATOR_TAG,
                "PATIENT", srm.getPatientId(),
                "SELF_MEDICATION_ACKNOWLEDGED", srm.getId(),
                Map.of("drugName", srm.getDrugName() != null ? srm.getDrugName() : ""), now);
        return toDto(srm);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public SelfReportedMedicationDTO reject(JwtClaims claims, Long workOrderId, Long id, String reason) {
        helpOrderMapper.lockOrder(resolveTenantId(claims), workOrderId);
        WorkOrderAccess access = requireWorkOrderAccess(claims, workOrderId);
        ensureReviewIsOpen(access.order());
        SelfReportedMedication srm = requireForWorkOrder(access, id);
        if (!"PENDING".equals(srm.getStatus())) {
            throw new BusinessException(400, "SELF_REPORT_NOT_PENDING");
        }
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        srm.setStatus("STOPPED");
        srm.setUpdater(claims.getSubject());
        srm.setUpdateTime(now);
        selfReportedMedicationMapper.update(srm);
        recordPharmacistResponse(access.order(), now);
        String eventContent = "驳回自报药物：" + srm.getDrugName() +
                (StringUtils.hasText(reason) ? "，原因：" + reason.trim() : "");
        addWorkOrderEvent(access.tenantId(), access.order(), "PHARMACIST_REPLY",
                "PHARMACIST", access.pharmacistId(), eventContent, now);
        Map<String, Object> payload = new java.util.HashMap<>();
        payload.put("drugName", srm.getDrugName() != null ? srm.getDrugName() : "");
        if (StringUtils.hasText(reason)) {
            payload.put("reason", reason.trim());
        }
        notificationDispatchService.createAndDispatch(
                access.tenantId(), OPERATOR_TAG,
                "PATIENT", srm.getPatientId(),
                "SELF_MEDICATION_REJECTED", srm.getId(),
                payload, now);
        return toDto(srm);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public TransferPrefillDTO getTransferPrefill(JwtClaims claims, Long workOrderId, Long id) {
        helpOrderMapper.lockOrder(resolveTenantId(claims), workOrderId);
        WorkOrderAccess access = requireWorkOrderAccess(claims, workOrderId);
        SelfReportScreening.requireCompleted(access.order());
        SelfReportedMedication srm = requireForWorkOrder(access, id);
        requireTransferable(access, srm);
        TransferPrefillDTO dto = new TransferPrefillDTO();
        dto.setDrugName(srm.getDrugName() != null ? srm.getDrugName() : "");
        dto.setDosage(srm.getDosage() != null ? srm.getDosage() : "");
        dto.setPatientId(srm.getPatientId());
        dto.setSelfReportedMedicationId(srm.getId());
        return dto;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void markTransferred(JwtClaims claims, Long workOrderId, Long id, Long planItemId) {
        helpOrderMapper.lockOrder(resolveTenantId(claims), workOrderId);
        WorkOrderAccess access = requireWorkOrderAccess(claims, workOrderId);
        SelfReportScreening.requireCompleted(access.order());
        SelfReportedMedication srm = requireForWorkOrder(access, id);
        MedicationPlanItem planItem = medicationPlanItemMapper.selectById(access.tenantId(), planItemId);
        MedicationPlan plan = planItem == null ? null : medicationPlanMapper.selectById(access.tenantId(), planItem.getPlanId());
        if (plan == null) {
            throw new BusinessException(ErrorCode.MED_PLAN_NOT_FOUND.getCode(), ErrorCode.MED_PLAN_NOT_FOUND.getMessage());
        }
        if (!Objects.equals(plan.getPatientId(), srm.getPatientId())) {
            throw new BusinessException(ErrorCode.HELP_ORDER_PERMISSION_DENIED.getCode(), ErrorCode.HELP_ORDER_PERMISSION_DENIED.getMessage());
        }
        if (!"ACTIVE".equals(plan.getStatus()) || !"TRANSFERRED".equals(srm.getStatus())
                || !id.equals(planItem.getSourceSelfReportedMedicationId())
                || !planItemId.equals(srm.getTransferredPlanItemId())
                || !sameDrug(srm, planItem)) {
            throw new BusinessException(400, "SELF_REPORT_TRANSFER_MISMATCH");
        }
    }

    private boolean sameDrug(SelfReportedMedication source, MedicationPlanItem item) {
        return StringUtils.hasText(source.getDrugName()) && source.getDrugName().trim().equals(item.getDrugName());
    }

    private void requireTransferable(WorkOrderAccess access, SelfReportedMedication source) {
        if (!"NEW_MEDICATION_REVIEW".equals(access.order().getCategory())
                || (!"ACTIVE".equals(source.getStatus()) && !"PENDING".equals(source.getStatus()))
                || source.getTransferredPlanItemId() != null) {
            throw new BusinessException(400, "自报来源已失效，请刷新并重新选择");
        }
        if ("PENDING".equals(source.getStatus())) ensureReviewIsOpen(access.order());
    }

    record Transfer(HelpOrder order, SelfReportedMedication source, MedicationPlanItem item) {}

    List<Transfer> validateSources(JwtClaims claims, MedicationPlan plan, List<MedicationPlanItem> items, boolean lock) {
        Long tenant = resolveTenantId(claims);
        var targets = new TreeMap<Long, MedicationPlanItem>();
        var orders = new TreeSet<Long>();
        for (MedicationPlanItem item : items) {
            Long id = item.getSourceSelfReportedMedicationId();
            if (id == null) continue;
            SelfReportedMedication source = requireById(tenant, id);
            if (!plan.getPatientId().equals(source.getPatientId()) || source.getWorkOrderId() == null
                    || targets.put(id, item) != null) {
                throw new BusinessException(400, "自报来源重复或与患者不匹配");
            }
            orders.add(source.getWorkOrderId());
        }
        if (lock) orders.forEach(id -> helpOrderMapper.lockOrder(tenant, id));
        var accessByOrder = new TreeMap<Long, WorkOrderAccess>();
        for (Long orderId : orders) {
            WorkOrderAccess access = requireWorkOrderAccess(claims, orderId);
            SelfReportScreening.requireCompleted(access.order());
            accessByOrder.put(orderId, access);
        }
        return targets.entrySet().stream().map(entry -> {
            Long id = entry.getKey();
            SelfReportedMedication source = lock ? selfReportedMedicationMapper.lockSource(tenant, id) : requireById(tenant, id);
            WorkOrderAccess access = source == null || source.getWorkOrderId() == null ? null : accessByOrder.get(source.getWorkOrderId());
            if (access == null || !plan.getPatientId().equals(access.order().getPatientId())
                    || !plan.getPatientId().equals(source.getPatientId()) || !sameDrug(source, entry.getValue())) {
                throw new BusinessException(400, "自报来源与计划项不匹配，请刷新并重新选择");
            }
            requireTransferable(access, source);
            return new Transfer(access.order(), source, entry.getValue());
        }).toList();
    }

    void completeTransfer(Transfer transfer, JwtClaims claims, Long pharmacistId, LocalDateTime now) {
        SelfReportedMedication source = transfer.source();
        MedicationPlanItem item = transfer.item();
        source.setTransferredPlanItemId(item.getId());
        source.setUpdater(claims.getSubject());
        source.setUpdateTime(now);
        if (selfReportedMedicationMapper.transfer(source) != 1) {
            throw new BusinessException(400, "自报来源状态已变更，请刷新后重试");
        }
        String change = Objects.equals(source.getDosage(), item.getDosage()) ? ""
                : "，已确认剂量：" + Objects.toString(source.getDosage(), "未填写") + " → " + item.getDosage();
        recordPharmacistResponse(transfer.order(), now);
        addWorkOrderEvent(resolveTenantId(claims), transfer.order(), "PHARMACIST_REPLY", "PHARMACIST", pharmacistId,
                "已将自报药物转入正式用药计划：" + source.getDrugName() + "（自报 #" + source.getId()
                        + "，计划项 #" + item.getId() + "）" + change, now);
    }

    private Long resolveTenantId(JwtClaims claims) {
        return claims.getTenantId() != null ? claims.getTenantId() : DEFAULT_TENANT_ID;
    }

    private SelfReportedMedication requireById(Long tenantId, Long id) {
        SelfReportedMedication srm = selfReportedMedicationMapper.selectById(tenantId, id);
        if (srm == null) {
            throw new BusinessException(ErrorCode.HELP_ORDER_NOT_FOUND.getCode(), ErrorCode.HELP_ORDER_NOT_FOUND.getMessage());
        }
        return srm;
    }

    private WorkOrderAccess requireWorkOrderAccess(JwtClaims claims, Long workOrderId) {
        PharmacistProfile pharmacist = professionalIdentityService.getOrCreatePharmacistProfile(claims);
        Long tenantId = resolveTenantId(claims);
        HelpOrder order = helpOrderMapper.selectById(tenantId, workOrderId);
        if (order == null) {
            throw new BusinessException(ErrorCode.HELP_ORDER_NOT_FOUND.getCode(), ErrorCode.HELP_ORDER_NOT_FOUND.getMessage());
        }
        ensurePharmacistCanHandle(pharmacist.getId(), order);
        com.medicine.service.helporder.HelpOrderServicePolicy.requireOrdinaryWorkflow(order);
        return new WorkOrderAccess(tenantId, pharmacist.getId(), order);
    }

    private void recordPharmacistResponse(HelpOrder order, LocalDateTime now) {
        if (order.getPharmacistFirstRespondedAt() != null) return;
        com.medicine.service.helporder.HelpOrderServicePolicy.recordResponse(order, "PHARMACIST", now);
        order.setUpdater(OPERATOR_TAG);
        order.setUpdateTime(now);
        helpOrderMapper.updateState(order);
    }

    private void ensureReviewIsOpen(HelpOrder order) {
        if (!"SUBMITTED".equals(order.getStatus()) && !"PHARMACIST_IN_PROGRESS".equals(order.getStatus())) {
            throw new BusinessException(ErrorCode.HELP_ORDER_STATUS_CONFLICT.getCode(), ErrorCode.HELP_ORDER_STATUS_CONFLICT.getMessage());
        }
    }

    private SelfReportedMedication requireForWorkOrder(WorkOrderAccess access, Long id) {
        SelfReportedMedication srm = requireById(access.tenantId(), id);
        if (!Objects.equals(srm.getWorkOrderId(), access.order().getId())
                || !Objects.equals(srm.getPatientId(), access.order().getPatientId())) {
            throw new BusinessException(ErrorCode.HELP_ORDER_PERMISSION_DENIED.getCode(), ErrorCode.HELP_ORDER_PERMISSION_DENIED.getMessage());
        }
        return srm;
    }

    private void ensurePharmacistCanHandle(Long pharmacistId, HelpOrder order) {
        if ("SUBMITTED".equals(order.getStatus())) {
            return;
        }
        if ("PHARMACIST".equals(order.getCurrentHandlerType()) && pharmacistId.equals(order.getCurrentHandlerId())) {
            return;
        }
        if (pharmacistId.equals(order.getResponsiblePharmacistId())) {
            return;
        }
        if (order.getResponsiblePharmacistId() == null && order.getCurrentHandlerId() == null) {
            return;
        }
        throw new BusinessException(ErrorCode.HELP_ORDER_PERMISSION_DENIED.getCode(), ErrorCode.HELP_ORDER_PERMISSION_DENIED.getMessage());
    }

    private void addWorkOrderEvent(Long tenantId, HelpOrder order, String eventType,
                                    String operatorType, Long operatorId, String content, LocalDateTime now) {
        HelpOrderEvent event = new HelpOrderEvent();
        event.setHelpOrderId(order.getId());
        event.setEventType(eventType);
        event.setFromStatus(order.getStatus());
        event.setToStatus(order.getStatus());
        event.setOperatorType(operatorType);
        event.setOperatorId(operatorId == null ? 0L : operatorId);
        event.setContent(content);
        event.setAttachmentFileAssetId(null);
        event.setMetadataJson(null);
        event.setCreator(OPERATOR_TAG);
        event.setCreateTime(now);
        event.setUpdater(OPERATOR_TAG);
        event.setUpdateTime(now);
        event.setDeleted(false);
        event.setTenantId(tenantId);
        if (helpOrderEventMapper.insert(event) != 1) {
            throw new BusinessException(400, "工单事件写入失败");
        }
    }

    private record WorkOrderAccess(Long tenantId, Long pharmacistId, HelpOrder order) {
    }

    private SelfReportedMedicationDTO toDto(SelfReportedMedication srm) {
        SelfReportedMedicationDTO dto = new SelfReportedMedicationDTO();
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
        dto.setCreatedAt(srm.getCreateTime() == null ? null
                : srm.getCreateTime().toInstant(ZoneOffset.UTC).toString());
        return dto;
    }
}
