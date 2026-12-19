package com.kafka.dto;

public record PickupCodeIssueRequested(
        String operationId,
        String parcelId,
        String operationType
) {
}