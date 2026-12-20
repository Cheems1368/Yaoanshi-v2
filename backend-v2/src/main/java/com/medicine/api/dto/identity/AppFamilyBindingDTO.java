package com.medicine.api.dto.identity;

public class AppFamilyBindingDTO {

    private Long id;
    private Long familyAccountId;
    private String displayName;
    private String mobileMasked;
    private String relationshipType;
    private String status;
    private String authorizedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Long getFamilyAccountId() { return familyAccountId; }
    public void setFamilyAccountId(Long familyAccountId) { this.familyAccountId = familyAccountId; }

    public String getDisplayName() { return displayName; }
    public void setDisplayName(String displayName) { this.displayName = displayName; }

    public String getMobileMasked() { return mobileMasked; }
    public void setMobileMasked(String mobileMasked) { this.mobileMasked = mobileMasked; }

    public String getRelationshipType() { return relationshipType; }
    public void setRelationshipType(String relationshipType) { this.relationshipType = relationshipType; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public String getAuthorizedAt() { return authorizedAt; }
    public void setAuthorizedAt(String authorizedAt) { this.authorizedAt = authorizedAt; }

    private Long patientId;
    public Long getPatientId() { return patientId; }
    public void setPatientId(Long patientId) { this.patientId = patientId; }

    private String patientName;
    public String getPatientName() { return patientName; }
    public void setPatientName(String patientName) { this.patientName = patientName; }

    private String familyDisplayName;
    public String getFamilyDisplayName() { return familyDisplayName; }
    public void setFamilyDisplayName(String familyDisplayName) { this.familyDisplayName = familyDisplayName; }

    private String familyMobileMasked;
    public String getFamilyMobileMasked() { return familyMobileMasked; }
    public void setFamilyMobileMasked(String familyMobileMasked) { this.familyMobileMasked = familyMobileMasked; }

    private String invitedAt;
    public String getInvitedAt() { return invitedAt; }
    public void setInvitedAt(String invitedAt) { this.invitedAt = invitedAt; }

    private String expiresAt;
    public String getExpiresAt() { return expiresAt; }
    public void setExpiresAt(String expiresAt) { this.expiresAt = expiresAt; }

}
