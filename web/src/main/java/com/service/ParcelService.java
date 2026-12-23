
package com.service;

import com.api.dto.*;
import com.db.entity.CellEntity;
import com.db.entity.ParcelEntity;
import com.db.projection.ParcelListRow;
import com.db.repository.CellRepository;
import com.db.repository.IdempotencyRequestRepository;
import com.db.repository.ParcelRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.client.RestClientException;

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
    private final DropOffRequestService dropOffRequestService;
    private final CellRepository cellRepository;
    private final IdempotencyRequestRepository idempotencyRequestRepository;

    public ParcelService(
            ParcelRepository parcelRepository,
            ParcelCursorCodec parcelCursorCodec,
            ParcelCreationService parcelCreationService,
            DropOffClient dropOffClient,
            DropOffRequestService dropOffRequestService,
            CellRepository cellRepository,
            IdempotencyRequestRepository idempotencyRequestRepository
    ) {
        this.parcelRepository = parcelRepository;
        this.parcelCursorCodec = parcelCursorCodec;
        this.parcelCreationService = parcelCreationService;
        this.dropOffClient = dropOffClient;
        this.dropOffRequestService = dropOffRequestService;
        this.cellRepository = cellRepository;
        this.idempotencyRequestRepository = idempotencyRequestRepository;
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

    public void dropOffParcel(String senderId, String parcelId, String idempotencyKey) {
        submitDropOffOperation(senderId, parcelId, idempotencyKey, null);
    }

    public void submitDropOffOperation(
            String senderId,
            String parcelId,
            String idempotencyKey,
            String operationId
    ) {
        DropOffRequest request = dropOffRequestService.prepare(
                senderId, parcelId, idempotencyKey, operationId
        );
        DropOffResult result;
        try {
            result = dropOffClient.submit(request);
        } catch (RestClientException ex) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "DPC response unavailable. Retry with the same Idempotency-Key.", ex);
        }

        if (result == null
                || !request.dropId().equals(result.dropId())
                || !request.parcelId().equals(result.parcelId())
                || !request.lockerId().equals(result.lockerId())
                || !request.size().equals(result.size())) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "DPC returned an invalid or empty drop-off response."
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


    @Transactional
    public ParcelWithVersion cancelParcel(String senderId, String parcelId) {
        ParcelEntity parcel = parcelRepository.findByIdForUpdate(parcelId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Parcel not found."
                ));

        if (!parcel.getSenderId().equals(senderId)) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    "Parcel not found."
            );
        }

        if (idempotencyRequestRepository.existsDropOffRequestForParcel(parcelId)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Parcel drop-off has already been initiated and cannot be cancelled."
            );
        }

        if (!"held".equals(parcel.getStatus())) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Only held parcels can be cancelled."
            );
        }

        CellEntity cell = cellRepository.findByIdForUpdate(parcel.getCellId())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Reserved cell not found."
                ));

        if (!"reserved".equals(cell.getStatus())) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Parcel cell is not reserved."
            );
        }

        parcel.setStatus("cancelled");
        parcel.setVersion(parcel.getVersion() + 1);

        cell.setStatus("free");
        cell.setVersion(cell.getVersion() + 1);

        ParcelItemResponse response = new ParcelItemResponse(
                parcel.getId(),
                cell.getLockerId(),
                cell.getId(),
                parcel.getRecipientPhone(),
                parcel.getWeightG(),
                parcel.getSize(),
                parcel.getStatus(),
                parcel.getCreatedAt(),
                parcel.getExpiresAt()
        );

        return new ParcelWithVersion(response, parcel.getVersion());
    }
}
