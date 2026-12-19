package com.service;

import com.db.entity.NotificationEntity;
import com.db.entity.OperationEntity;
import com.db.entity.OutboxEventEntity;
import com.db.entity.ProcessedMessageEntity;
import com.db.repository.NotificationRepository;
import com.db.repository.OperationRepository;
import com.db.repository.OutboxEventRepository;
import com.db.repository.ProcessedMessageRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

@Service
public class PickupCodeResultService {

    private static final String HANDLER = "pickup-code-issue";

    private final OperationRepository operationRepository;
    private final ProcessedMessageRepository processedMessageRepository;
    private final NotificationRepository notificationRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final ObjectMapper objectMapper;

    public PickupCodeResultService(
            OperationRepository operationRepository,
            ProcessedMessageRepository processedMessageRepository,
            NotificationRepository notificationRepository,
            OutboxEventRepository outboxEventRepository,
            ObjectMapper objectMapper
    ) {
        this.operationRepository = operationRepository;
        this.processedMessageRepository = processedMessageRepository;
        this.notificationRepository = notificationRepository;
        this.outboxEventRepository = outboxEventRepository;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public void complete(
            String eventId,
            String operationId,
            String resultJson
    ) {
        OperationEntity operation = operationRepository
                .findByIdForUpdate(operationId)
                .orElseThrow(() -> new IllegalStateException(
                        "Operation not found: " + operationId
                ));

        if (processedMessageRepository
                .existsByHandlerAndEventId(HANDLER, eventId)) {
            return;
        }

        if ("succeeded".equals(operation.getStatus())
                || "failed".equals(operation.getStatus())) {
            return;
        }

        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        operation.setStatus("succeeded");
        operation.setResult(resultJson);
        operation.setVersion(operation.getVersion() + 1);
        operation.setUpdatedAt(now);
        operation.setFinishedAt(now);

        operationRepository.save(operation);

        NotificationEntity notification = new NotificationEntity();
        notification.setId(UUID.randomUUID().toString());
        notification.setUserId(operation.getOwnerId());
        notification.setEventId(eventId);
        notification.setType("pickup_code.issued");
        notification.setPayload(resultJson);
        notification.setCreatedAt(now);

        notificationRepository.save(notification);

        ObjectNode eventPayload = objectMapper.createObjectNode();

        eventPayload.put("notificationId", notification.getId());
        eventPayload.put("userId", notification.getUserId());
        eventPayload.put("eventId", notification.getEventId());
        eventPayload.put("type", notification.getType());

        try {
            eventPayload.set("payload", objectMapper.readTree(notification.getPayload()));
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException(
                    "Invalid notification payload",
                    e
            );
        }

        OutboxEventEntity outboxEvent = new OutboxEventEntity(
                UUID.randomUUID().toString(),
                operation.getId(),
                "notification.created",
                "notification",
                notification.getId(),
                1L,
                eventPayload.toString()
        );

        outboxEventRepository.save(outboxEvent);

        ProcessedMessageEntity processed = new ProcessedMessageEntity();
        processed.setHandler(HANDLER);
        processed.setEventId(eventId);
        processed.setProcessedAt(now);

        processedMessageRepository.save(processed);
    }
}