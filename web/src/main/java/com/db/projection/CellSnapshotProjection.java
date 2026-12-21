package com.db.projection;

public interface CellSnapshotProjection {

    String getLockerId();

    String getSize();

    Long getTotal();

    Long getUsed();
}