package com.medicine.service.admin;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.medicine.api.dto.ddi.AdminDdiRiskCardDTO;
import com.medicine.api.dto.prescription.DdiScreeningConfirmRequest;
import com.medicine.api.dto.prescription.PrescriptionConfirmRequest;
import com.medicine.api.dto.prescription.PrescriptionDTO;
import com.medicine.api.dto.prescription.PrescriptionRejectRequest;
import com.medicine.common.exception.BusinessException;
import com.medicine.common.exception.ErrorCode;
import com.medicine.common.model.PageResult;
import com.medicine.domain.common.BaseEntity;
import com.medicine.domain.ddi.DdiRule;
import com.medicine.domain.ddi.DdiScreeningLog;
import com.medicine.domain.file.FileAsset;
import com.medicine.domain.identity.PharmacistProfile;
import com.medicine.domain.prescription.Prescription;
import com.medicine.domain.prescription.PrescriptionAttachment;
import com.medicine.domain.prescription.PrescriptionItem;
import com.medicine.domain.prescription.PrescriptionOcrRecord;
import com.medicine.repository.ddi.DdiRuleMapper;
import com.medicine.repository.ddi.DdiScreeningLogMapper;
import com.medicine.repository.file.FileAssetMapper;
import com.medicine.repository.prescription.PrescriptionAttachmentMapper;
import com.medicine.repository.prescription.PrescriptionItemMapper;
import com.medicine.repository.prescription.PrescriptionMapper;
import com.medicine.repository.prescription.PrescriptionOcrRecordMapper;
import com.medicine.service.app.AppDdiScreeningService;
import com.medicine.service.auth.JwtClaims;
import com.medicine.service.auth.ProfessionalIdentityService;
import com.medicine.service.ocr.OcrService;
import com.medicine.service.storage.AttachmentDownloadPath;
import org.springframework.stereotype.Service;
import com.medicine.service.app.CareOperationService;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

@Service
public class AdminPrescriptionService {

    private final CareOperationService careOperations;

    private final PrescriptionMapper prescriptionMapper;
    private final PrescriptionItemMapper prescriptionItemMapper;
    private final PrescriptionAttachmentMapper prescriptionAttachmentMapper;
    private final PrescriptionOcrRecordMapper prescriptionOcrRecordMapper;
    private final FileAssetMapper fileAssetMapper;
    private final DdiRuleMapper ddiRuleMapper;
    private final DdiScreeningLogMapper ddiScreeningLogMapper;
    private final ProfessionalIdentityService professionalIdentityService;
    private final AppDdiScreeningService appDdiScreeningService;
    private final ObjectMapper objectMapper;

    public AdminPrescriptionService(
            CareOperationService careOperations,
            PrescriptionMapper prescriptionMapper,
            PrescriptionItemMapper prescriptionItemMapper,
            PrescriptionAttachmentMapper prescriptionAttachmentMapper,
            PrescriptionOcrRecordMapper prescriptionOcrRecordMapper,
            FileAssetMapper fileAssetMapper,
            DdiRuleMapper ddiRuleMapper,
            DdiScreeningLogMapper ddiScreeningLogMapper,
            ProfessionalIdentityService professionalIdentityService,
            AppDdiScreeningService appDdiScreeningService,
            ObjectMapper objectMapper
    ) {
        this.careOperations = careOperations;
        this.prescriptionMapper = prescriptionMapper;
        this.prescriptionItemMapper = prescriptionItemMapper;
        this.prescriptionAttachmentMapper = prescriptionAttachmentMapper;
        this.prescriptionOcrRecordMapper = prescriptionOcrRecordMapper;
        this.fileAssetMapper = fileAssetMapper;
        this.ddiRuleMapper = ddiRuleMapper;
        this.ddiScreeningLogMapper = ddiScreeningLogMapper;
        this.professionalIdentityService = professionalIdentityService;
        this.appDdiScreeningService = appDdiScreeningService;
        this.objectMapper = objectMapper;
    }

