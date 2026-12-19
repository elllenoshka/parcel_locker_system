package com.db.repository;

import com.db.entity.ProcessedMessageEntity;
import com.db.entity.ProcessedMessageId;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ProcessedMessageRepository
        extends JpaRepository<ProcessedMessageEntity, ProcessedMessageId> {

    boolean existsByHandlerAndEventId(String handler, String eventId);
}