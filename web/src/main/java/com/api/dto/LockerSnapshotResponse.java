package com.api.dto;

import java.util.List;

public record LockerSnapshotResponse(
        String locker_id,
        List<CellSnapshotResponse> cells
) {}