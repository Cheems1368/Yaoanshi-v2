package com.medicine.api.dto.identity;

import com.medicine.api.dto.medication.DoseAdherenceDTO;

public class PatientAdherenceSummaryDTO {

    private String status;
    private Double sevenDayAdherence;
    private Double thirtyDayAdherence;
    private DoseAdherenceDTO sevenDay;
    private DoseAdherenceDTO thirtyDay;

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public Double getSevenDayAdherence() {
        return sevenDayAdherence;
    }

    public void setSevenDayAdherence(Double sevenDayAdherence) {
        this.sevenDayAdherence = sevenDayAdherence;
    }

    public Double getThirtyDayAdherence() {
        return thirtyDayAdherence;
    }

    public void setThirtyDayAdherence(Double thirtyDayAdherence) {
        this.thirtyDayAdherence = thirtyDayAdherence;
    }

    public DoseAdherenceDTO getSevenDay() {
        return sevenDay;
    }

    public void setSevenDay(DoseAdherenceDTO sevenDay) {
        this.sevenDay = sevenDay;
    }

    public DoseAdherenceDTO getThirtyDay() {
        return thirtyDay;
    }

    public void setThirtyDay(DoseAdherenceDTO thirtyDay) {
        this.thirtyDay = thirtyDay;
    }
}
