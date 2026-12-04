package com.api.dto;

import java.time.Instant;

public record ParcelItemResponse(
        String id,
        String lockerId,
        String cellId,
        String recipientPhone,
        Integer weightG,
        String size,
        String status,
        Instant createdAt,
        Instant expiresAt
) {
}