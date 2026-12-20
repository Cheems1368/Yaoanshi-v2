package com.medicine.api.dto.helporder;

import java.util.List;

public class HelpOrderDTO {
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
    private String orderNo;
    private Long patientId;
    private String patientName;
    private String submittedByType;
    private Long submittedById;
    private String category;
    private String title;
    private String description;
    private String status;
    private String priority;
    private Boolean requiresOfflineEmergency;
    private String currentHandlerType;
    private Long currentHandlerId;
    private String currentHandlerName;
    private Long responsiblePharmacistId;
    private Long assignedDoctorId;
    private String assignedDoctorName;
    private String firstRespondedAt;
    private String closedAt;
    private String rejectReason;
    private String serviceNotice;
    private Boolean submittedOutsideServiceHours;
    private String pharmacistResponseDueAt;
    private String pharmacistFirstRespondedAt;
    private String doctorResponseDueAt;
    private String doctorFirstRespondedAt;
    private String resolutionNote;
    private Boolean canArchiveEmergency;

    public Boolean getSubmittedOutsideServiceHours() { return submittedOutsideServiceHours; }
    public void setSubmittedOutsideServiceHours(Boolean value) { submittedOutsideServiceHours = value; }
    public String getPharmacistResponseDueAt() { return pharmacistResponseDueAt; }
    public void setPharmacistResponseDueAt(String value) { pharmacistResponseDueAt = value; }
    public String getPharmacistFirstRespondedAt() { return pharmacistFirstRespondedAt; }
    public void setPharmacistFirstRespondedAt(String value) { pharmacistFirstRespondedAt = value; }
    public String getDoctorResponseDueAt() { return doctorResponseDueAt; }
    public void setDoctorResponseDueAt(String value) { doctorResponseDueAt = value; }
    public String getDoctorFirstRespondedAt() { return doctorFirstRespondedAt; }
    public void setDoctorFirstRespondedAt(String value) { doctorFirstRespondedAt = value; }
    public String getResolutionNote() { return resolutionNote; }
    public void setResolutionNote(String value) { resolutionNote = value; }
    public Boolean getCanArchiveEmergency() { return canArchiveEmergency; }
    public void setCanArchiveEmergency(Boolean value) { canArchiveEmergency = value; }
    private String createdAt;
    private List<Long> attachmentFileAssetIds;
    private HelpOrderVoiceAttachmentRequest voiceAttachment;
    private PatientContextDTO patientContext;
    private List<EventDTO> events;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getOrderNo() {
        return orderNo;
    }

    public void setOrderNo(String orderNo) {
        this.orderNo = orderNo;
    }

    public Long getPatientId() {
        return patientId;
    }

    public void setPatientId(Long patientId) {
        this.patientId = patientId;
    }

    public String getPatientName() {
        return patientName;
    }

    public void setPatientName(String patientName) {
        this.patientName = patientName;
    }

    public String getSubmittedByType() {
        return submittedByType;
    }

    public void setSubmittedByType(String submittedByType) {
        this.submittedByType = submittedByType;
    }

    public Long getSubmittedById() {
        return submittedById;
    }

    public void setSubmittedById(Long submittedById) {
        this.submittedById = submittedById;
    }

    public String getCategory() {
        return category;
    }

