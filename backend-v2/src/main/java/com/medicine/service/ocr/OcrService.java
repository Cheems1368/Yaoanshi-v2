package com.medicine.service.ocr;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.util.List;

public interface OcrService {

    String PARTIAL_RECOGNITION = "PARTIAL_RECOGNITION";

    OcrResult performOcr(byte[] imageBytes, String contentType);

    static List<String> readReviewWarnings(ObjectMapper objectMapper, String structuredItemsJson) {
        if (structuredItemsJson == null || structuredItemsJson.isBlank()) {
            return List.of();
        }
        try {
            JsonNode warnings = objectMapper.readTree(structuredItemsJson).path("reviewWarnings");
            if (warnings.isArray()) {
                for (JsonNode warning : warnings) {
                    if (PARTIAL_RECOGNITION.equals(warning.textValue())) {
                        return List.of(PARTIAL_RECOGNITION);
                    }
                }
            }
        } catch (JsonProcessingException ignored) {
            return List.of();
        }
        return List.of();
    }

    class OcrResult {
        private final boolean success;
        private final String extractedText;
        private final List<OcrItem> items;
        private final BigDecimal confidence;
        private final String responseJson;
        private final String failureReason;
        private final List<String> reviewWarnings;

        private OcrResult(boolean success, String extractedText, List<OcrItem> items, BigDecimal confidence, String responseJson,
                          String failureReason, List<String> reviewWarnings) {
            this.success = success;
            this.extractedText = extractedText;
            this.items = items == null ? List.of() : items;
            this.confidence = confidence;
            this.responseJson = responseJson;
            this.failureReason = failureReason;
            this.reviewWarnings = reviewWarnings;
        }

        public static OcrResult success(String extractedText, BigDecimal confidence, String responseJson) {
            return success(extractedText, List.of(), confidence, responseJson);
        }

        public static OcrResult success(String extractedText, List<OcrItem> items, BigDecimal confidence, String responseJson) {
            return success(extractedText, items, confidence, responseJson, List.of());
        }

        public static OcrResult success(String extractedText, List<OcrItem> items, BigDecimal confidence,
                                        String responseJson, List<String> reviewWarnings) {
            return new OcrResult(true, extractedText, items, confidence, responseJson, null, List.copyOf(reviewWarnings));
        }

        public static OcrResult failure(String responseJson) {
            return failure(responseJson, responseJson);
        }

        public static OcrResult failure(String responseJson, String failureReason) {
            return new OcrResult(false, null, List.of(), BigDecimal.ZERO, responseJson, failureReason, List.of());
        }

        public static OcrResult reviewRequired(String medicationText, String failureReason) {
            return new OcrResult(false, medicationText, List.of(), BigDecimal.ZERO, null, failureReason, List.of());
        }

        public boolean isSuccess() {
            return success;
        }

        public String getExtractedText() {
            return extractedText;
        }

        public List<OcrItem> getItems() {
            return items;
        }

        public BigDecimal getConfidence() {
            return confidence;
        }

        public String getResponseJson() {
            return responseJson;
        }

        public String getFailureReason() {
            return failureReason;
        }

        public List<String> getReviewWarnings() {
            return reviewWarnings;
        }
    }

    class OcrItem {
        private String drugName;
        private String drugSpec;
        private String dosage;
        private String frequency;
        private String route;
        private Integer durationDays;
        private String note;
        private BigDecimal confidence;

        public String getDrugName() {
            return drugName;
        }

        public void setDrugName(String drugName) {
            this.drugName = drugName;
        }

        public String getDrugSpec() {
            return drugSpec;
        }

        public void setDrugSpec(String drugSpec) {
            this.drugSpec = drugSpec;
        }

        public String getDosage() {
            return dosage;
        }

        public void setDosage(String dosage) {
            this.dosage = dosage;
        }

        public String getFrequency() {
            return frequency;
        }

        public void setFrequency(String frequency) {
            this.frequency = frequency;
        }

        public String getRoute() {
            return route;
        }

        public void setRoute(String route) {
            this.route = route;
        }

        public Integer getDurationDays() {
            return durationDays;
        }

        public void setDurationDays(Integer durationDays) {
            this.durationDays = durationDays;
        }

        public String getNote() {
            return note;
        }

        public void setNote(String note) {
            this.note = note;
        }

        public BigDecimal getConfidence() {
            return confidence;
        }

        public void setConfidence(BigDecimal confidence) {
            this.confidence = confidence;
        }
    }
}
