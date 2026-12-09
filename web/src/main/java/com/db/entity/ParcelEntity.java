package com.db.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "parcel")
public class ParcelEntity {

    @Id
    @Column(name = "id", nullable = false)
    private String id;

    @Column(name = "sender_id", nullable = false)
    private String senderId;

    @Column(name = "recipient_phone")
    private String recipientPhone;

    @Column(name = "weight_g", nullable = false)
    private Integer weightG;

    @Column(name = "size", nullable = false)
    private String size;

    @Column(name = "cell_id", nullable = false)
    private String cellId;

    @Column(name = "status", nullable = false)
    private String status;

    @Column(name = "version", nullable = false)
    private Long version;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    public ParcelEntity() {
    }

    public ParcelEntity(String id, String senderId, String recipientPhone, Integer weightG, String size, String cellId, String status, Long version, Instant createdAt, Instant expiresAt) {
        this.id = id;
        this.senderId = senderId;
        this.recipientPhone = recipientPhone;
        this.weightG = weightG;
        this.size = size;
        this.cellId = cellId;
        this.status = status;
        this.version = version;
        this.createdAt = createdAt;
        this.expiresAt = expiresAt;
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getSenderId() {
        return senderId;
    }

    public void setSenderId(String senderId) {
        this.senderId = senderId;
    }

    public String getRecipientPhone() {
        return recipientPhone;
    }

    public void setRecipientPhone(String recipientPhone) {
        this.recipientPhone = recipientPhone;
    }

    public Integer getWeightG() {
        return weightG;
    }

    public void setWeightG(Integer weightG) {
        this.weightG = weightG;
    }

    public String getSize() {
        return size;
    }

    public void setSize(String size) {
        this.size = size;
    }

    public String getCellId() {
        return cellId;
    }

    public void setCellId(String cellId) {
        this.cellId = cellId;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public Long getVersion() {
        return version;
    }

    public void setVersion(Long version) {
        this.version = version;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public void setExpiresAt(Instant expiresAt) {
        this.expiresAt = expiresAt;
    }
}