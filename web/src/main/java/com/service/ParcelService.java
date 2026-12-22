
package com.service;

import com.api.dto.*;
import com.db.entity.ParcelEntity;
import com.db.projection.ParcelListRow;
import com.db.repository.ParcelRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.*;

@Service
public class ParcelService {

    private final ParcelRepository parcelRepository;
    private final ParcelCursorCodec parcelCursorCodec;
    private final ParcelCreationService parcelCreationService;
    private final DropOffClient dropOffClient;

    public ParcelService(
            ParcelRepository parcelRepository,
            ParcelCursorCodec parcelCursorCodec,
            ParcelCreationService parcelCreationService,
            DropOffClient dropOffClient
    ) {
        this.parcelRepository = parcelRepository;
        this.parcelCursorCodec = parcelCursorCodec;
        this.parcelCreationService = parcelCreationService;
        this.dropOffClient = dropOffClient;
    }

    public CreateParcelResponse createParcel(
            String senderId,
            String idempotencyKey,
            CreateParcelRequest request
    ) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Idempotency-Key header is required."
            );
        }

        String requestHash = calculateRequestHash(request);

        return parcelCreationService.createIdempotently(
                senderId,
                idempotencyKey,
                requestHash,
                request
        );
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
    public ParcelItemResponse getParcelById(
            String senderId,
            String parcelId
    ) {
        ParcelListRow row = parcelRepository
                .findParcelByIdAndUserId(parcelId, senderId)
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


    public ParcelWithVersion getParcelWithVersion(
            String senderId,
            String parcelId
    ) {
        ParcelListRow row = parcelRepository
                .findParcelByIdAndUserId(parcelId, senderId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Parcel not found."
                ));

        ParcelItemResponse response = new ParcelItemResponse(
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

        return new ParcelWithVersion(response, row.getVersion());
    }

    @Transactional
    public Long updateRecipientPhone(
            String senderId,
            String parcelId,
            String recipientPhone,
            Long expectedVersion
    ) {
        Map<String, Object> result =
                parcelRepository.updateRecipientPhoneIfVersionMatches(
                        parcelId,
                        senderId,
                        recipientPhone,
                        expectedVersion
                );

        String status = (String) result.get("result");

        if ("NOT_FOUND".equals(status)) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    "Parcel not found."
            );
        }

        if ("STALE".equals(status)) {
            throw new ResponseStatusException(
                    HttpStatus.PRECONDITION_FAILED,
                    "Parcel version is outdated."
            );
        }

        if (!"UPDATED".equals(status)) {
            throw new IllegalStateException(
                    "Unexpected parcel update result."
            );
        }

        return ((Number) result.get("version")).longValue();
    }

    @Transactional(readOnly = true)
    public void dropOffParcel(String senderId, String parcelId) {

        ParcelListRow parcel = parcelRepository
                .findParcelForDropOff(parcelId, senderId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Parcel not found."
                ));

        if (!"held".equals(parcel.getStatus())) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Parcel must be in held status."
            );
        }

        if (!parcel.getExpiresAt().isAfter(Instant.now())) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Parcel reservation has expired."
            );
        }

        String dropId = UUID.randomUUID().toString();

        DropOffRequest request = new DropOffRequest(
                dropId,
                parcel.getId(),
                parcel.getLockerId(),
                parcel.getSize()
        );

        DropOffResult result = dropOffClient.submit(request);

        if (result == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "DPC returned an empty response."
            );
        }
    }

    private String calculateRequestHash(CreateParcelRequest request) {
        String canonicalRequest = String.join(
                "|",
                request.lockerId(),
                request.size(),
                String.valueOf(request.weight()),
                request.recipientPhone() == null
                        ? ""
                        : request.recipientPhone()
        );

        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");

            byte[] hash = digest.digest(
                    canonicalRequest.getBytes(StandardCharsets.UTF_8)
            );

            return HexFormat.of().formatHex(hash);

        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(
                    "SHA-256 algorithm is unavailable", e
            );
        }
    }
}
