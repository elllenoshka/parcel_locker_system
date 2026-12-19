package com.db.entity;

import jakarta.persistence.*;
import java.time.OffsetDateTime;

@Entity
@Table(name = "processed_message")
@IdClass(ProcessedMessageId.class)
public class ProcessedMessageEntity {

    @Id
    @Column(name = "handler", nullable = false, length = 100)
    private String handler;

    @Id
    @Column(name = "event_id", nullable = false)
    private String eventId;

    @Column(name = "processed_at", nullable = false)
    private OffsetDateTime processedAt;

    public ProcessedMessageEntity() {
    }

    public String getHandler() { return handler; }
    public void setHandler(String handler) { this.handler = handler; }

    public String getEventId() { return eventId; }
    public void setEventId(String eventId) { this.eventId = eventId; }

    public OffsetDateTime getProcessedAt() { return processedAt; }
    public void setProcessedAt(OffsetDateTime processedAt) {
        this.processedAt = processedAt;
    }
}
