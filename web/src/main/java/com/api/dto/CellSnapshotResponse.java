package com.api.dto;

public record CellSnapshotResponse(
        String size,
        int total,
        int used
) {}