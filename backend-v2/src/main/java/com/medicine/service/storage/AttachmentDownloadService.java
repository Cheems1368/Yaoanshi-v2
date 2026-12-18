package com.medicine.service.storage;

import com.medicine.common.exception.BusinessException;
import com.medicine.config.ObjectStorageProperties;
import com.medicine.repository.file.FileAssetMapper;
import com.medicine.repository.helporder.HelpOrderEventAttachmentMapper;
import com.medicine.repository.helporder.HelpOrderEventMapper;
import com.medicine.repository.prescription.PrescriptionAttachmentMapper;
import com.medicine.repository.prescription.PrescriptionMapper;
import com.medicine.service.admin.AdminHelpOrderService;
import com.medicine.service.admin.AdminPrescriptionService;
import com.medicine.service.app.AppHelpOrderService;
import com.medicine.service.auth.AppPatientService;
import com.medicine.service.auth.AppPatientService.AccessContext;
import com.medicine.service.auth.JwtClaims;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.Locale;
import java.util.Objects;

@Service
public class AttachmentDownloadService {

    private static final int MAX_SIZE_BYTES = 10 * 1024 * 1024;

    private final AppPatientService appPatients;
    private final AppHelpOrderService appHelpOrders;
    private final AdminHelpOrderService adminHelpOrders;
    private final AdminPrescriptionService adminPrescriptions;
    private final PrescriptionMapper prescriptions;
    private final PrescriptionAttachmentMapper prescriptionAttachments;
    private final HelpOrderEventMapper helpOrderEvents;
    private final HelpOrderEventAttachmentMapper helpOrderAttachments;
    private final FileAssetMapper fileAssets;
    private final S3CompatibleObjectStorage storage;
    private final ObjectStorageProperties storageProperties;

    public AttachmentDownloadService(
            AppPatientService appPatients,
            AppHelpOrderService appHelpOrders,
            AdminHelpOrderService adminHelpOrders,
            AdminPrescriptionService adminPrescriptions,
            PrescriptionMapper prescriptions,
            PrescriptionAttachmentMapper prescriptionAttachments,
            HelpOrderEventMapper helpOrderEvents,
            HelpOrderEventAttachmentMapper helpOrderAttachments,
            FileAssetMapper fileAssets,
            S3CompatibleObjectStorage storage,
            ObjectStorageProperties storageProperties
    ) {
        this.appPatients = appPatients;
        this.appHelpOrders = appHelpOrders;
        this.adminHelpOrders = adminHelpOrders;
        this.adminPrescriptions = adminPrescriptions;
        this.prescriptions = prescriptions;
        this.prescriptionAttachments = prescriptionAttachments;
        this.helpOrderEvents = helpOrderEvents;
        this.helpOrderAttachments = helpOrderAttachments;
        this.fileAssets = fileAssets;
        this.storage = storage;
        this.storageProperties = storageProperties;
    }

    public Download appPrescription(String subject, Long bindingId, Long prescriptionId, Long attachmentId) {
        AccessContext context = requireCurrentCareContext(subject, bindingId);
        Long tenantId = context.patient().getTenantId();
        var prescription = prescriptions.selectByIdAndTenant(tenantId, prescriptionId);
        if (prescription == null || !context.patient().getId().equals(prescription.getPatientId())) {
            throw notFound();
        }
        return prescription(tenantId, prescriptionId, attachmentId);
    }

    public Download adminPrescription(JwtClaims claims, Long prescriptionId, Long attachmentId) {
        adminPrescriptions.requireViewAccess(claims, prescriptionId);
        return prescription(claims.getTenantId(), prescriptionId, attachmentId);
    }

    public Download appHelpOrder(String subject, Long bindingId, Long orderId, Long eventId, Long attachmentId) {
        AccessContext context = requireCurrentCareContext(subject, bindingId);
        appHelpOrders.requireViewAccess(context, orderId);
        return helpOrder(context.patient().getTenantId(), orderId, eventId, attachmentId);
    }

    public Download adminHelpOrder(JwtClaims claims, Long orderId, Long eventId, Long attachmentId) {
        adminHelpOrders.requireViewAccess(claims, orderId);
        return helpOrder(claims.getTenantId(), orderId, eventId, attachmentId);
    }

    private AccessContext requireCurrentCareContext(String subject, Long bindingId) {
        AccessContext context = appPatients.requireAccessContext(subject);
        if ("FAMILY".equals(context.operatorType())) {
            if (context.binding() == null || bindingId == null || !bindingId.equals(context.binding().getId())) {
                throw new BusinessException(403, "PATIENT_ACCESS_REVOKED");
            }
        } else if (bindingId != null) {
            throw new BusinessException(403, "PATIENT_ACCESS_REVOKED");
        }
        return context;
    }

    private Download prescription(Long tenantId, Long prescriptionId, Long attachmentId) {
        var attachment = prescriptionAttachments.selectForDownload(tenantId, prescriptionId, attachmentId);
        if (attachment == null) {
            throw notFound();
        }
        return read(tenantId, attachment.getFileAssetId(), "PRESCRIPTION", false);
    }

    private Download helpOrder(Long tenantId, Long orderId, Long eventId, Long attachmentId) {
        var event = helpOrderEvents.selectForAttachment(tenantId, orderId, eventId);
        if (event == null) {
            throw notFound();
        }
        if (attachmentId == null) {
            if (event.getAttachmentFileAssetId() == null || !helpOrderAttachments.selectDtosByEventId(tenantId, eventId).isEmpty()) {
                throw notFound();
            }
            return read(tenantId, event.getAttachmentFileAssetId(), "HELP_ORDER_IMAGE", false);
        }
        var attachment = helpOrderAttachments.selectById(tenantId, attachmentId);
        if (attachment == null || !eventId.equals(attachment.getHelpOrderEventId())) {
            throw notFound();
        }
        return switch (attachment.getAttachmentType()) {
            case "AUDIO" -> read(tenantId, attachment.getFileAssetId(), "HELP_ORDER_AUDIO", true);
            case "IMAGE" -> read(tenantId, attachment.getFileAssetId(), "HELP_ORDER_IMAGE", false);
            default -> throw notFound();
        };
    }

    private Download read(Long tenantId, Long fileId, String businessType, boolean audio) {
        var file = fileAssets.selectByIdAndTenant(tenantId, fileId);
        if (file == null || !businessType.equals(file.getBusinessType())
                || !Objects.equals(storageProperties.getBucket(), file.getBucket())
                || !StringUtils.hasText(file.getObjectKey()) || file.getMimeType() == null) {
            throw notFound();
        }

        String mime = file.getMimeType().toLowerCase(Locale.ROOT);
        String filename = audio ? switch (mime) {
            case "audio/webm" -> "voice.webm";
            case "audio/mp4" -> "voice.m4a";
            case "audio/mpeg" -> "voice.mp3";
            case "audio/wav", "audio/x-wav" -> "voice.wav";
            default -> throw notFound();
        } : switch (mime) {
            case "image/jpeg" -> "attachment.jpg";
            case "image/png" -> "attachment.png";
            case "image/webp" -> "attachment.webp";
            default -> throw notFound();
        };
        byte[] bytes = storage.readAttachmentBytes(file.getObjectKey(), MAX_SIZE_BYTES);
        if (bytes == null || bytes.length == 0) {
            throw notFound();
        }
        return new Download(bytes, mime, filename);
    }

    private BusinessException notFound() {
        return new BusinessException(404, "ATTACHMENT_NOT_FOUND");
    }

    public record Download(byte[] bytes, String mimeType, String filename) {
    }
}
