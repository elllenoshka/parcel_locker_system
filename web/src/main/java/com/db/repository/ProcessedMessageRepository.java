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
}