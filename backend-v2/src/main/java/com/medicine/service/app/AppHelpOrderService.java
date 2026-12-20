package com.medicine.service.app;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.medicine.api.dto.helporder.HelpOrderAttachmentDTO;
import com.medicine.api.dto.helporder.HelpOrderDTO;
import com.medicine.api.dto.helporder.HelpOrderReplyRequest;
import com.medicine.common.exception.BusinessException;
import com.medicine.common.exception.ErrorCode;
import com.medicine.common.model.PageResult;
import com.medicine.domain.file.FileAsset;
import com.medicine.domain.helporder.HelpOrder;
import com.medicine.domain.helporder.HelpOrderEvent;
import com.medicine.domain.helporder.HelpOrderEventAttachment;
import com.medicine.domain.identity.AppAccount;
import com.medicine.domain.identity.DoctorProfile;
import com.medicine.domain.identity.Patient;
import com.medicine.domain.identity.PharmacistProfile;
import com.medicine.repository.file.FileAssetMapper;
import com.medicine.repository.helporder.HelpOrderEventAttachmentMapper;
import com.medicine.repository.helporder.HelpOrderEventMapper;
import com.medicine.repository.helporder.HelpOrderMapper;
import com.medicine.repository.identity.AppAccountMapper;
import com.medicine.repository.identity.DoctorProfileMapper;
import com.medicine.repository.identity.PharmacistProfileMapper;
import com.medicine.repository.identity.PatientMapper;
import com.medicine.service.auth.AppPatientService;
import com.medicine.service.helporder.HelpOrderServicePolicy;
import com.medicine.service.helporder.HelpOrderVoiceTranscriptionService;
import com.medicine.service.notification.NotificationDispatchService;
import com.medicine.service.storage.AttachmentDownloadPath;
import com.medicine.service.storage.AttachmentUploadKey;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

@Service
public class AppHelpOrderService {

    private final CareOperationService careOperations;

    private static final long DEFAULT_TENANT_ID = 1L;
    private static final int MAX_EVENT_ATTACHMENTS = 3;

    private final HelpOrderMapper helpOrderMapper;
    private final HelpOrderEventMapper helpOrderEventMapper;
    private final HelpOrderEventAttachmentMapper helpOrderEventAttachmentMapper;
    private final FileAssetMapper fileAssetMapper;
    private final NotificationDispatchService notificationDispatchService;
    private final AppPatientService appPatientService;
    private final PatientMapper patientMapper;
    private final AppAccountMapper appAccountMapper;
    private final PharmacistProfileMapper pharmacistProfileMapper;
    private final DoctorProfileMapper doctorProfileMapper;
    private final ObjectMapper objectMapper;
    private final HelpOrderVoiceTranscriptionService voiceTranscriptionService;

    public AppHelpOrderService(
            CareOperationService careOperations,
            HelpOrderMapper helpOrderMapper,
            HelpOrderEventMapper helpOrderEventMapper,
            HelpOrderEventAttachmentMapper helpOrderEventAttachmentMapper,
            FileAssetMapper fileAssetMapper,
            NotificationDispatchService notificationDispatchService,
            AppPatientService appPatientService,
            PatientMapper patientMapper,
            AppAccountMapper appAccountMapper,
            PharmacistProfileMapper pharmacistProfileMapper,
            DoctorProfileMapper doctorProfileMapper,
            ObjectMapper objectMapper,
            HelpOrderVoiceTranscriptionService voiceTranscriptionService
    ) {
        this.careOperations = careOperations;
        this.helpOrderMapper = helpOrderMapper;
        this.helpOrderEventMapper = helpOrderEventMapper;
        this.helpOrderEventAttachmentMapper = helpOrderEventAttachmentMapper;
        this.fileAssetMapper = fileAssetMapper;
        this.notificationDispatchService = notificationDispatchService;
        this.appPatientService = appPatientService;
        this.patientMapper = patientMapper;
        this.appAccountMapper = appAccountMapper;
        this.pharmacistProfileMapper = pharmacistProfileMapper;
        this.doctorProfileMapper = doctorProfileMapper;
        this.objectMapper = objectMapper;
        this.voiceTranscriptionService = voiceTranscriptionService;
    }

