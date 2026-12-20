package com.medicine.api.dto.identity;

import java.time.LocalDateTime;

public class CareOperatorDTO {
    private Long accountId;
    private Long bindingId;
    private String operatorType;
    private String name;
    private String relationship;
    private LocalDateTime recordedAt;

    public Long getAccountId() { return accountId; }
    public void setAccountId(Long value) { accountId = value; }
    public Long getBindingId() { return bindingId; }
    public void setBindingId(Long value) { bindingId = value; }
    public String getOperatorType() { return operatorType; }
    public void setOperatorType(String value) { operatorType = value; }
    public String getName() { return name; }
    public void setName(String value) { name = value; }
    public String getRelationship() { return relationship; }
    public void setRelationship(String value) { relationship = value; }
    public LocalDateTime getRecordedAt() { return recordedAt; }
    public void setRecordedAt(LocalDateTime value) { recordedAt = value; }
}
