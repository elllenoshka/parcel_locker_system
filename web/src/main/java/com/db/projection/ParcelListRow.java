package com.db.projection;

import java.time.Instant;

public interface ParcelListRow {

    String getId();

    String getLockerId();

    String getCellId();

    String getRecipientPhone();

    Integer getWeightG();

    String getSize();

    String getStatus();

    Long getVersion();

    Instant getCreatedAt();

    Instant getExpiresAt();
}