    public PageResult<PrescriptionDTO> getPrescriptions(JwtClaims claims, String keyword, String status, int pageNo, int pageSize) {
        Long pharmacistId = professionalIdentityService.getOrCreatePharmacistProfile(claims).getId();
        int normalizedPageNo = Math.max(pageNo, 1);
        int normalizedPageSize = Math.min(Math.max(pageSize, 1), 50);
        int offset = (normalizedPageNo - 1) * normalizedPageSize;
        List<Prescription> rows = prescriptionMapper.searchForAdmin(claims.getTenantId(), pharmacistId,
                normalize(keyword), normalize(status), offset, normalizedPageSize);
        long total = prescriptionMapper.countForAdmin(claims.getTenantId(), pharmacistId, normalize(keyword), normalize(status));
        return new PageResult<>(normalizedPageNo, normalizedPageSize, total, rows.stream().map(row -> toDto(claims.getTenantId(), row, false)).toList());
    }

    public PrescriptionDTO getPrescriptionDetail(JwtClaims claims, Long prescriptionId) {
        Prescription prescription = requireViewAccess(claims, prescriptionId);
        return toDto(claims.getTenantId(), prescription, true);
    }

    public Prescription requireViewAccess(JwtClaims claims, Long prescriptionId) {
        Long pharmacistId = professionalIdentityService.getOrCreatePharmacistProfile(claims).getId();
        return requirePrescription(prescriptionMapper.selectForPharmacist(claims.getTenantId(), prescriptionId, pharmacistId));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, noRollbackFor = DdiConfirmationRequiredException.class)
    public PrescriptionDTO confirmPrescription(JwtClaims claims, Long prescriptionId, PrescriptionConfirmRequest request) {
        List<PrescriptionConfirmRequest.ItemInput> items = requireReviewedItems(request);
        PharmacistProfile pharmacistProfile = professionalIdentityService.getOrCreatePharmacistProfile(claims);
        Prescription prescription = requirePendingReview(claims.getTenantId(), prescriptionId, pharmacistProfile.getId());

        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.SECONDS);
        String operator = "pharmacist-" + pharmacistProfile.getId();
        replaceItems(claims.getTenantId(), prescriptionId, items, operator, now);
        ddiScreeningLogMapper.abortPendingByPrescriptionId(claims.getTenantId(), prescriptionId, operator, now);

        List<DdiRule> matchedHighRiskRules = matchHighRiskRules(claims.getTenantId(), items);
        List<DdiScreeningLog> existingLogs = ddiScreeningLogMapper.selectByPrescriptionId(claims.getTenantId(), prescriptionId);
        List<DdiRule> unconfirmedRules = new ArrayList<>();
        for (DdiRule rule : matchedHighRiskRules) {
            boolean confirmed = existingLogs.stream()
                    .filter(log -> Objects.equals(log.getMatchedRuleId(), rule.getId()))
                    .max(Comparator.comparing(DdiScreeningLog::getId))
                    .map(log -> "CONFIRMED_CONTINUE".equals(log.getConfirmStatus()))
                    .orElse(false);
            if (!confirmed) {
                DdiScreeningLog log = new DdiScreeningLog();
                log.setPatientId(prescription.getPatientId());
                log.setPrescriptionId(prescriptionId);
                log.setMatchedRuleId(rule.getId());
                applyRuleSnapshot(log, rule);
                log.setSeverity(rule.getSeverity());
                log.setConfirmStatus("PENDING_CONFIRM");
                applyAudit(log, now, operator, claims.getTenantId());
                ddiScreeningLogMapper.insert(log);
                unconfirmedRules.add(rule);
            }
        }

        if (!unconfirmedRules.isEmpty()) {
            throw new DdiConfirmationRequiredException();
        }

