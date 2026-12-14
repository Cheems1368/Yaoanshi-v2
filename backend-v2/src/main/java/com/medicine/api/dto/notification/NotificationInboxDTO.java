package com.medicine.api.dto.notification;

import java.util.List;

public record NotificationInboxDTO(List<Item> items, long cursor, boolean hasMore) {
    public record Item(Long notificationId, Long businessId, String businessType, String createdAt) { }
}
