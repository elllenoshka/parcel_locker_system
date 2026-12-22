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

    @Column(name = "event_type")
    private String eventType;

    @Column(name = "drop_id")
    private String dropId;

    @Column(name = "parcel_id")
    private String parcelId;

    @Column(name = "locker_id")
    private String lockerId;

    @Column(name = "cell_size")
    private String cellSize;

    @Column(name = "reason_code")
    private String reasonCode;

    @Column(name = "disposition")
    private String disposition;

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

    public String getEventType() { return eventType; }
    public String getDropId() { return dropId; }
    public String getParcelId() { return parcelId; }
    public String getLockerId() { return lockerId; }
    public String getCellSize() { return cellSize; }
    public String getReasonCode() { return reasonCode; }
    public String getDisposition() { return disposition; }
}
