package com.medicine.service.notification;

public record CareContextChanged(Long accountId, Long bindingId, String businessType) { }
