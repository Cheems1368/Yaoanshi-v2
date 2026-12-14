package com.medicine.service.app;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.medicine.api.dto.ddi.AdminDdiRiskCardDTO;
import com.medicine.api.dto.ddi.AppDdiScreenResult;
import com.medicine.common.exception.BusinessException;
import com.medicine.config.JwtProperties;
import com.medicine.domain.helporder.HelpOrder;
import com.medicine.domain.identity.Patient;
import com.medicine.service.auth.AppPatientService;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionTimedOutException;
import org.springframework.transaction.TransactionSystemException;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

@Service
public class SelfReportScreening {
    private final AppDdiScreeningService ddi;
    private final AppPatientService patients;
    private final JwtProperties jwt;
    private final ObjectMapper json;

    public SelfReportScreening(AppDdiScreeningService ddi, AppPatientService patients, JwtProperties jwt, ObjectMapper json) {
        this.ddi = ddi;
        this.patients = patients;
        this.jwt = jwt;
        this.json = json;
    }

    public AppDdiScreenResult preview(String subject, List<String> names) {
        var patient = patients.requireAccessContext(subject).patient();
        var result = ddi.screenBatch(patient.getTenantId() == null ? 1L : patient.getTenantId(), patient, names, null);
        issue(patient, names, result);
        return result;
    }

    // Keep rule reads outside the transaction that must persist a failed screening.
    public AppDdiScreenResult evaluate(Long tenantId, Patient patient, List<String> names, Long orderId) {
        try {
            return ddi.screenBatch(tenantId, patient, names, orderId);
        } catch (DataAccessException | TransactionTimedOutException unavailable) {
            return null;
        } catch (TransactionSystemException rollback) {
            // A cancelled MySQL query can close the read connection before Spring rolls it back.
            Throwable cause = rollback.getApplicationException();
            if (cause instanceof DataAccessException || cause instanceof TransactionTimedOutException) return null;
            throw rollback;
        }
    }

    public void apply(HelpOrder order, AppDdiScreenResult result, LocalDateTime now) {
        if (result == null) {
            order.setScreeningStatus("PENDING_RECHECK");
            order.setScreeningFailureCode("SCREENING_UNAVAILABLE");
            if (order.getPriority() == null) order.setPriority("NORMAL");
            return;
        }
        boolean high = result.getAlerts().stream().anyMatch(a -> "HIGH".equalsIgnoreCase(a.getSeverity()));
        order.setScreeningStatus("COMPLETED");
        order.setScreeningFailureCode(null);
        order.setScreeningRiskLevel(high ? "HIGH" : result.getAlerts().isEmpty() ? "NONE" : "MEDIUM");
        order.setPriority(high ? "URGENT" : "NORMAL");
        order.setScreeningCheckedAt(now);
        order.setScreeningResultJson(encode(result.getCards()));
    }

    public List<AdminDdiRiskCardDTO> cards(HelpOrder order) {
        if (order.getScreeningResultJson() == null) return List.of();
        try {
            return json.readValue(order.getScreeningResultJson(), new TypeReference<>() {});
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Invalid screening snapshot", ex);
        }
    }

    public static void requireCompleted(HelpOrder order) {
        if (!"COMPLETED".equals(order.getScreeningStatus())) {
            throw new BusinessException(409, "DDI_RECHECK_REQUIRED");
        }
    }

    public void issue(Patient patient, List<String> names, AppDdiScreenResult result) {
        if (!result.getAlerts().isEmpty()) {
            result.setConfirmationToken(sign(patient, names, result, UUID.randomUUID().toString()));
        }
    }

    public boolean confirmed(Patient patient, List<String> names, AppDdiScreenResult result, String token) {
        if (token == null || token.length() != 101 || token.charAt(36) != '.') return false;
        String expected = sign(patient, names, result, token.substring(0, 36));
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), token.getBytes(StandardCharsets.UTF_8));
    }

    private String sign(Patient patient, List<String> names, AppDdiScreenResult result, String nonce) {
        return nonce + "." + digest("confirm", patient, encode(List.of(nonce, names, result.getAlerts())));
    }

    public String digest(String purpose, Patient patient, String value) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(jwt.getSecret().getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            String input = "self-report:" + purpose + ":" + patient.getTenantId() + ":" + patient.getId() + ":" + value;
            return HexFormat.of().formatHex(mac.doFinal(input.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private String encode(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
