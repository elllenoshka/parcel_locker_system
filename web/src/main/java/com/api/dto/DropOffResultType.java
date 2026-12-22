package com.api.dto;

public enum DropOffResultType {
    COMPLETED("drop_off.completed"),
    FAILED("drop_off.failed"),
    REJECTED("drop_off.rejected");

    private final String eventType;

    DropOffResultType(String eventType) {
        this.eventType = eventType;
    }

    public String eventType() {
        return eventType;
    }

    public boolean isFailure() {
        return this != COMPLETED;
    }

    public static DropOffResultType fromEventType(String value) {
        for (DropOffResultType type : values()) {
            if (type.eventType.equals(value)) {
                return type;
            }
        }
        return null;
    }
}
