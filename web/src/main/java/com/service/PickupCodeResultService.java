package com.service;

import com.db.entity.OperationEntity;
import com.db.entity.ProcessedMessageEntity;
import com.db.repository.OperationRepository;
import com.db.repository.ProcessedMessageRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;

@Service
public class PickupCodeResultService {

    private static final String HANDLER = "pickup-code-issue";

    @PersistenceContext
    private EntityManager entityManager;

    private final OperationRepository operationRepository;
    private final ProcessedMessageRepository processedMessageRepository;
    private final ObjectMapper objectMapper;
    private final NotificationCreationService notificationCreationService;

    public PickupCodeResultService(
            OperationRepository operationRepository,
            ProcessedMessageRepository processedMessageRepository,
            ObjectMapper objectMapper,
            NotificationCreationService notificationCreationService
    ) {
        this.operationRepository = operationRepository;
        this.processedMessageRepository = processedMessageRepository;
        this.objectMapper = objectMapper;
        this.notificationCreationService = notificationCreationService;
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

        notificationCreationService.create(
                operation.getOwnerId(),
                eventId,
                notificationType,
                operation.getId(),
                result
        );

        ProcessedMessageEntity processed = new ProcessedMessageEntity();
        processed.setHandler(HANDLER);
        processed.setEventId(eventId);
        processed.setProcessedAt(now);

        processedMessageRepository.save(processed);

        entityManager.flush();
    }
}
