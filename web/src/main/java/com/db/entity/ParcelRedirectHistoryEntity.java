package com.db.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "parcel_redirect_history")
public class ParcelRedirectHistoryEntity {

    @Id
    @Column(nullable = false)
    private String id;

    @Column(name = "parcel_id", nullable = false)
    private String parcelId;

    @Column(name = "sender_id", nullable = false)
    private String senderId;

    @Column(name = "source_cell_id", nullable = false)
    private String sourceCellId;

    @Column(name = "target_cell_id", nullable = false)
    private String targetCellId;

    @Column(name = "idempotency_key", nullable = false, length = 128)
    private String idempotencyKey;

    @Column(name = "previous_parcel_version", nullable = false)
    private Long previousParcelVersion;

    @Column(name = "new_parcel_version", nullable = false)
    private Long newParcelVersion;

    @Column(name = "redirected_at", nullable = false)
    private Instant redirectedAt;

    protected ParcelRedirectHistoryEntity() {
    }

    public ParcelRedirectHistoryEntity(
            String id,
            String parcelId,
            String senderId,
            String sourceCellId,
            String targetCellId,
            String idempotencyKey,
            Long previousParcelVersion,
            Long newParcelVersion,
            Instant redirectedAt
    ) {
        this.id = id;
        this.parcelId = parcelId;
        this.senderId = senderId;
        this.sourceCellId = sourceCellId;
        this.targetCellId = targetCellId;
        this.idempotencyKey = idempotencyKey;
        this.previousParcelVersion = previousParcelVersion;
        this.newParcelVersion = newParcelVersion;
        this.redirectedAt = redirectedAt;
    }

    public String getId() { return id; }
    public String getParcelId() { return parcelId; }
    public String getSenderId() { return senderId; }
    public String getSourceCellId() { return sourceCellId; }
    public String getTargetCellId() { return targetCellId; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public Long getPreviousParcelVersion() { return previousParcelVersion; }
    public Long getNewParcelVersion() { return newParcelVersion; }
    public Instant getRedirectedAt() { return redirectedAt; }
}
