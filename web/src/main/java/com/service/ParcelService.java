package com.service;

import com.api.dto.CreateParcelRequest;
import com.api.dto.CreateParcelResponse;
import com.db.entity.CellEntity;
import com.db.entity.IdempotencyRequestEntity;
import com.db.entity.ParcelEntity;
import com.db.repository.*;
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
import java.util.UUID;

@Service
public class ParcelService {

    private final CellRepository cellRepository;
    private final LockerRepository lockerRepository;
    private final ParcelRepository parcelRepository;
    private final IdempotencyRequestRepository idempotencyRequestRepository;
    private final AppUserRepository appUserRepository;

    public ParcelService(CellRepository cellRepository,
                         LockerRepository lockerRepository,
                         ParcelRepository parcelRepository,
                         IdempotencyRequestRepository idempotencyRequestRepository,
                         AppUserRepository appUserRepository) {
        this.cellRepository = cellRepository;
        this.lockerRepository = lockerRepository;
        this.parcelRepository = parcelRepository;
        this.idempotencyRequestRepository = idempotencyRequestRepository;
        this.appUserRepository = appUserRepository;
    }


    @Transactional
    public CreateParcelResponse createParcel(
            String senderId,
            String idempotencyKey,
            CreateParcelRequest request
    ) {

        if (!appUserRepository.existsUserById(senderId)) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    "Sender not found"
            );
        }

        if (!lockerRepository.existsById(request.lockerId())) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    "The specified locker was not found."
            );
        }

        String requestHash = calculateRequestHash(request);

        int inserted = idempotencyRequestRepository.insertIfAbsent(
                senderId,
                idempotencyKey,
                requestHash
        );

        if (inserted == 0) {
            IdempotencyRequestEntity existing =
                    idempotencyRequestRepository
                            .findBySenderIdAndIdempotencyKey(senderId, idempotencyKey)
                            .orElseThrow(() -> new IllegalStateException(
                                    "Idempotency record was not found"
                            ));

            if (!existing.getRequestHash().equals(requestHash)) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Idempotency-Key was used with a different request"
                );
            }

            if (existing.getParcelId() == null) {
                throw new IllegalStateException(
                        "Idempotency record has no associated parcel"
                );
            }

            ParcelEntity existingParcel = parcelRepository.findById(existing.getParcelId())
                    .orElseThrow(() -> new IllegalStateException(
                            "Parcel associated with idempotency key was not found"
                    ));

            return new CreateParcelResponse(
                    existingParcel.getId(),
                    existingParcel.getCellId(),
                    existingParcel.getStatus(),
                    existingParcel.getCreatedAt(),
                    existingParcel.getExpiresAt()
            );
        }

        CellEntity cell = cellRepository.findAvailableCellForUpdate(
                request.lockerId(),
                request.size()
        ).orElseThrow(() -> new ResponseStatusException(
                HttpStatus.CONFLICT,
                "No suitable free cell is available in this locker."
        ));

        cell.setStatus("reserved");
        cell.setVersion(cell.getVersion() + 1);

        cellRepository.save(cell);

        Instant createdAt = Instant.now();
        Instant expiresAt = createdAt.plus(24, ChronoUnit.HOURS);

        String parcelId = UUID.randomUUID().toString();

        ParcelEntity parcel = new ParcelEntity();

        parcel.setId(parcelId);
        parcel.setSenderId(senderId);
        parcel.setRecipientPhone(request.recipientPhone());
        parcel.setWeightG(request.weight());
        parcel.setSize(request.size());
        parcel.setCellId(cell.getId());
        parcel.setStatus("held");
        parcel.setVersion(1L);
        parcel.setCreatedAt(createdAt);
        parcel.setExpiresAt(expiresAt);

        parcelRepository.save(parcel);

        IdempotencyRequestEntity idempotencyRequest =
                idempotencyRequestRepository
                        .findBySenderIdAndIdempotencyKey(senderId, idempotencyKey)
                        .orElseThrow(() -> new IllegalStateException(
                                "Idempotency record was not found"
                        ));

        idempotencyRequest.setParcelId(parcelId);

        idempotencyRequestRepository.save(idempotencyRequest);

        return new CreateParcelResponse(
                parcelId,
                cell.getId(),
                "held",
                createdAt,
                expiresAt
        );
    }

    private String calculateRequestHash(CreateParcelRequest request) {
        String canonicalRequest = String.join("|",
                request.lockerId(),
                request.size(),
                String.valueOf(request.weight()),
                request.recipientPhone() == null ? "" : request.recipientPhone()
        );

        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");

            byte[] hash = digest.digest(
                    canonicalRequest.getBytes(StandardCharsets.UTF_8)
            );

            return HexFormat.of().formatHex(hash);

        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 algorithm is unavailable", e);
        }
    }

}