    public void setCategory(String category) {
        this.category = category;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getPriority() {
        return priority;
    }

    public void setPriority(String priority) {
        this.priority = priority;
    }

    public Boolean getRequiresOfflineEmergency() {
        return requiresOfflineEmergency;
    }

    public void setRequiresOfflineEmergency(Boolean requiresOfflineEmergency) {
        this.requiresOfflineEmergency = requiresOfflineEmergency;
    }

    public String getCurrentHandlerType() {
        return currentHandlerType;
    }

    public void setCurrentHandlerType(String currentHandlerType) {
        this.currentHandlerType = currentHandlerType;
    }

    public Long getCurrentHandlerId() {
        return currentHandlerId;
    }

    public void setCurrentHandlerId(Long currentHandlerId) {
        this.currentHandlerId = currentHandlerId;
    }

    public String getCurrentHandlerName() {
        return currentHandlerName;
    }

    public void setCurrentHandlerName(String currentHandlerName) {
        this.currentHandlerName = currentHandlerName;
    }

    public Long getResponsiblePharmacistId() {
        return responsiblePharmacistId;
    }

    public void setResponsiblePharmacistId(Long responsiblePharmacistId) {
        this.responsiblePharmacistId = responsiblePharmacistId;
    }

    public Long getAssignedDoctorId() {
        return assignedDoctorId;
    }

    public void setAssignedDoctorId(Long assignedDoctorId) {
        this.assignedDoctorId = assignedDoctorId;
    }

    public String getAssignedDoctorName() {
        return assignedDoctorName;
    }

    public void setAssignedDoctorName(String assignedDoctorName) {
        this.assignedDoctorName = assignedDoctorName;
    }

    public String getFirstRespondedAt() {
        return firstRespondedAt;
    }

    public void setFirstRespondedAt(String firstRespondedAt) {
        this.firstRespondedAt = firstRespondedAt;
    }

    public String getClosedAt() {
        return closedAt;
    }

    public void setClosedAt(String closedAt) {
        this.closedAt = closedAt;
    }

    public String getRejectReason() {
        return rejectReason;
    }

    public void setRejectReason(String rejectReason) {
        this.rejectReason = rejectReason;
    }

    public String getServiceNotice() {
        return serviceNotice;
    }

    public void setServiceNotice(String serviceNotice) {
        this.serviceNotice = serviceNotice;
    }

    public String getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(String createdAt) {
        this.createdAt = createdAt;
    }

    public List<EventDTO> getEvents() {
        return events;
    }

    public void setEvents(List<EventDTO> events) {
        this.events = events;
    }

    public List<Long> getAttachmentFileAssetIds() {
        return attachmentFileAssetIds;
    }

    public void setAttachmentFileAssetIds(List<Long> attachmentFileAssetIds) {
        this.attachmentFileAssetIds = attachmentFileAssetIds;
    }

    public HelpOrderVoiceAttachmentRequest getVoiceAttachment() {
        return voiceAttachment;
    }

    public void setVoiceAttachment(HelpOrderVoiceAttachmentRequest voiceAttachment) {
        this.voiceAttachment = voiceAttachment;
    }

    public PatientContextDTO getPatientContext() {
        return patientContext;
    }

    public void setPatientContext(PatientContextDTO patientContext) {
        this.patientContext = patientContext;
    }

    public record MedicationContextDTO(Long id, String drugName, String dosage, String frequencyCode,
                                       String instructions, String status) { }

    public static class PatientContextDTO {
        private java.util.List<com.medicine.api.dto.ddi.AdminDdiRiskCardDTO> medicationRiskCards = java.util.List.of();
        private String medicationRiskCheckedAt;
        public java.util.List<com.medicine.api.dto.ddi.AdminDdiRiskCardDTO> getMedicationRiskCards() { return medicationRiskCards; }
        public void setMedicationRiskCards(java.util.List<com.medicine.api.dto.ddi.AdminDdiRiskCardDTO> value) { medicationRiskCards = value; }
        public String getMedicationRiskCheckedAt() { return medicationRiskCheckedAt; }
        public void setMedicationRiskCheckedAt(String value) { medicationRiskCheckedAt = value; }
        private java.util.List<MedicationContextDTO> activePlanItems = java.util.List.of();
        private java.util.List<MedicationContextDTO> selfReportedMedications = java.util.List.of();

        public java.util.List<MedicationContextDTO> getActivePlanItems() { return activePlanItems; }
        public void setActivePlanItems(java.util.List<MedicationContextDTO> value) { activePlanItems = value; }
        public java.util.List<MedicationContextDTO> getSelfReportedMedications() { return selfReportedMedications; }
        public void setSelfReportedMedications(java.util.List<MedicationContextDTO> value) { selfReportedMedications = value; }
        private String name;
        private String gender;
        private Integer age;
        private String primaryDiseaseName;
        private String drugAllergy;
        private String foodAllergy;
        private String medicalHistorySummary;
        private String currentMedicationSummary;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public String getGender() {
            return gender;
        }

        public void setGender(String gender) {
            this.gender = gender;
        }

        public Integer getAge() {
            return age;
        }

        public void setAge(Integer age) {
            this.age = age;
        }

        public String getPrimaryDiseaseName() {
            return primaryDiseaseName;
        }

        public void setPrimaryDiseaseName(String primaryDiseaseName) {
            this.primaryDiseaseName = primaryDiseaseName;
        }

        public String getDrugAllergy() {
            return drugAllergy;
        }

        public void setDrugAllergy(String drugAllergy) {
            this.drugAllergy = drugAllergy;
        }

        public String getFoodAllergy() {
            return foodAllergy;
        }

        public void setFoodAllergy(String foodAllergy) {
            this.foodAllergy = foodAllergy;
        }

        public String getMedicalHistorySummary() {
            return medicalHistorySummary;
        }

        public void setMedicalHistorySummary(String medicalHistorySummary) {
            this.medicalHistorySummary = medicalHistorySummary;
        }

        public String getCurrentMedicationSummary() {
            return currentMedicationSummary;
        }

        public void setCurrentMedicationSummary(String currentMedicationSummary) {
            this.currentMedicationSummary = currentMedicationSummary;
        }
    }

    public static class EventDTO {
        private Long id;
        private String eventType;
        private String fromStatus;
        private String toStatus;
        private String operatorType;
        private Long operatorId;
        private String operatorName;
        private String content;
        private Long attachmentFileAssetId;
        private List<HelpOrderAttachmentDTO> attachments;
        private String decisionResult;
        private String eventAt;

        public Long getId() {
            return id;
        }

        public void setId(Long id) {
            this.id = id;
        }

        public String getEventType() {
            return eventType;
        }

        public void setEventType(String eventType) {
            this.eventType = eventType;
        }

        public String getFromStatus() {
            return fromStatus;
        }

        public void setFromStatus(String fromStatus) {
            this.fromStatus = fromStatus;
        }

        public String getToStatus() {
            return toStatus;
        }

        public void setToStatus(String toStatus) {
            this.toStatus = toStatus;
        }

        public String getOperatorType() {
            return operatorType;
        }

        public void setOperatorType(String operatorType) {
            this.operatorType = operatorType;
        }

        public Long getOperatorId() {
            return operatorId;
        }

        public void setOperatorId(Long operatorId) {
            this.operatorId = operatorId;
        }

        public String getOperatorName() {
            return operatorName;
        }

        public void setOperatorName(String operatorName) {
            this.operatorName = operatorName;
        }

        public String getContent() {
            return content;
        }

        public void setContent(String content) {
            this.content = content;
        }

        public Long getAttachmentFileAssetId() {
            return attachmentFileAssetId;
        }

        public void setAttachmentFileAssetId(Long attachmentFileAssetId) {
            this.attachmentFileAssetId = attachmentFileAssetId;
        }

        public List<HelpOrderAttachmentDTO> getAttachments() {
            return attachments;
        }

        public void setAttachments(List<HelpOrderAttachmentDTO> attachments) {
            this.attachments = attachments;
        }

        public String getDecisionResult() {
            return decisionResult;
        }

        public void setDecisionResult(String decisionResult) {
            this.decisionResult = decisionResult;
        }

        public String getEventAt() {
            return eventAt;
        }

        public void setEventAt(String eventAt) {
            this.eventAt = eventAt;
        }
    }
}
