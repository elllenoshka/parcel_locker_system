package com.api.dto;

import java.util.List;

public record SnapshotResponse(
        List<LockerSnapshotResponse> lockers
) {}