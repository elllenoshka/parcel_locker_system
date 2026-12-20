package com.api.dto;

import java.util.List;

public record NotificationPageResponse(
        List<NotificationItemResponse> items,
        String nextAfter,
        boolean hasMore
) {}
