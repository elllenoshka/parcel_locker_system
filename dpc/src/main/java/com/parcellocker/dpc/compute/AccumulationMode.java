package com.parcellocker.dpc.compute;

public enum AccumulationMode {

    SHARED_UNSAFE("shared_unsafe"),
    SHARED_LOCKED("shared_locked"),
    LOCAL("local");

    private final String apiValue;

    AccumulationMode(String apiValue) {
        this.apiValue = apiValue;
    }

    public String getApiValue() {
        return apiValue;
    }

    public static AccumulationMode fromApiValue(String value) {

        if (value == null || value.isBlank()) {
            return LOCAL;
        }

        for (AccumulationMode mode : values()) {
            if (mode.apiValue.equalsIgnoreCase(value.trim())) {
                return mode;
            }
        }

        throw new IllegalArgumentException(
                "Unsupported accumulation mode: " + value
        );
    }
}
