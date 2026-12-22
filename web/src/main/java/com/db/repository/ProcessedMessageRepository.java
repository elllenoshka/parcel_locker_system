package com.db.repository;

import com.db.entity.ProcessedMessageEntity;
import com.db.entity.ProcessedMessageId;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.OffsetDateTime;

public interface ProcessedMessageRepository
        extends JpaRepository<ProcessedMessageEntity, ProcessedMessageId> {

    boolean existsByHandlerAndEventId(String handler, String eventId);


    @Modifying
    @Query(value = """
        INSERT INTO processed_message (
            handler,
            event_id,
            processed_at
        )
        VALUES (
            :handler,
            :eventId,
            :processedAt
        )
        ON CONFLICT (handler, event_id) DO NOTHING
        """, nativeQuery = true)
    int markProcessed(
            @Param("handler") String handler,
            @Param("eventId") String eventId,
            @Param("processedAt") OffsetDateTime processedAt
    );

    @Modifying
    @Query(value = """
        INSERT INTO processed_message (
            handler, event_id, processed_at, event_type, drop_id,
            parcel_id, locker_id, cell_size, reason_code, disposition
        )
        VALUES (
            :handler, :eventId, :processedAt, :eventType, :dropId,
            :parcelId, :lockerId, :cellSize, :reasonCode, 'recorded'
        )
        ON CONFLICT (handler, event_id) DO NOTHING
        """, nativeQuery = true)
    int recordDropOffResult(
            @Param("handler") String handler,
            @Param("eventId") String eventId,
            @Param("processedAt") OffsetDateTime processedAt,
            @Param("eventType") String eventType,
            @Param("dropId") String dropId,
            @Param("parcelId") String parcelId,
            @Param("lockerId") String lockerId,
            @Param("cellSize") String cellSize,
            @Param("reasonCode") String reasonCode
    );

    @Modifying
    @Query(value = """
        UPDATE processed_message
        SET disposition = :disposition
        WHERE handler = :handler AND event_id = :eventId
        """, nativeQuery = true)
    int setDisposition(
            @Param("handler") String handler,
            @Param("eventId") String eventId,
            @Param("disposition") String disposition
    );
}