        prescription.setStatus("PHARMACIST_CONFIRMED");
        prescription.setReviewedByPharmacistId(pharmacistProfile.getId());
        prescription.setReviewedAt(now);
        prescription.setRejectReason(null);
        prescription.setUpdater(operator);
        prescription.setUpdateTime(now);
        prescriptionMapper.updateReviewResult(prescription);
        return toDto(claims.getTenantId(), prescription, true);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public PrescriptionDTO rejectPrescription(JwtClaims claims, Long prescriptionId, PrescriptionRejectRequest request) {
        PharmacistProfile pharmacistProfile = professionalIdentityService.getOrCreatePharmacistProfile(claims);
        Prescription prescription = requirePendingReview(claims.getTenantId(), prescriptionId, pharmacistProfile.getId());
        if (request == null || !StringUtils.hasText(request.getReason())) {
            throw new BusinessException(400, "BAD_REQUEST");
        }
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.SECONDS);
        prescription.setStatus("REJECTED");
        prescription.setReviewedByPharmacistId(pharmacistProfile.getId());
        prescription.setReviewedAt(now);
        prescription.setRejectReason(request.getReason().trim());
        prescription.setUpdater("pharmacist-" + pharmacistProfile.getId());
        prescription.setUpdateTime(now);
        prescriptionMapper.updateReviewResult(prescription);
        return toDto(claims.getTenantId(), prescription, true);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public AdminDdiRiskCardDTO confirmScreening(JwtClaims claims, Long screeningId, DdiScreeningConfirmRequest request) {
        PharmacistProfile pharmacistProfile = professionalIdentityService.getOrCreatePharmacistProfile(claims);
        DdiScreeningLog log = ddiScreeningLogMapper.selectByIdAndTenant(claims.getTenantId(), screeningId);
        if (log == null) {
            throw new BusinessException(ErrorCode.DDI_SCREENING_NOT_FOUND.getCode(), ErrorCode.DDI_SCREENING_NOT_FOUND.getMessage());
        }
        if (log.getPrescriptionId() != null) {
            requirePrescription(prescriptionMapper.selectForPharmacistReview(
                    claims.getTenantId(), log.getPrescriptionId(), pharmacistProfile.getId()));
        }
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        String note = request == null || !StringUtils.hasText(request.getNote()) ? "Reviewed by pharmacist" : request.getNote().trim();
        ddiScreeningLogMapper.confirm(
                claims.getTenantId(),
                screeningId,
                pharmacistProfile.getId(),
                note,
                now,
                "pharmacist-" + pharmacistProfile.getId(),
                now
        );
        DdiScreeningLog refreshed = ddiScreeningLogMapper.selectByIdAndTenant(claims.getTenantId(), screeningId);
        DdiRule rule = hasRuleSnapshot(refreshed)
                ? null
                : ddiRuleMapper.selectById(claims.getTenantId(), refreshed.getMatchedRuleId());
        return toDdiDto(refreshed, rule);
    }

    private Prescription requirePrescription(Prescription prescription) {
        if (prescription == null) {
            throw new BusinessException(ErrorCode.PRESCRIPTION_NOT_FOUND.getCode(), ErrorCode.PRESCRIPTION_NOT_FOUND.getMessage());
        }
        return prescription;
    }

    private Prescription requirePendingReview(Long tenantId, Long prescriptionId, Long pharmacistId) {
        Prescription prescription = requirePrescription(prescriptionMapper.selectForPharmacistReview(tenantId, prescriptionId, pharmacistId));
        if (!"UPLOADED".equals(prescription.getStatus()) && !"OCR_DONE".equals(prescription.getStatus())) {
            throw new BusinessException(409, "PRESCRIPTION_REVIEW_STATE_CONFLICT");
        }
        return prescription;
    }

    private List<PrescriptionConfirmRequest.ItemInput> requireReviewedItems(PrescriptionConfirmRequest request) {
        Integer originalItemCount = request == null ? null : request.getOriginalItemCount();
        if (originalItemCount == null || originalItemCount <= 0) {
            throw new BusinessException(400, "PRESCRIPTION_REVIEW_COUNT_REQUIRED");
        }
        List<PrescriptionConfirmRequest.ItemInput> items = request.getItems();
        if (items == null || items.size() != originalItemCount) {
            throw new BusinessException(400, "PRESCRIPTION_REVIEW_COUNT_MISMATCH");
        }
        for (PrescriptionConfirmRequest.ItemInput item : items) {
            if (item == null || !StringUtils.hasText(item.getDrugName())) {
                throw new BusinessException(400, "PRESCRIPTION_REVIEW_DRUG_NAME_REQUIRED");
            }
            if (!Boolean.TRUE.equals(item.getReviewed())) {
                throw new BusinessException(400, "PRESCRIPTION_REVIEW_ITEM_UNREVIEWED");
            }
        }
        return items;
    }

