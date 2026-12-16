package com.service;


import com.db.entity.OperationEntity;
import com.db.entity.OutboxEventEntity;
import com.db.repository.OperationRepository;
import com.db.repository.OutboxEventRepository;
import com.db.repository.ParcelRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.UUID;

@Service
public class OperationService {

    private static final String OPERATION_TYPE = "pickup_code.issue";

    private final OperationRepository operationRepository;
    private final ParcelRepository parcelRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final ObjectMapper objectMapper;

    @PersistenceContext
    private EntityManager entityManager;

    public OperationService(
            OperationRepository operationRepository,
            ParcelRepository parcelRepository,
            OutboxEventRepository outboxEventRepository,
            ObjectMapper objectMapper
    ) {
        this.operationRepository = operationRepository;
        this.parcelRepository = parcelRepository;
        this.outboxEventRepository = outboxEventRepository;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public OperationEntity createPickupCodeOperation(
            String userId,
            String parcelId,
            String idempotencyKey
    ) {
        if (idempotencyKey == null
                || idempotencyKey.length() < 8
                || idempotencyKey.length() > 128) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Idempotency-Key must contain 8-128 characters"
            );
        }

        String lockKey = userId + ":" + OPERATION_TYPE + ":" + idempotencyKey;

        entityManager.createNativeQuery("""
                SELECT pg_advisory_xact_lock(hashtextextended(:lockKey, 0))
                """)
                .setParameter("lockKey", lockKey)
                .getSingleResult();

        String requestHash = calculateHash(
                OPERATION_TYPE + ":" + parcelId
        );

        var existing = operationRepository
                .findByOwnerIdAndOperationTypeAndIdempotencyKey(
                        userId,
                        OPERATION_TYPE,
                        idempotencyKey
                );

        if (existing.isPresent()) {
            OperationEntity operation = existing.get();

            if (!operation.getRequestHash().equals(requestHash)) {
                throw new ResponseStatusException(
                        HttpStatus.UNPROCESSABLE_ENTITY,
                        "Idempotency-Key was already used with another request"
                );
            }

            return operation;
        }

        if (!parcelRepository.isRecipientOfDroppedParcel(parcelId, userId)) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    "Parcel not found"
            );
        }

        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        OperationEntity operation = new OperationEntity();
        operation.setId(UUID.randomUUID().toString());
        operation.setOwnerId(userId);
        operation.setOperationType(OPERATION_TYPE);
        operation.setParcelId(parcelId);
        operation.setIdempotencyKey(idempotencyKey);
        operation.setRequestHash(requestHash);
        operation.setStatus("pending");
        operation.setVersion(1L);
        operation.setCreatedAt(now);
        operation.setUpdatedAt(now);

        OperationEntity result = operationRepository.save(operation);
        try {
            String payload = objectMapper.writeValueAsString(
                    java.util.Map.of(
                            "operationId", operation.getId(),
                            "parcelId", parcelId,
                            "operationType", OPERATION_TYPE
                    )
            );

            OutboxEventEntity event = new OutboxEventEntity(
                    java.util.UUID.randomUUID().toString(),
                    operation.getId(),
                    "pickup_code.issue.requested",
                    "operation",
                    operation.getId(),
                    operation.getVersion(),
                    payload
            );

            outboxEventRepository.save(event);

        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to create outbox event", e);
        }
        return result;
    }

    @Transactional(readOnly = true)
    public OperationEntity getOperation(String operationId, String userId) {
        return operationRepository.findByIdAndOwnerId(operationId, userId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Operation not found"
                ));
    }

    private String calculateHash(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(
                    value.getBytes(StandardCharsets.UTF_8)
            );
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }
}
