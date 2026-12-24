package com.service;

import com.api.dto.ParcelItemResponse;
import com.api.dto.ParcelWithVersion;
import com.db.entity.CellEntity;
import com.db.entity.IdempotencyRequestEntity;
import com.db.entity.ParcelEntity;
import com.db.entity.ParcelRedirectHistoryEntity;
import com.db.repository.*;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;


@Service
public class ParcelRedirectService {
    private static final String OPERATION = "POST:/v1/parcels/{id}/redirect";

    private final ParcelRepository parcels;
    private final CellRepository cells;
    private final LockerRepository lockers;
    private final IdempotencyRequestRepository requests;
    private final ObjectMapper mapper;
    private final ParcelRedirectHistoryRepository redirectHistory;
    private final boolean redirectionEnabled;
    private final AppUserRepository appUserRepository;

    public ParcelRedirectService(ParcelRepository parcels, CellRepository cells,
            LockerRepository lockers, IdempotencyRequestRepository requests,
            ObjectMapper mapper,
            ParcelRedirectHistoryRepository redirectHistory,
                                 AppUserRepository appUserRepository,
            @Value("${app.features.parcel-redirection.enabled:false}") boolean redirectionEnabled) {
        this.parcels = parcels;
        this.cells = cells;
        this.lockers = lockers;
        this.requests = requests;
        this.mapper = mapper;
        this.redirectHistory = redirectHistory;
        this.redirectionEnabled = redirectionEnabled;
        this.appUserRepository = appUserRepository;
    }

    @Transactional
    public ParcelWithVersion redirect(String userId, String parcelId,
                                      String targetLockerId, String idempotencyKey, long expectedVersion){
        if (targetLockerId == null || targetLockerId.isBlank()
                || idempotencyKey == null || idempotencyKey.length() < 8
                || idempotencyKey.length() > 128) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Target locker and a valid idempotency key are required.");
        }
        String lockKey = userId.length() + ":" + userId
                + OPERATION.length() + ":" + OPERATION
                + idempotencyKey.length() + ":" + idempotencyKey;
        if (!requests.tryAdvisoryLock(lockKey)) {
            throw new RedirectConflictException("IDEMPOTENCY_IN_PROGRESS",
                    "This idempotency key is currently being processed.");
        }

        ParcelEntity parcel = parcels.findByIdForUpdate(parcelId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Parcel not found."
                ));

        boolean isStaff = appUserRepository.findStaffByUserId(userId);
        if (!isStaff && !userId.equals(parcel.getSenderId())) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    "Parcel not found."
            );
        }

        String hash = requestHash(parcelId, targetLockerId);
        Instant now = Instant.now();
        IdempotencyRequestEntity existing = requests
                .findBySenderIdAndOperationAndIdempotencyKey(userId, OPERATION, idempotencyKey)
                .orElse(null);
        if (existing != null && (existing.getExpiresAt() == null
                || existing.getExpiresAt().isAfter(now))) {
            if (!hash.equals(existing.getRequestHash())) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                        "Idempotency key was already used with a different request.");
            }
            if ("COMPLETED".equals(existing.getStatus())) {
                return deserialize(existing.getResponse());
            }
            throw new RedirectConflictException("IDEMPOTENCY_IN_PROGRESS",
                    "This idempotency key is currently being processed.");
        }
        if (existing != null) {
            requests.delete(existing);
            requests.flush();
        }

        // Preserve idempotent replay of an already committed redirect while
        // preventing any new redirect when the rollout flag is disabled.
        if (!redirectionEnabled) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Parcel redirection is temporarily disabled.");
        }

        if (parcel.getVersion() != expectedVersion) {
            throw new ResponseStatusException(HttpStatus.PRECONDITION_FAILED,
                    "Parcel version is outdated.");
        }
        if (!"held".equals(parcel.getStatus()) || !parcel.getExpiresAt().isAfter(now)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Parcel must have an active reservation.");
        }
        if (!lockers.existsById(targetLockerId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Locker not found.");
        }
        CellEntity source = cells.findByIdForUpdate(parcel.getCellId()).orElseThrow(() ->
                new IllegalStateException("Reserved cell not found."));
        if (!"reserved".equals(source.getStatus())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Cell is not reserved.");
        }
        if (targetLockerId.equals(source.getLockerId())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Target locker is already the current locker.");
        }
        CellEntity target = cells.findAvailableCellForUpdate(targetLockerId, parcel.getSize())
                .orElseThrow(() -> new RedirectConflictException("NO_AVAILABLE_CELL",
                        "No suitable free cell is available in this locker."));

        source.setStatus("free");
        source.setVersion(source.getVersion() + 1);
        target.setStatus("reserved");
        target.setVersion(target.getVersion() + 1);
        parcel.setCellId(target.getId());
        parcel.setVersion(parcel.getVersion() + 1);
        cells.save(source);
        cells.save(target);
        parcels.save(parcel);

        redirectHistory.save(new ParcelRedirectHistoryEntity(
                java.util.UUID.randomUUID().toString(),
                parcelId,
                userId,
                source.getId(),
                target.getId(),
                idempotencyKey,
                expectedVersion,
                parcel.getVersion(),
                Instant.now()
        ));

        ParcelWithVersion result = new ParcelWithVersion(new ParcelItemResponse(
                parcel.getId(), target.getLockerId(), target.getId(), parcel.getRecipientPhone(),
                parcel.getWeightG(), parcel.getSize(), parcel.getStatus(), parcel.getCreatedAt(),
                parcel.getExpiresAt()), parcel.getVersion());
        IdempotencyRequestEntity request = new IdempotencyRequestEntity();
        request.setSenderId(userId);
        request.setOperation(OPERATION);
        request.setIdempotencyKey(idempotencyKey);
        request.setRequestHash(hash);
        request.setParcelId(parcelId);
        request.setStatus("COMPLETED");
        request.setResponse(serialize(result));
        request.setCreatedAt(now);
        request.setExpiresAt(now.plus(24, ChronoUnit.HOURS));
        requests.save(request);
        return result;
    }

    private String requestHash(String parcelId, String targetLockerId) {
        String canonical = parcelId.length() + ":" + parcelId + targetLockerId.length() + ":" + targetLockerId;
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private String serialize(ParcelWithVersion value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Could not store redirect response.", ex);
        }
    }

    private ParcelWithVersion deserialize(String value) {
        try {
            return mapper.readValue(value, ParcelWithVersion.class);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Could not read redirect response.", ex);
        }
    }
}
