package com.api.dto;

import com.db.entity.OperationEntity;

public record OperationResponse(
        String id,
        String status,
        Long version,
        String result,
        String errorCode,
        String errorMessage
) {
    public static OperationResponse from(OperationEntity operation) {
        return new OperationResponse(
                operation.getId(),
                operation.getStatus(),
                operation.getVersion(),
                operation.getResult(),
                operation.getErrorCode(),
                operation.getErrorMessage()
        );
    }
}