
package com.db.entity;

import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

@Entity
@Table(name = "outbox_event")
public class OutboxEventEntity {

    @Id
    private String id;

    @Column(name = "operation_id")
    private String operationId;

    @Column(name = "event_type", nullable = false)
    private String eventType;

    @Column(name = "entity_type", nullable = false)
    private String entityType;

    @Column(name = "entity_id", nullable = false)
    private String entityId;

    @Column(name = "entity_version", nullable = false)
    private Long entityVersion;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "payload", nullable = false, columnDefinition = "jsonb")
    private String payload;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "published_at")
    private Instant publishedAt;

    @Column(nullable = false)
    private Integer attempts = 0;

    @Column(name = "next_attempt_at", nullable = false)
    private Instant nextAttemptAt;

    @Column(name = "last_error")
    private String lastError;

    protected OutboxEventEntity() {}

    public OutboxEventEntity(
            String id, String operationId, String eventType,
            String entityType, String entityId, Long entityVersion,
            String payload
    ) {
        this.id = id;
        this.operationId = operationId;
        this.eventType = eventType;
        this.entityType = entityType;
        this.entityId = entityId;
        this.entityVersion = entityVersion;
        this.payload = payload;
        this.createdAt = Instant.now();
        this.nextAttemptAt = Instant.now();
        this.attempts = 0;
    }



    public String getId() { return id; }
    public String getEventType() { return eventType; }
    public String getEntityType() { return entityType; }
    public String getEntityId() { return entityId; }
    public Long getEntityVersion() { return entityVersion; }
    public String getPayload() { return payload; }
    public Integer getAttempts() { return attempts; }

    public void setPublishedAt(Instant publishedAt) {
        this.publishedAt = publishedAt;
    }

    public void setAttempts(Integer attempts) {
        this.attempts = attempts;
    }

    public void setNextAttemptAt(Instant nextAttemptAt) {
        this.nextAttemptAt = nextAttemptAt;
    }

    public void setLastError(String lastError) {
        this.lastError = lastError;
    }
}
