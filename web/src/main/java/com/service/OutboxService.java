package com.service;

import com.db.entity.OutboxEventEntity;
import com.db.repository.OutboxEventRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

@Service
public class OutboxService {

    private final OutboxEventRepository repository;

    public OutboxService(OutboxEventRepository repository) {
        this.repository = repository;
    }

    @Transactional
    public List<OutboxEventEntity> lockBatch(int batchSize) {
        return repository.lockUnpublishedBatch(
                Instant.now(),
                batchSize
        );
    }
}