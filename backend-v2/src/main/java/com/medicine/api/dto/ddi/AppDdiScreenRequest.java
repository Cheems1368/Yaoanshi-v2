package com.medicine.api.dto.ddi;

import java.util.List;

public class AppDdiScreenRequest {
    private String scenario;
    public String getScenario() { return scenario; }
    public void setScenario(String scenario) { this.scenario = scenario; }


    private List<String> newDrugNames;

    public List<String> getNewDrugNames() {
        return newDrugNames;
    }

    public void setNewDrugNames(List<String> newDrugNames) {
        this.newDrugNames = newDrugNames;
    }
}
