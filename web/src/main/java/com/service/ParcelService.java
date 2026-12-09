package com.service;

import com.api.dto.CreateParcelRequest;
import com.api.dto.CreateParcelResponse;
import com.api.dto.ParcelItemResponse;
import com.api.dto.ParcelPageResponse;
import com.db.entity.CellEntity;
import com.db.entity.IdempotencyRequestEntity;
import com.db.entity.ParcelEntity;
import com.db.projection.ParcelListRow;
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
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

@Service
public class ParcelService {

    private final LockerRepository lockerRepository;
    private final ParcelRepository parcelRepository;
    private final AppUserRepository appUserRepository;
    private final ParcelCursorCodec parcelCursorCodec;
    private final IdempotencyService idempotencyService;
    private final ParcelCreationService parcelCreationService;

    public ParcelService(LockerRepository lockerRepository,
                         ParcelRepository parcelRepository,
                         AppUserRepository appUserRepository,
                         ParcelCursorCodec parcelCursorCodec,
                         IdempotencyService idempotencyService,
                         ParcelCreationService parcelCreationService) {
        this.lockerRepository = lockerRepository;
        this.parcelRepository = parcelRepository;
        this.appUserRepository = appUserRepository;
        this.parcelCursorCodec = parcelCursorCodec;
        this.idempotencyService = idempotencyService;
        this.parcelCreationService = parcelCreationService;
    }


    public CreateParcelResponse createParcel(
            String senderId,
            String idempotencyKey,
            CreateParcelRequest request
    ) {

        if (!appUserRepository.existsByIdAndRole(senderId, "user")) {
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

        IdempotencyService.RegistrationResult registration =
                idempotencyService.registerOrGet(
                        senderId,
                        idempotencyKey,
                        requestHash
                );

        IdempotencyRequestEntity existing = registration.entity();

        if (!registration.created()) {

            if ("IN_PROGRESS".equals(existing.getStatus())) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "A request with this Idempotency-Key is still processing."
                );
            }

            if ("COMPLETED".equals(existing.getStatus())) {

                ParcelEntity existingParcel = parcelRepository
                        .findById(existing.getParcelId())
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

            if ("FAILED".equals(existing.getStatus())) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "The previous request failed. Use a new Idempotency-Key."
                );
            }
        }

        try {
            return parcelCreationService.create(
                    senderId,
                    request,
                    existing
            );
        } catch (RuntimeException e) {
            idempotencyService.markFailed(senderId, idempotencyKey);
            throw e;
        }
    }

    public ParcelPageResponse listParcels(
            String senderId,
            int limit,
            String cursor
    ) {
        if (limit < 1 || limit > 50) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "The limit must be between 1 and 50."
            );
        }

        List<ParcelListRow> rows;

        if (cursor == null) {
            rows = parcelRepository.findFirstPage(senderId, limit + 1);
        } else {
            ParcelCursor decodedCursor = parcelCursorCodec.decode(cursor);

            rows = parcelRepository.findNextPage(
                    senderId,
                    decodedCursor.createdAt(),
                    decodedCursor.id(),
                    limit + 1
            );
        }

        boolean hasNext = rows.size() > limit;

        if (hasNext) {
            rows = new ArrayList<>(rows.subList(0, limit));
        }

        List<ParcelItemResponse> items = rows.stream()
                .map(row -> new ParcelItemResponse(
                        row.getId(),
                        row.getLockerId(),
                        row.getCellId(),
                        row.getRecipientPhone(),
                        row.getWeightG(),
                        row.getSize(),
                        row.getStatus(),
                        row.getCreatedAt(),
                        row.getExpiresAt()
                ))
                .toList();

        String nextCursor = null;

        if (hasNext) {
            ParcelListRow lastRow = rows.getLast();

            nextCursor = parcelCursorCodec.encode(
                    new ParcelCursor(
                            lastRow.getCreatedAt(),
                            lastRow.getId()
                    )
            );
        }

        return new ParcelPageResponse(items, nextCursor);
    }

    @Transactional(readOnly = true)
    public ParcelItemResponse getParcelById(String senderId, String parcelId) {

        ParcelListRow row = parcelRepository
                .findParcelByIdAndSenderId(parcelId, senderId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Parcel not found."
                ));

        return new ParcelItemResponse(
                row.getId(),
                row.getLockerId(),
                row.getCellId(),
                row.getRecipientPhone(),
                row.getWeightG(),
                row.getSize(),
                row.getStatus(),
                row.getCreatedAt(),
                row.getExpiresAt()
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