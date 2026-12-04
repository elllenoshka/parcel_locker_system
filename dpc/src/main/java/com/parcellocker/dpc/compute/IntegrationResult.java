package com.parcellocker.dpc.compute;

public record IntegrationResult(
        double value,
        double reference,
        double error,
        double wallSeconds
) {
}