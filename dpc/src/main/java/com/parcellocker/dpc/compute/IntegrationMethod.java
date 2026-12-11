package com.parcellocker.dpc.compute;

public enum IntegrationMethod {

    MIDPOINT("midpoint"),
    TRAPEZOID("trapezoid"),
    SIMPSON("simpson");

    private final String apiValue;

    IntegrationMethod(String apiValue) {
        this.apiValue = apiValue;
    }

    public String getApiValue() {
        return apiValue;
    }

    public static IntegrationMethod fromApiValue(String value) {

        if (value == null) {
            throw new IllegalArgumentException(
                    "Integration method is required"
            );
        }

        for (IntegrationMethod method : values()) {
            if (method.apiValue.equalsIgnoreCase(value)) {
                return method;
            }
        }

        throw new IllegalArgumentException(
                "Unsupported integration method: " + value
        );
    }
}