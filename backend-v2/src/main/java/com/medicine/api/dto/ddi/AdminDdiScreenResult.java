package com.medicine.api.dto.ddi;

import java.util.List;

public class AdminDdiScreenResult {

    private Long expectedActivePlanId;

    public Long getExpectedActivePlanId() {
        return expectedActivePlanId;
    }

    public void setExpectedActivePlanId(Long expectedActivePlanId) {
        this.expectedActivePlanId = expectedActivePlanId;
    }

    private List<AdminDdiRiskCardDTO> alerts;

    public List<AdminDdiRiskCardDTO> getAlerts() {
        return alerts;
    }

    public void setAlerts(List<AdminDdiRiskCardDTO> alerts) {
        this.alerts = alerts;
    }
}
