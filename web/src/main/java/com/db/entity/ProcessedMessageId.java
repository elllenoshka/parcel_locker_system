package com.db.entity;

import java.io.Serializable;
import java.util.Objects;

public class ProcessedMessageId implements Serializable {

    private String handler;
    private String eventId;

    public ProcessedMessageId() {
    }

    public ProcessedMessageId(String handler, String eventId) {
        this.handler = handler;
        this.eventId = eventId;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) return true;
        if (!(other instanceof ProcessedMessageId that)) return false;
        return Objects.equals(handler, that.handler)
                && Objects.equals(eventId, that.eventId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(handler, eventId);
    }
}
