package com.service;

import com.api.dto.DropOffRequest;
import com.db.entity.IdempotencyRequestEntity;
import com.db.repository.IdempotencyRequestRepository;
import com.db.repository.ParcelRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;

@Service
public class DropOffRequestService {
    private static final String OPERATION = "POST:/v1/parcels/{id}/drop-off";
    private static final String LEGACY_OPERATION = OPERATION + ":legacy";

    private final ParcelRepository parcels;
    private final IdempotencyRequestRepository requests;
    private final ObjectMapper mapper;

    public DropOffRequestService(ParcelRepository parcels,
            IdempotencyRequestRepository requests, ObjectMapper mapper) {
        this.parcels = parcels;
        this.requests = requests;
        this.mapper = mapper;
    }

    // The immutable DPC request is committed with its operation before the HTTP call.
    @Transactional
    public DropOffRequest prepare(String senderId, String parcelId, String key) {
        return prepare(senderId, parcelId, key, null);
    }

    @Transactional
    public DropOffRequest prepare(
            String senderId,
            String parcelId,
            String key,
            String requestedDropId
    ) {
        String operation = key == null ? LEGACY_OPERATION : OPERATION;
        if (key == null) {
            key = parcelId;
        } else if (key.isBlank() || key.length() < 8 || key.length() > 128) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Idempotency-Key must contain 8-128 characters.");
        }
        String lockKey = senderId.length() + ":" + senderId
                + operation.length() + ":" + operation + key.length() + ":" + key;
        if (!requests.tryAdvisoryLock(lockKey)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "This idempotency key is currently being processed.");
        }
        var parcel = parcels.findByIdForUpdate(parcelId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Parcel not found."));
        if (!senderId.equals(parcel.getSenderId())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Parcel not found.");
        }
        String hash = hash(parcelId);
        var existing = requests.findBySenderIdAndOperationAndIdempotencyKey(senderId, operation, key);
        if (existing.isPresent()) {
            var saved = existing.get();
            if (!hash.equals(saved.getRequestHash())) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                        "Idempotency key was already used with a different request.");
            }
            if (!"dropped".equals(parcel.getStatus())
                    && (!"held".equals(parcel.getStatus()) || !parcel.getExpiresAt().isAfter(Instant.now()))) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Parcel must have an active reservation.");
            }
            return deserialize(saved.getResponse());
        }
        if (!"held".equals(parcel.getStatus()) || !parcel.getExpiresAt().isAfter(Instant.now())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Parcel must have an active reservation.");
        }
        var row = parcels.findParcelForDropOff(parcelId, senderId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Parcel not found."));
        String dropId = requestedDropId == null
                ? UUID.randomUUID().toString()
                : requestedDropId;
        var request = new DropOffRequest(dropId, row.getId(),
                row.getLockerId(), row.getSize());
        var record = new IdempotencyRequestEntity();
        record.setSenderId(senderId);
        record.setOperation(operation);
        record.setIdempotencyKey(key);
        record.setRequestHash(hash);
        record.setParcelId(parcelId);
        record.setStatus("COMPLETED");
        record.setResponse(serialize(request));
        record.setCreatedAt(Instant.now());
        record.setExpiresAt(null);
        requests.save(record);
        return request;
    }

    private String hash(String parcelId) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(parcelId.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private String serialize(DropOffRequest request) {
        try {
            return mapper.writeValueAsString(request);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Could not store drop-off request.", ex);
        }
    }

    private DropOffRequest deserialize(String value) {
        try {
            return mapper.readValue(value, DropOffRequest.class);
        } catch (JsonProcessingException | IllegalArgumentException ex) {
            throw new IllegalStateException("Could not read stored drop-off request.", ex);
        }
    }
}
