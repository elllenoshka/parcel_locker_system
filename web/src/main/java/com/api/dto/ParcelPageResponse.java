package com.api.dto;

import java.util.List;

public record ParcelPageResponse(
        List<ParcelItemResponse> items,
        String nextCursor
) {
}