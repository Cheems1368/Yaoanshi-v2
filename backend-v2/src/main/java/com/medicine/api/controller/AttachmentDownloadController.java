package com.medicine.api.controller;

import com.medicine.common.exception.BusinessException;
import com.medicine.common.exception.ErrorCode;
import com.medicine.common.model.CommonResult;
import com.medicine.service.auth.JwtClaims;
import com.medicine.service.storage.AttachmentDownloadService;
import com.medicine.service.storage.AttachmentDownloadService.Download;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpRange;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Arrays;
import java.util.List;

@RestController
public class AttachmentDownloadController {

    private final AttachmentDownloadService downloads;

    public AttachmentDownloadController(AttachmentDownloadService downloads) {
        this.downloads = downloads;
    }

    @GetMapping("/app-api/prescriptions/{id}/attachments/{attachmentId}/download")
    public ResponseEntity<byte[]> appPrescription(
            @PathVariable("id") Long id,
            @PathVariable("attachmentId") Long attachmentId,
            @RequestParam(name = "bindingId", required = false) Long bindingId,
            @RequestHeader(name = HttpHeaders.RANGE, required = false) String range,
            Authentication authentication
    ) {
        return respond(downloads.appPrescription(authentication.getName(), bindingId, id, attachmentId), range);
    }

    @GetMapping("/admin-api/prescriptions/{id}/attachments/{attachmentId}/download")
    public ResponseEntity<byte[]> adminPrescription(
            @PathVariable("id") Long id,
            @PathVariable("attachmentId") Long attachmentId,
            @RequestHeader(name = HttpHeaders.RANGE, required = false) String range,
            Authentication authentication
    ) {
        return respond(downloads.adminPrescription((JwtClaims) authentication.getDetails(), id, attachmentId), range);
    }

    @GetMapping({
            "/app-api/help-orders/{id}/events/{eventId}/attachments/{attachmentId}/download",
            "/app-api/help-orders/{id}/events/{eventId}/legacy-attachment/download"
    })
    public ResponseEntity<byte[]> appHelpOrder(
            @PathVariable("id") Long id,
            @PathVariable("eventId") Long eventId,
            @PathVariable(name = "attachmentId", required = false) Long attachmentId,
            @RequestParam(name = "bindingId", required = false) Long bindingId,
            @RequestHeader(name = HttpHeaders.RANGE, required = false) String range,
            Authentication authentication
    ) {
        return respond(downloads.appHelpOrder(authentication.getName(), bindingId, id, eventId, attachmentId), range);
    }

    @GetMapping({
            "/admin-api/help-orders/{id}/events/{eventId}/attachments/{attachmentId}/download",
            "/admin-api/help-orders/{id}/events/{eventId}/legacy-attachment/download"
    })
    public ResponseEntity<byte[]> adminHelpOrder(
            @PathVariable("id") Long id,
            @PathVariable("eventId") Long eventId,
            @PathVariable(name = "attachmentId", required = false) Long attachmentId,
            @RequestHeader(name = HttpHeaders.RANGE, required = false) String range,
            Authentication authentication
    ) {
        return respond(downloads.adminHelpOrder((JwtClaims) authentication.getDetails(), id, eventId, attachmentId), range);
    }

    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<CommonResult<Void>> failure(BusinessException exception) {
        int code = exception.getCode();
        HttpStatus status;
        if (code == 401) {
            status = HttpStatus.UNAUTHORIZED;
        } else if (code == 403 || code == ErrorCode.HELP_ORDER_PERMISSION_DENIED.getCode()
                || code == ErrorCode.PATIENT_MANAGEMENT_PERMISSION_DENIED.getCode()
                || code == ErrorCode.ADMIN_AUTH_INVALID.getCode()) {
            status = HttpStatus.FORBIDDEN;
        } else if (code == 503) {
            status = HttpStatus.SERVICE_UNAVAILABLE;
        } else {
            status = HttpStatus.NOT_FOUND;
        }
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore())
                .body(CommonResult.fail(code, exception.getMessage()));
    }

    private ResponseEntity<byte[]> respond(Download download, String range) {
        byte[] bytes = download.bytes();
        HttpHeaders headers = new HttpHeaders();
        headers.setCacheControl(CacheControl.noStore());
        headers.set("X-Content-Type-Options", "nosniff");
        headers.set(HttpHeaders.ACCEPT_RANGES, "bytes");
        if (range == null) {
            setContentHeaders(headers, download, bytes.length);
            return new ResponseEntity<>(bytes, headers, HttpStatus.OK);
        }

        try {
            List<HttpRange> ranges = HttpRange.parseRanges(range);
            if (ranges.size() == 1) {
                long start = ranges.get(0).getRangeStart(bytes.length);
                long end = ranges.get(0).getRangeEnd(bytes.length);
                if (start >= 0 && start < bytes.length && end >= start) {
                    headers.set(HttpHeaders.CONTENT_RANGE, "bytes " + start + "-" + end + "/" + bytes.length);
                    setContentHeaders(headers, download, end - start + 1);
                    return new ResponseEntity<>(Arrays.copyOfRange(bytes, (int) start, (int) end + 1),
                            headers, HttpStatus.PARTIAL_CONTENT);
                }
            }
        } catch (IllegalArgumentException ignored) {
            // Return the same response for malformed and unsatisfiable ranges.
        }
        headers.set(HttpHeaders.CONTENT_RANGE, "bytes */" + bytes.length);
        return new ResponseEntity<>(headers, HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE);
    }

    private void setContentHeaders(HttpHeaders headers, Download download, long size) {
        headers.setContentType(MediaType.parseMediaType(download.mimeType()));
        headers.setContentLength(size);
        headers.setContentDisposition(ContentDisposition.inline().filename(download.filename()).build());
    }
}