    private void replaceItems(Long tenantId, Long prescriptionId, List<PrescriptionConfirmRequest.ItemInput> items, String operator, LocalDateTime now) {
        prescriptionItemMapper.softDeleteByPrescriptionId(tenantId, prescriptionId, operator, now);
        int sortOrder = 0;
        for (PrescriptionConfirmRequest.ItemInput input : items) {
            PrescriptionItem item = new PrescriptionItem();
            item.setPrescriptionId(prescriptionId);
            item.setDrugName(input.getDrugName().trim());
            item.setDrugSpec(blankToNull(input.getDrugSpec()));
            item.setDosage(blankToNull(input.getDosage()));
            item.setFrequency(blankToNull(input.getFrequency()));
            item.setRoute(blankToNull(input.getRoute()));
            item.setDurationDays(input.getDurationDays());
            item.setNormalizedJson(null);
            item.setSource("EDITED");
            item.setSortOrder(sortOrder++);
            applyAudit(item, now, operator, tenantId);
            prescriptionItemMapper.insert(item);
        }
    }

    private List<DdiRule> matchHighRiskRules(Long tenantId, List<PrescriptionConfirmRequest.ItemInput> items) {
        List<String> drugNames = items.stream()
                .map(PrescriptionConfirmRequest.ItemInput::getDrugName)
                .map(this::normalizeDrugName)
                .distinct()
                .toList();
        if (drugNames.size() < 2) {
            return List.of();
        }
        return ddiRuleMapper.selectActiveRules(tenantId).stream()
                .filter(rule -> "HIGH".equalsIgnoreCase(rule.getSeverity()))
                .filter(rule -> drugNames.contains(normalizeDrugName(rule.getDrugAName()))
                        && drugNames.contains(normalizeDrugName(rule.getDrugBName())))
                .toList();
    }

    private PrescriptionDTO toDto(Long tenantId, Prescription prescription, boolean includeDetails) {
        PrescriptionDTO dto = new PrescriptionDTO();
        dto.setCareOperator(careOperations.latest("PRESCRIPTION", prescription.getId()));
        dto.setId(prescription.getId());
        dto.setPatientId(prescription.getPatientId());
        dto.setPatientName(prescription.getPatientName());
        dto.setHospitalPatientId(prescription.getHospitalPatientId());
        dto.setStatus(prescription.getStatus());
        dto.setSourceType(prescription.getSourceType());
        dto.setSubmittedByType(prescription.getSubmittedByType());
        dto.setSubmittedById(prescription.getSubmittedById());
        dto.setReviewedByPharmacistId(prescription.getReviewedByPharmacistId());
        dto.setReviewedAt(formatDateTime(prescription.getReviewedAt()));
        dto.setCreatedAt(formatDateTime(prescription.getCreateTime()));
        dto.setRejectReason(prescription.getRejectReason());

        PrescriptionOcrRecord ocrRecord = prescriptionOcrRecordMapper.selectLatestByPrescriptionId(tenantId, prescription.getId());
        dto.setOcrStatus(ocrRecord == null ? null : ocrRecord.getStatus());
        dto.setOcrConfidence(ocrRecord == null || ocrRecord.getConfidence() == null
                ? null
                : ocrRecord.getConfidence().setScale(2, RoundingMode.HALF_UP).toPlainString());
        dto.setOcrRawText(ocrRecord == null ? null : ocrRecord.getExtractedText());
        dto.setOcrFailureReason(ocrRecord == null ? null : ocrRecord.getFailureReason());
        dto.setOcrReviewWarnings(OcrService.readReviewWarnings(objectMapper,
                ocrRecord == null ? null : ocrRecord.getStructuredItemsJson()));

        if (!includeDetails) {
            dto.setAttachments(List.of());
            dto.setItems(List.of());
            dto.setPendingDdiScreenings(List.of());
            return dto;
        }

        dto.setAttachments(loadAttachments(tenantId, prescription.getId()));
        dto.setItems(loadItems(tenantId, prescription.getId()));
        dto.setPendingDdiScreenings(loadScreenings(tenantId, prescription.getId()));
        return dto;
    }

