package com.medicine.service.storage;

import com.medicine.common.exception.BusinessException;
import com.medicine.common.exception.ErrorCode;
import com.medicine.service.auth.AppPatientService.AccessContext;

import java.time.LocalDate;
import java.util.UUID;
import java.util.regex.Pattern;

public final class AttachmentUploadKey {

    private static final Pattern UPLOAD_NAME = Pattern.compile(
            "\\d{4}-\\d{2}-\\d{2}/[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}\\.[a-z0-9]+");

    private AttachmentUploadKey() {
    }

    public static String create(AccessContext context, String businessType, String extension) {
        return ownerPrefix(context, businessType) + LocalDate.now() + "/" + UUID.randomUUID() + extension;
    }

    public static void requireOwned(AccessContext context, String businessType, String objectKey) {
        String prefix = ownerPrefix(context, businessType);
        if (!objectKey.startsWith(prefix) || !UPLOAD_NAME.matcher(objectKey.substring(prefix.length())).matches()) {
            throw new BusinessException(ErrorCode.FILE_UPLOAD_INVALID_TYPE.getCode(), ErrorCode.FILE_UPLOAD_INVALID_TYPE.getMessage());
        }
    }

    public static boolean belongsToCareContext(AccessContext context, String businessType, String objectKey) {
        // Already registered historical uploads lack a care namespace. Only self accounts may attach them anew.
        return objectKey == null || !objectKey.startsWith(businessPrefix(businessType) + "/owned/")
                ? !"FAMILY".equals(context.operatorType())
                : objectKey.startsWith(ownerPrefix(context, businessType));
    }

    private static String ownerPrefix(AccessContext context, String businessType) {
        Long bindingId = context.binding() == null ? 0L : context.binding().getId();
        return businessPrefix(businessType) + "/owned/" + context.patient().getTenantId() + "/"
                + context.patient().getId() + "/" + context.appAccount().getId() + "/" + bindingId + "/";
    }

    private static String businessPrefix(String businessType) {
        return switch (businessType) {
            case "HELP_ORDER_IMAGE" -> "help-orders/images";
            case "HELP_ORDER_AUDIO" -> "help-orders/audio";
            case "HELP_ORDER_AUDIO_TRANSCRIPT_SOURCE" -> "help-orders/audio-transcript-source";
            default -> "prescriptions";
        };
    }
}
