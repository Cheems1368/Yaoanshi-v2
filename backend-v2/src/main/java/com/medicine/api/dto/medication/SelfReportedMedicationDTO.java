package com.medicine.api.dto.medication;

public class SelfReportedMedicationDTO {
    private java.time.LocalDateTime screeningCheckedAt;
    public java.time.LocalDateTime getScreeningCheckedAt() { return screeningCheckedAt; }
    public void setScreeningCheckedAt(java.time.LocalDateTime screeningCheckedAt) { this.screeningCheckedAt = screeningCheckedAt; }

    private String screeningRiskLevel;
    public String getScreeningRiskLevel() { return screeningRiskLevel; }
    public void setScreeningRiskLevel(String screeningRiskLevel) { this.screeningRiskLevel = screeningRiskLevel; }

    private String screeningStatus;
    public String getScreeningStatus() { return screeningStatus; }
    public void setScreeningStatus(String screeningStatus) { this.screeningStatus = screeningStatus; }

    private com.medicine.api.dto.identity.CareOperatorDTO careOperator;
    public com.medicine.api.dto.identity.CareOperatorDTO getCareOperator() { return careOperator; }
    public void setCareOperator(com.medicine.api.dto.identity.CareOperatorDTO value) { careOperator = value; }


    private Long id;
    private Long patientId;
    private String drugName;
    private String dosage;
    /** PENDING / ACTIVE / STOPPED / TRANSFERRED */
    private String status;
    private String notes;
    /** PATIENT / FAMILY */
    private String operatorType;
    private Long operatorAccountId;
    private Long workOrderId;
    private Long transferredPlanItemId;
    private String createdAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Long getPatientId() { return patientId; }
    public void setPatientId(Long patientId) { this.patientId = patientId; }

    public String getDrugName() { return drugName; }
    public void setDrugName(String drugName) { this.drugName = drugName; }

    public String getDosage() { return dosage; }
    public void setDosage(String dosage) { this.dosage = dosage; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public String getNotes() { return notes; }
    public void setNotes(String notes) { this.notes = notes; }

    public String getOperatorType() { return operatorType; }
    public void setOperatorType(String operatorType) { this.operatorType = operatorType; }

    public Long getOperatorAccountId() { return operatorAccountId; }
    public void setOperatorAccountId(Long operatorAccountId) { this.operatorAccountId = operatorAccountId; }

    public Long getWorkOrderId() { return workOrderId; }
    public void setWorkOrderId(Long workOrderId) { this.workOrderId = workOrderId; }

    public Long getTransferredPlanItemId() { return transferredPlanItemId; }
    public void setTransferredPlanItemId(Long transferredPlanItemId) { this.transferredPlanItemId = transferredPlanItemId; }

    public String getCreatedAt() { return createdAt; }
    public void setCreatedAt(String createdAt) { this.createdAt = createdAt; }
}