    private static class DdiConfirmationRequiredException extends BusinessException {
        private DdiConfirmationRequiredException() {
            super(ErrorCode.DDI_CONFIRM_REQUIRED.getCode(), ErrorCode.DDI_CONFIRM_REQUIRED.getMessage());
        }
    }

    private List<PrescriptionDTO.AttachmentDTO> loadAttachments(Long tenantId, Long prescriptionId) {
        List<PrescriptionAttachment> attachments = prescriptionAttachmentMapper.selectByPrescriptionId(tenantId, prescriptionId);
        return attachments.stream().map(attachment -> {
            FileAsset fileAsset = fileAssetMapper.selectByIdAndTenant(tenantId, attachment.getFileAssetId());
            PrescriptionDTO.AttachmentDTO dto = new PrescriptionDTO.AttachmentDTO();
            dto.setId(attachment.getId());
            dto.setFileAssetId(attachment.getFileAssetId());
            dto.setAttachmentType(attachment.getAttachmentType());
            if (fileAsset != null) {
                dto.setOriginalFilename(fileAsset.getOriginalFilename());
                dto.setMimeType(fileAsset.getMimeType());
                dto.setSizeBytes(fileAsset.getSizeBytes());
                if (StringUtils.hasText(fileAsset.getObjectKey())) {
                    dto.setDownloadUrl(AttachmentDownloadPath.prescription(null, prescriptionId, attachment.getId()));
                }
            }
            return dto;
        }).toList();
    }

    private List<PrescriptionDTO.ItemDTO> loadItems(Long tenantId, Long prescriptionId) {
        return prescriptionItemMapper.selectByPrescriptionId(tenantId, prescriptionId).stream().map(item -> {
            PrescriptionDTO.ItemDTO dto = new PrescriptionDTO.ItemDTO();
            dto.setId(item.getId());
            dto.setDrugName(item.getDrugName());
            dto.setDrugSpec(item.getDrugSpec());
            dto.setDosage(item.getDosage());
            dto.setFrequency(item.getFrequency());
            dto.setRoute(item.getRoute());
            dto.setDurationDays(item.getDurationDays());
            dto.setSource(item.getSource());
            return dto;
        }).toList();
    }