    @org.springframework.transaction.annotation.Transactional
    public HelpOrderDTO create(String subject, HelpOrderDTO request) {
        AppPatientService.AccessContext context = appPatientService.requireAccessContext(subject);
        Patient patient = patientMapper.lockByIdAndTenant(DEFAULT_TENANT_ID, context.patient().getId());
        if (patient == null) {
            throw new BusinessException(ErrorCode.PATIENT_NOT_FOUND.getCode(), ErrorCode.PATIENT_NOT_FOUND.getMessage());
        }
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        String category = normalizeCategory(request.getCategory());
        if ("NEW_MEDICATION_REVIEW".equals(category)) {
            throw new BusinessException(400, "HELP_ORDER_CATEGORY_RESERVED");
        }
        boolean emergency = Boolean.TRUE.equals(request.getRequiresOfflineEmergency());
        List<FileAsset> attachments = validateAttachmentFiles(context, request.getAttachmentFileAssetIds());
        HelpOrderVoiceTranscriptionService.VoiceFiles voiceFiles = voiceTranscriptionService.validateVoiceFiles(context, request.getVoiceAttachment());

        HelpOrder order = new HelpOrder();
        order.setOrderNo(generateOrderNo());
        order.setPatientId(patient.getId());
        order.setSubmittedByType(context.operatorType());
        order.setSubmittedById(context.appAccount().getId());
        order.setCategory(category);
        order.setTitle(requireText(request.getTitle()));
        order.setDescription(request.getDescription() == null ? "" : request.getDescription().trim());
        order.setStatus("SUBMITTED");
        order.setPriority(emergency ? "URGENT" : "NORMAL");
        order.setRequiresOfflineEmergency(emergency);
        order.setCurrentHandlerType(null);
        order.setCurrentHandlerId(null);
        order.setResponsiblePharmacistId(patient.getBoundByPharmacistId());
        order.setAssignedDoctorId(null);
        order.setFirstRespondedAt(null);
        order.setClosedAt(null);
        order.setRejectReason(null);
        HelpOrderServicePolicy.startPharmacistWindow(order, now);
        applyAudit(order, "app-help-order", now);
        helpOrderMapper.insert(order);
        careOperations.record(context, "HELP_ORDER", order.getId());

        appendEvent(order.getId(), "SUBMITTED", null, "SUBMITTED", context.operatorType(), context.appAccount().getId(), order.getDescription(), attachments, voiceFiles, now);
        createNotification(
                "PHARMACIST",
                patient.getBoundByPharmacistId(),
                "HELP_ORDER_SUBMITTED",
                order.getId(),
                Map.of("orderNo", order.getOrderNo(), "patientId", patient.getId(), "category", order.getCategory(),
                        "requiresOfflineEmergency", emergency),
                now
        );
        return getDetail(subject, order.getId());
    }

