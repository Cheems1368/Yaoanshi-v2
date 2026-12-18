package com.medicine.service.storage;

import com.medicine.service.auth.AppPatientService.AccessContext;

public final class AttachmentDownloadPath {

    private AttachmentDownloadPath() {
    }

    public static String prescription(AccessContext appContext, Long prescriptionId, Long attachmentId) {
        return prefix(appContext) + "/prescriptions/" + prescriptionId + "/attachments/" + attachmentId
                + "/download" + bindingQuery(appContext);
    }

    public static String helpOrder(AccessContext appContext, Long orderId, Long eventId, Long attachmentId) {
        String attachment = attachmentId == null ? "/legacy-attachment" : "/attachments/" + attachmentId;
        return prefix(appContext) + "/help-orders/" + orderId + "/events/" + eventId
                + attachment + "/download" + bindingQuery(appContext);
    }

    private static String prefix(AccessContext appContext) {
        return appContext == null ? "/admin-api" : "/app-api";
    }

    private static String bindingQuery(AccessContext appContext) {
        return appContext == null || appContext.binding() == null
                ? "" : "?bindingId=" + appContext.binding().getId();
    }
}
