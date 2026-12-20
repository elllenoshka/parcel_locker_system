package com.api.dto;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.OffsetDateTime;

public record NotificationItemResponse(
        String notificationId,
        String position,
        String type,
        JsonNode payload,
        OffsetDateTime createdAt,
        OffsetDateTime readAt
) {}