    @org.springframework.transaction.annotation.Transactional(
            isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public HelpOrderDTO reply(String subject, Long id, HelpOrderReplyRequest request) {
        helpOrderMapper.lockOrder(DEFAULT_TENANT_ID, id);
        AppPatientService.AccessContext context = appPatientService.requireAccessContext(subject);
        HelpOrder order = helpOrderMapper.selectById(DEFAULT_TENANT_ID, id);
        if (order == null || !context.patient().getId().equals(order.getPatientId())) {
            throw new BusinessException(ErrorCode.HELP_ORDER_NOT_FOUND.getCode(), ErrorCode.HELP_ORDER_NOT_FOUND.getMessage());
        }
        HelpOrderServicePolicy.requireOrdinaryWorkflow(order);
        if ("CLOSED".equals(order.getStatus()) || "REJECTED".equals(order.getStatus())) {
            throw new BusinessException(ErrorCode.HELP_ORDER_STATUS_CONFLICT.getCode(), ErrorCode.HELP_ORDER_STATUS_CONFLICT.getMessage());
        }

        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        List<FileAsset> attachments = validateAttachmentFiles(context, request == null ? null : request.getAttachmentFileAssetIds());
        HelpOrderVoiceTranscriptionService.VoiceFiles voiceFiles = voiceTranscriptionService.validateVoiceFiles(context, request == null ? null : request.getVoiceAttachment());
        String content = request == null ? null : blankToNull(request.getContent());
        if (!StringUtils.hasText(content) && attachments.isEmpty() && voiceFiles == null) {
            throw new BusinessException(400, "BAD_REQUEST");
        }
        appendEvent(
                order.getId(),
                "PATIENT_REPLY",
                order.getStatus(),
                order.getStatus(),
                context.operatorType(),
                context.appAccount().getId(),
                content,
                attachments,
                voiceFiles,
                now
        );
        createNotification(
                resolveReplyTargetType(order),
                resolveReplyTargetId(order),
                "HELP_ORDER_PATIENT_REPLY",
                order.getId(),
                Map.of(
                        "status", order.getStatus(),
                        "patientId", order.getPatientId(),
                        "operatorType", context.operatorType()
                ),
                now
        );
        return getDetail(subject, id);
    }

    public PageResult<HelpOrderDTO> list(String subject, String status, String category, int pageNo, int pageSize) {
        AppPatientService.AccessContext context = appPatientService.requireAccessContext(subject);
        int normalizedPageNo = Math.max(pageNo, 1);
        int normalizedPageSize = Math.max(pageSize, 1);
        int offset = (normalizedPageNo - 1) * normalizedPageSize;
        long total = helpOrderMapper.countForApp(DEFAULT_TENANT_ID, context.patient().getId(), blankToNull(status), blankToNull(category));
        List<HelpOrderDTO> rows = helpOrderMapper.searchForApp(
                        DEFAULT_TENANT_ID,
                        context.patient().getId(),
                        blankToNull(status),
                        blankToNull(category),
                        offset,
                        normalizedPageSize
                ).stream()
                .map(order -> toDto(order, null))
                .toList();
        return new PageResult<>(normalizedPageNo, normalizedPageSize, total, rows);
    }

    public HelpOrderDTO getDetail(String subject, Long id) {
        AppPatientService.AccessContext context = appPatientService.requireAccessContext(subject);
        return toDto(requireViewAccess(context, id), context);
    }

    public HelpOrder requireViewAccess(AppPatientService.AccessContext context, Long id) {
        HelpOrder order = helpOrderMapper.selectById(context.patient().getTenantId(), id);
        if (order == null || !context.patient().getId().equals(order.getPatientId())) {
            throw new BusinessException(ErrorCode.HELP_ORDER_NOT_FOUND.getCode(), ErrorCode.HELP_ORDER_NOT_FOUND.getMessage());
        }
        return order;
    }

    private HelpOrderDTO toDto(HelpOrder order, AppPatientService.AccessContext context) {
        HelpOrderDTO dto = new HelpOrderDTO();
        dto.setCareOperator(careOperations.latest("HELP_ORDER", order.getId()));
        dto.setId(order.getId());
        dto.setOrderNo(order.getOrderNo());
        dto.setPatientId(order.getPatientId());
        dto.setPatientName(order.getPatientName());
        dto.setSubmittedByType(order.getSubmittedByType());
        dto.setSubmittedById(order.getSubmittedById());
        dto.setCategory(order.getCategory());
        dto.setTitle(order.getTitle());
        dto.setDescription(order.getDescription());
        dto.setStatus(order.getStatus());
        dto.setPriority(order.getPriority());
        dto.setRequiresOfflineEmergency(Boolean.TRUE.equals(order.getRequiresOfflineEmergency()));
        dto.setCurrentHandlerType(order.getCurrentHandlerType());
        dto.setCurrentHandlerId(order.getCurrentHandlerId());
        dto.setCurrentHandlerName(resolveOperatorName(order.getCurrentHandlerType(), order.getCurrentHandlerId()));
        dto.setResponsiblePharmacistId(order.getResponsiblePharmacistId());
        dto.setAssignedDoctorId(order.getAssignedDoctorId());
        dto.setAssignedDoctorName(resolveOperatorName("DOCTOR", order.getAssignedDoctorId()));
        dto.setClosedAt(formatDateTime(order.getClosedAt()));
        dto.setRejectReason(order.getRejectReason());
        HelpOrderServicePolicy.applyTiming(dto, order);
        dto.setCreatedAt(formatDateTime(order.getCreateTime()));
        if (context != null) {
            dto.setEvents(helpOrderEventMapper.selectByHelpOrderId(DEFAULT_TENANT_ID, order.getId()).stream()
                    .map(event -> toEventDto(context, order.getId(), event)).toList());
        }
        return dto;
    }

    private HelpOrderDTO.EventDTO toEventDto(AppPatientService.AccessContext context, Long orderId, HelpOrderEvent event) {
        HelpOrderDTO.EventDTO dto = new HelpOrderDTO.EventDTO();
        dto.setId(event.getId());
        dto.setEventType(event.getEventType());
        dto.setFromStatus(event.getFromStatus());
        dto.setToStatus(event.getToStatus());
        dto.setOperatorType(event.getOperatorType());
        dto.setOperatorId(event.getOperatorId());
        dto.setOperatorName(resolveOperatorName(event.getOperatorType(), event.getOperatorId()));
        var snapshot = careOperations.latest("HELP_EVENT", event.getId());
        if (snapshot != null && "FAMILY".equals(snapshot.getOperatorType())) {
            dto.setOperatorName("亲情号 · " + (snapshot.getName() == null ? "家属" : snapshot.getName())
                    + (snapshot.getRelationship() == null ? "" : "（" + snapshot.getRelationship() + "）"));
        }
        dto.setContent(event.getContent());
        dto.setAttachmentFileAssetId(event.getAttachmentFileAssetId());
        dto.setAttachments(loadAttachmentDtos(context, orderId, event));
        dto.setDecisionResult(extractDecisionResult(event.getMetadataJson()));
        dto.setEventAt(formatDateTime(event.getCreateTime()));
        return dto;
    }

    private String extractDecisionResult(String metadataJson) {
        if (!StringUtils.hasText(metadataJson)) {
            return null;
        }
        try {
            Map<?, ?> metadata = objectMapper.readValue(metadataJson, Map.class);
            Object value = metadata.get("decisionResult");
            return value == null ? null : value.toString();
        } catch (Exception ex) {
            return null;
        }
    }

    private void appendEvent(
            Long helpOrderId,
            String eventType,
            String fromStatus,
            String toStatus,
            String operatorType,
            Long operatorId,
            String content,
            List<FileAsset> attachments,
            HelpOrderVoiceTranscriptionService.VoiceFiles voiceFiles,
            LocalDateTime now
    ) {
        HelpOrderEvent event = new HelpOrderEvent();
        event.setHelpOrderId(helpOrderId);
        event.setEventType(eventType);
        event.setFromStatus(fromStatus);
        event.setToStatus(toStatus);
        event.setOperatorType(operatorType);
        event.setOperatorId(operatorId == null ? 0L : operatorId);
        event.setContent(content == null ? "" : content.trim());
        event.setAttachmentFileAssetId(null);
        event.setMetadataJson(null);
        applyAudit(event, "app-help-order", now);
        helpOrderEventMapper.insert(event);
        AppAccount actor = appAccountMapper.selectByIdAndTenant(DEFAULT_TENANT_ID, operatorId);
        if (actor != null) careOperations.record(appPatientService.requireAccessContext(actor.getMobile()), "HELP_EVENT", event.getId());
        appendAttachments(event.getId(), helpOrderId, attachments, voiceFiles, now);
    }

    private void appendAttachments(
            Long eventId,
            Long helpOrderId,
            List<FileAsset> attachments,
            HelpOrderVoiceTranscriptionService.VoiceFiles voiceFiles,
            LocalDateTime now
    ) {
        for (int i = 0; i < attachments.size(); i++) {
            HelpOrderEventAttachment attachment = new HelpOrderEventAttachment();
            attachment.setHelpOrderEventId(eventId);
            attachment.setFileAssetId(attachments.get(i).getId());
            attachment.setAttachmentType("IMAGE");
            attachment.setSortOrder(i);
            applyAudit(attachment, "app-help-order", now);
            helpOrderEventAttachmentMapper.insert(attachment);
        }
        if (voiceFiles != null) {
            HelpOrderEventAttachment voiceAttachment = new HelpOrderEventAttachment();
            voiceAttachment.setHelpOrderEventId(eventId);
            voiceAttachment.setFileAssetId(voiceFiles.playback().getId());
            voiceAttachment.setAttachmentType("AUDIO");
            voiceAttachment.setSortOrder(attachments.size());
            applyAudit(voiceAttachment, "app-help-order", now);
            helpOrderEventAttachmentMapper.insert(voiceAttachment);
            voiceTranscriptionService.createPendingTranscript(DEFAULT_TENANT_ID, helpOrderId, voiceAttachment.getId(), voiceFiles, now);
        }
    }

    private List<FileAsset> validateAttachmentFiles(AppPatientService.AccessContext context, List<Long> fileAssetIds) {
        if (fileAssetIds == null || fileAssetIds.isEmpty()) {
            return List.of();
        }
        List<Long> normalizedIds = fileAssetIds.stream()
                .filter(id -> id != null && id > 0)
                .distinct()
                .toList();
        if (normalizedIds.size() > MAX_EVENT_ATTACHMENTS) {
            throw new BusinessException(ErrorCode.FILE_UPLOAD_TOO_LARGE.getCode(), ErrorCode.FILE_UPLOAD_TOO_LARGE.getMessage());
        }
        return normalizedIds.stream()
                .map(id -> requireOwnedHelpOrderImage(context, id))
                .toList();
    }

    private FileAsset requireOwnedHelpOrderImage(AppPatientService.AccessContext context, Long fileAssetId) {
        FileAsset fileAsset = fileAssetMapper.selectByIdAndTenant(DEFAULT_TENANT_ID, fileAssetId);
        if (fileAsset == null || !"HELP_ORDER_IMAGE".equals(fileAsset.getBusinessType())) {
            throw new BusinessException(ErrorCode.FILE_UPLOAD_INVALID_TYPE.getCode(), ErrorCode.FILE_UPLOAD_INVALID_TYPE.getMessage());
        }
        if (!context.operatorType().equals(fileAsset.getUploadedByType())
                || !context.appAccount().getId().equals(fileAsset.getUploadedById())
                || !AttachmentUploadKey.belongsToCareContext(context, "HELP_ORDER_IMAGE", fileAsset.getObjectKey())) {
            throw new BusinessException(ErrorCode.HELP_ORDER_PERMISSION_DENIED.getCode(), ErrorCode.HELP_ORDER_PERMISSION_DENIED.getMessage());
        }
        return fileAsset;
    }

    private List<HelpOrderAttachmentDTO> loadAttachmentDtos(AppPatientService.AccessContext context, Long orderId, HelpOrderEvent event) {
        List<HelpOrderAttachmentDTO> attachments = helpOrderEventAttachmentMapper.selectDtosByEventId(DEFAULT_TENANT_ID, event.getId());
        if (attachments.isEmpty() && event.getAttachmentFileAssetId() != null) {
            FileAsset legacyFile = fileAssetMapper.selectByIdAndTenant(DEFAULT_TENANT_ID, event.getAttachmentFileAssetId());
            if (legacyFile == null) {
                return List.of();
            }
            HelpOrderAttachmentDTO dto = new HelpOrderAttachmentDTO();
            dto.setId(null);
            dto.setFileAssetId(legacyFile.getId());
            dto.setAttachmentType("IMAGE");
            dto.setOriginalFilename(legacyFile.getOriginalFilename());
            dto.setMimeType(legacyFile.getMimeType());
            dto.setSizeBytes(legacyFile.getSizeBytes());
            dto.setDownloadUrl(AttachmentDownloadPath.helpOrder(context, orderId, event.getId(), null));
            return List.of(dto);
        }
        attachments.forEach(attachment -> attachment.setDownloadUrl(
                AttachmentDownloadPath.helpOrder(context, orderId, event.getId(), attachment.getId())
        ));
        attachments.forEach(attachment -> voiceTranscriptionService.attachTranscript(DEFAULT_TENANT_ID, attachment));
        return attachments;
    }

    private void createNotification(
            String targetType,
            Long targetId,
            String businessType,
            Long businessId,
            Map<String, Object> payload,
            LocalDateTime now
    ) {
        notificationDispatchService.createAndDispatch(
                DEFAULT_TENANT_ID,
                "app-help-order",
                targetType,
                targetId,
                businessType,
                businessId,
                payload,
                now
        );
    }

    private String resolveOperatorName(String operatorType, Long operatorId) {
        if (!StringUtils.hasText(operatorType) || operatorId == null || operatorId <= 0) {
            return null;
        }
        if ("PHARMACIST".equalsIgnoreCase(operatorType)) {
            PharmacistProfile profile = pharmacistProfileMapper.selectById(DEFAULT_TENANT_ID, operatorId);
            return profile == null ? null : profile.getRealName();
        }
        if ("DOCTOR".equalsIgnoreCase(operatorType)) {
            DoctorProfile profile = doctorProfileMapper.selectById(DEFAULT_TENANT_ID, operatorId);
            return profile == null ? null : profile.getRealName();
        }
        if ("PATIENT".equalsIgnoreCase(operatorType) || "FAMILY".equalsIgnoreCase(operatorType)) {
            AppAccount account = appAccountMapper.selectByIdAndTenant(DEFAULT_TENANT_ID, operatorId);
            if (account == null) {
                return null;
            }
            return StringUtils.hasText(account.getDisplayName()) ? account.getDisplayName() : account.getMobile();
        }
        return "SYSTEM";
    }

    private String resolveReplyTargetType(HelpOrder order) {
        if (StringUtils.hasText(order.getCurrentHandlerType())) {
            return order.getCurrentHandlerType().trim().toUpperCase();
        }
        return "PHARMACIST";
    }

    private Long resolveReplyTargetId(HelpOrder order) {
        if (StringUtils.hasText(order.getCurrentHandlerType())
                && order.getCurrentHandlerId() != null
                && order.getCurrentHandlerId() > 0) {
            return order.getCurrentHandlerId();
        }
        if (order.getResponsiblePharmacistId() != null && order.getResponsiblePharmacistId() > 0) {
            return order.getResponsiblePharmacistId();
        }
        return null;
    }

    private String generateOrderNo() {
        return "HO" + System.currentTimeMillis() + ThreadLocalRandom.current().nextInt(1000, 10000);
    }

    private String normalizeCategory(String value) {
        String normalized = blankToNull(value);
        if (normalized == null) {
            return "OTHER";
        }
        return normalized.toUpperCase(java.util.Locale.ROOT);
    }

    private String requireText(String value) {
        if (!StringUtils.hasText(value)) {
            throw new BusinessException(400, "BAD_REQUEST");
        }
        return value.trim();
    }

    private String blankToNull(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }

    private String formatDateTime(LocalDateTime value) {
        return value == null ? null : value.toInstant(ZoneOffset.UTC).toString();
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
