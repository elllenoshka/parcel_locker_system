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
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

@Service
public class PickupCodeResultService {

    private static final String HANDLER = "pickup-code-issue";

    private final O44Failpoint o44Failpoint;

    @PersistenceContext
    private EntityManager entityManager;

    private final OperationRepository operationRepository;
    private final ProcessedMessageRepository processedMessageRepository;
    private final NotificationRepository notificationRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final ObjectMapper objectMapper;
    private final JdbcTemplate jdbcTemplate;

    public PickupCodeResultService(
            OperationRepository operationRepository,
            ProcessedMessageRepository processedMessageRepository,
            NotificationRepository notificationRepository,
            OutboxEventRepository outboxEventRepository,
            ObjectMapper objectMapper,
            JdbcTemplate jdbcTemplate,
            O44Failpoint o44Failpoint
    ) {
        this.operationRepository = operationRepository;
        this.processedMessageRepository = processedMessageRepository;
        this.notificationRepository = notificationRepository;
        this.outboxEventRepository = outboxEventRepository;
        this.objectMapper = objectMapper;
        this.jdbcTemplate = jdbcTemplate;
        this.o44Failpoint = o44Failpoint;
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

        JsonNode result;

        try {
            result = objectMapper.readTree(resultJson);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException(
                    "Invalid pickup result JSON", e
            );
        }

        if (!"pickup_code.issue".equals(operation.getOperationType())
                || !"pickup_code.issue".equals(
                result.path("operationType").asText())
                || !operation.getParcelId().equals(
                result.path("parcelId").asText())
                || !operationId.equals(
                result.path("operationId").asText())) {
            throw new IllegalArgumentException(
                    "Pickup result does not match operation"
            );
        }

        String status = result.path("status").asText();
        String notificationType;

        if ("succeeded".equals(status)) {

            if (result.path("pickupCode").asText("").isBlank()) {
                throw new IllegalArgumentException(
                        "Pickup result has no pickupCode"
                );
            }

            operation.setStatus("succeeded");
            operation.setResult(resultJson);
            operation.setErrorCode(null);
            operation.setErrorMessage(null);

            notificationType = "pickup_code.issued";

        } else if ("failed".equals(status)) {

            String errorCode = result.path("error")
                    .path("code").asText(null);

            String errorMessage = result.path("error")
                    .path("message").asText(null);

            if (errorCode == null || errorCode.isBlank()
                    || errorMessage == null || errorMessage.isBlank()) {
                throw new IllegalArgumentException(
                        "Pickup result has invalid error"
                );
            }

            operation.setStatus("failed");
            operation.setResult(null);
            operation.setErrorCode(errorCode);
            operation.setErrorMessage(errorMessage);

            notificationType = "pickup_code.issue_failed";

        } else {
            throw new IllegalArgumentException(
                    "Unexpected pickup result status: " + status
            );
        }

        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        operation.setVersion(operation.getVersion() + 1);
        operation.setUpdatedAt(now);
        operation.setFinishedAt(now);

        operationRepository.save(operation);

        NotificationEntity notification = new NotificationEntity();
        notification.setId(UUID.randomUUID().toString());
        notification.setUserId(operation.getOwnerId());
        notification.setPosition(nextNotificationPosition(operation.getOwnerId()));
        notification.setEventId(eventId);
        notification.setType(notificationType);
        notification.setPayload(resultJson);
        notification.setCreatedAt(now);

        notificationRepository.save(notification);

        ObjectNode eventPayload = objectMapper.createObjectNode();

        eventPayload.put("notificationId", notification.getId());
        eventPayload.put("position", Long.toString(notification.getPosition()));
        eventPayload.put("userId", notification.getUserId());
        eventPayload.put("eventId", notification.getEventId());
        eventPayload.put("type", notification.getType());
        eventPayload.set("payload", result);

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
        entityManager.flush();

        o44Failpoint.afterExternalBeforeCommit(operationId);
    }

    private long nextNotificationPosition(String userId) {
        Long position = jdbcTemplate.queryForObject("""
                INSERT INTO notification_position_counter (user_id, last_position)
                VALUES (?, 1)
                ON CONFLICT (user_id) DO UPDATE
                SET last_position = notification_position_counter.last_position + 1
                RETURNING last_position
                """, Long.class, userId);
        if (position == null) {
            throw new IllegalStateException("Could not allocate notification position");
        }
        return position;
    }
}