    private List<AdminDdiRiskCardDTO> loadScreenings(Long tenantId, Long prescriptionId) {
        Map<Long, DdiScreeningLog> latestByRuleId = new LinkedHashMap<>();
        for (DdiScreeningLog log : ddiScreeningLogMapper.selectByPrescriptionId(tenantId, prescriptionId)) {
            if (log.getMatchedRuleId() == null) {
                continue;
            }
            DdiScreeningLog current = latestByRuleId.get(log.getMatchedRuleId());
            if (current == null || (log.getId() != null && current.getId() != null && log.getId() > current.getId())) {
                latestByRuleId.put(log.getMatchedRuleId(), log);
            }
        }
        List<DdiScreeningLog> activeLogs = latestByRuleId.values().stream()
                .filter(log -> !"ABORTED".equals(log.getConfirmStatus()))
                .toList();
        List<Long> fallbackRuleIds = activeLogs.stream()
                .filter(log -> !hasRuleSnapshot(log))
                .map(DdiScreeningLog::getMatchedRuleId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        Map<Long, DdiRule> ruleMap = fallbackRuleIds.isEmpty()
                ? Map.of()
                : ddiRuleMapper.selectByIds(tenantId, fallbackRuleIds).stream()
                        .collect(Collectors.toMap(DdiRule::getId, rule -> rule, (left, right) -> left, LinkedHashMap::new));
        return activeLogs.stream()
                .map(log -> toDdiDto(log, ruleMap.get(log.getMatchedRuleId())))
                .toList();
    }

    private AdminDdiRiskCardDTO toDdiDto(DdiScreeningLog log, DdiRule rule) {
        AdminDdiRiskCardDTO dto = hasRuleSnapshot(log)
                ? toSnapshotRiskCard(log)
                : (rule == null ? new AdminDdiRiskCardDTO() : appDdiScreeningService.toInteractionRiskCard(rule));
        dto.setScreeningId(log.getId());
        if (dto.getCardKey() == null) {
            dto.setCardKey("screening|" + log.getId());
        }
        dto.setRuleId(log.getMatchedRuleId());
        if (dto.getRuleCode() == null) {
            dto.setRuleCode(log.getRuleCode());
        }
        if (dto.getAlertType() == null) {
            dto.setAlertType("INTERACTION");
        }
        dto.setConfirmStatus(log.getConfirmStatus());
        dto.setConfirmationNote(log.getConfirmationNote());
        if (dto.getSeverity() == null) {
            dto.setSeverity(log.getSeverity());
        }
        return dto;
    }

    private void applyRuleSnapshot(DdiScreeningLog log, DdiRule rule) {
        log.setRuleCode(rule.getRuleCode());
        log.setRuleStatusAtScreening(rule.getStatus());
        log.setDrugAName(rule.getDrugAName());
        log.setDrugBName(rule.getDrugBName());
        log.setMessage(rule.getMessage());
        log.setRecommendedAction(rule.getRecommendedAction());
        log.setMechanismDesc(rule.getMechanismDesc());
        log.setAlternativeRecommendation(rule.getAlternativeRecommendation());
        log.setReferenceSource(rule.getReferenceSource());
        log.setPatientSummary(rule.getPatientSummary());
    }

    private boolean hasRuleSnapshot(DdiScreeningLog log) {
        return StringUtils.hasText(log.getRuleCode())
                || StringUtils.hasText(log.getMessage())
                || StringUtils.hasText(log.getMechanismDesc())
                || StringUtils.hasText(log.getRecommendedAction())
                || StringUtils.hasText(log.getPatientSummary());
    }

    private AdminDdiRiskCardDTO toSnapshotRiskCard(DdiScreeningLog log) {
        AdminDdiRiskCardDTO dto = new AdminDdiRiskCardDTO();
        dto.setCardKey(buildSnapshotCardKey(log));
        dto.setRuleCode(log.getRuleCode());
        dto.setAlertType("INTERACTION");
        dto.setSeverity(log.getSeverity());
        dto.setDrugA(log.getDrugAName());
        dto.setDrugB(log.getDrugBName());
        dto.setMessage(log.getMessage());
        dto.setRecommendedAction(log.getRecommendedAction());
        dto.setMechanismDesc(log.getMechanismDesc());
        dto.setAlternativeRecommendation(log.getAlternativeRecommendation());
        dto.setReferenceSource(log.getReferenceSource());
        dto.setPatientSummary(log.getPatientSummary());
        return dto;
    }

    private String buildSnapshotCardKey(DdiScreeningLog log) {
        return String.join("|",
                "interaction",
                normalizeDrugName(log.getRuleCode()),
                normalizeDrugName(log.getDrugAName()),
                normalizeDrugName(log.getDrugBName()));
    }

    private void applyAudit(BaseEntity entity, LocalDateTime now, String operator, Long tenantId) {
        entity.setCreator(operator);
        entity.setCreateTime(now);
        entity.setUpdater(operator);
        entity.setUpdateTime(now);
        entity.setDeleted(false);
        entity.setTenantId(tenantId);
    }

    private String formatDateTime(LocalDateTime value) {
        return value == null ? null : value.toInstant(ZoneOffset.UTC).toString();
    }

    private String normalize(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }

    private String blankToNull(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }

    private String normalizeDrugName(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }
}
