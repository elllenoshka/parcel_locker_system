package com.api.dto;

import java.time.Instant;

public record CreateParcelResponse(
        String id,
        String cellId,
        String status,
        Instant createdAt,
        Instant expiresAt
) {
}
