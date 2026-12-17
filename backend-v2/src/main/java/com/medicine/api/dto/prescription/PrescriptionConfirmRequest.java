package com.medicine.api.dto.prescription;

import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.List;

public class PrescriptionConfirmRequest {

    private Integer originalItemCount;
    private List<ItemInput> items;

    public Integer getOriginalItemCount() {
        return originalItemCount;
    }

    public void setOriginalItemCount(Integer originalItemCount) {
        this.originalItemCount = originalItemCount;
    }

    @JsonSetter("originalItemCount")
    private void readOriginalItemCount(JsonNode value) {
        originalItemCount = value != null && value.isIntegralNumber() && value.canConvertToInt() ? value.intValue() : null;
    }

    public List<ItemInput> getItems() {
        return items;
    }

    public void setItems(List<ItemInput> items) {
        this.items = items;
    }

    public static class ItemInput {
        private String drugName;
        private Boolean reviewed;
        private String drugSpec;
        private String dosage;
        private String frequency;
        private String route;
        private Integer durationDays;

        public String getDrugName() {
            return drugName;
        }

        public void setDrugName(String drugName) {
            this.drugName = drugName;
        }

        @JsonSetter("drugName")
        private void readDrugName(JsonNode value) {
            drugName = value == null ? null : value.textValue();
        }

        public Boolean getReviewed() {
            return reviewed;
        }

        public void setReviewed(Boolean reviewed) {
            this.reviewed = reviewed;
        }

        @JsonSetter("reviewed")
        private void readReviewed(JsonNode value) {
            reviewed = value != null && value.isBoolean() ? value.booleanValue() : null;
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
    }
}
