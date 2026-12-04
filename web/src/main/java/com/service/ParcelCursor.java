package com.service;

import java.time.Instant;

public record ParcelCursor(
        Instant createdAt,
        String id
) {
}