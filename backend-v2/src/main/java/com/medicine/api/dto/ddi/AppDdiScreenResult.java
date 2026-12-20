package com.medicine.api.dto.ddi;

import java.util.List;

public class AppDdiScreenResult {
    private String confirmationToken;
    public String getConfirmationToken() { return confirmationToken; }
    public void setConfirmationToken(String confirmationToken) { this.confirmationToken = confirmationToken; }


    @com.fasterxml.jackson.annotation.JsonIgnore
    private List<AdminDdiRiskCardDTO> cards;

    public List<AdminDdiRiskCardDTO> getCards() { return cards; }
    public void setCards(List<AdminDdiRiskCardDTO> cards) { this.cards = cards; }

    private List<AppDdiAlert> alerts;

    public List<AppDdiAlert> getAlerts() {
        return alerts;
    }

    public void setAlerts(List<AppDdiAlert> alerts) {
        this.alerts = alerts;
    }
}
