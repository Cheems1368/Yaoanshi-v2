package com.medicine.api.dto.identity;

public class AcceptFamilyInvitationRequest {
    private String familyDisplayName;
    private String relationshipType;
    public String getFamilyDisplayName() { return familyDisplayName; }
    public void setFamilyDisplayName(String value) { familyDisplayName = value; }
    public String getRelationshipType() { return relationshipType; }
    public void setRelationshipType(String value) { relationshipType = value; }
}
