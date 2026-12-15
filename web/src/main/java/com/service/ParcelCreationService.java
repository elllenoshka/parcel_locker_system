package com.service;

import com.api.dto.CreateParcelRequest;
import com.api.dto.CreateParcelResponse;
import com.db.entity.CellEntity;
import com.db.entity.IdempotencyRequestEntity;
import com.db.entity.ParcelEntity;
import com.db.repository.*;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

@Service
public class ParcelCreationService {

    private static final String OPERATION = "POST:/v1/parcels";
    private static final long IDEMPOTENCY_TTL_HOURS = 24;

    private final CellRepository cellRepository;
    private final ParcelRepository parcelRepository;
    private final IdempotencyRequestRepository idempotencyRequestRepository;
    private final AppUserRepository appUserRepository;
    private final LockerRepository lockerRepository;
    private final ObjectMapper objectMapper;

    public ParcelCreationService(
            CellRepository cellRepository,
            ParcelRepository parcelRepository,
            IdempotencyRequestRepository idempotencyRequestRepository,
            AppUserRepository appUserRepository,
            LockerRepository lockerRepository,
            ObjectMapper objectMapper
    ) {
        this.cellRepository = cellRepository;
        this.parcelRepository = parcelRepository;
        this.idempotencyRequestRepository = idempotencyRequestRepository;
        this.appUserRepository = appUserRepository;
        this.lockerRepository = lockerRepository;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public CreateParcelResponse createIdempotently(
            String senderId,
            String idempotencyKey,
            String requestHash,
            CreateParcelRequest request
    ) {
        if (!appUserRepository.existsByIdAndRole(senderId, "user")) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND, "Sender not found"
            );
        }

        if (!lockerRepository.existsById(request.lockerId())) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    "The specified locker was not found."
            );
        }

        String lockKey = senderId.length() + ":" + senderId
                + OPERATION.length() + ":" + OPERATION
                + idempotencyKey.length() + ":" + idempotencyKey;

        if (!idempotencyRequestRepository.tryAdvisoryLock(lockKey)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "This idempotency key is currently being processed."
            );
        }

        Instant now = Instant.now();

        IdempotencyRequestEntity existing =
                idempotencyRequestRepository
                        .findBySenderIdAndOperationAndIdempotencyKey(
                                senderId, OPERATION, idempotencyKey
                        )
                        .orElse(null);

        if (existing != null && existing.getExpiresAt().isAfter(now)) {

            if (!existing.getRequestHash().equals(requestHash)) {
                throw new ResponseStatusException(
                        HttpStatus.UNPROCESSABLE_ENTITY,
                        "Idempotency key was already used with a different request."
                );
            }

            if ("COMPLETED".equals(existing.getStatus())) {
                return deserializeResponse(existing.getResponse());
            }

            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "This idempotency key is already being processed."
            );
        }

        if (existing != null) {
            idempotencyRequestRepository.delete(existing);
            idempotencyRequestRepository.flush();
        }

        IdempotencyRequestEntity idempotencyRequest =
                new IdempotencyRequestEntity();

        idempotencyRequest.setSenderId(senderId);
        idempotencyRequest.setOperation(OPERATION);
        idempotencyRequest.setIdempotencyKey(idempotencyKey);
        idempotencyRequest.setRequestHash(requestHash);
        idempotencyRequest.setStatus("IN_PROGRESS");
        idempotencyRequest.setCreatedAt(now);
        idempotencyRequest.setExpiresAt(
                now.plus(IDEMPOTENCY_TTL_HOURS, ChronoUnit.HOURS)
        );

        idempotencyRequestRepository.save(idempotencyRequest);

        String senderPhone = appUserRepository.findPhoneByUserId(senderId)
                .orElse(null);

        if (request.recipientPhone() != null
                && request.recipientPhone().equals(senderPhone)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Sender phone and recipient phone must be different."
            );
        }

        CellEntity cell = cellRepository
                .findAvailableCellForUpdate(
                        request.lockerId(),
                        request.size()
                )
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "No suitable free cell is available in this locker."
                ));

        cell.setStatus("reserved");
        cell.setVersion(cell.getVersion() + 1);
        cellRepository.save(cell);

        Instant createdAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
        Instant expiresAt = createdAt.plus(24, ChronoUnit.HOURS);

        String parcelId = UUID.randomUUID().toString();

        ParcelEntity parcel = new ParcelEntity(
                parcelId,
                senderId,
                request.recipientPhone(),
                request.weight(),
                request.size(),
                cell.getId(),
                "held",
                1L,
                createdAt,
                expiresAt
        );

        parcelRepository.save(parcel);

        CreateParcelResponse response = new CreateParcelResponse(
                parcelId,
                cell.getId(),
                "held",
                createdAt,
                expiresAt
        );

        idempotencyRequest.setParcelId(parcelId);
        idempotencyRequest.setStatus("COMPLETED");
        idempotencyRequest.setResponse(serializeResponse(response));
        idempotencyRequest.setExpiresAt(
                Instant.now().plus(IDEMPOTENCY_TTL_HOURS, ChronoUnit.HOURS)
        );

        idempotencyRequestRepository.save(idempotencyRequest);

        return response;
    }

    private String serializeResponse(CreateParcelResponse response) {
        try {
            return objectMapper.writeValueAsString(response);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(
                    "Could not serialize idempotency response.", e
            );
        }
    }

    private CreateParcelResponse deserializeResponse(String response) {
        try {
            return objectMapper.readValue(
                    response,
                    CreateParcelResponse.class
            );
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(
                    "Could not deserialize idempotency response.", e
            );
        }
    }
}
