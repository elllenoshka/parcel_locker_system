package com.service;

import com.api.dto.CreateParcelRequest;
import com.api.dto.CreateParcelResponse;
import com.db.entity.CellEntity;
import com.db.entity.IdempotencyRequestEntity;
import com.db.entity.ParcelEntity;
import com.db.repository.CellRepository;
import com.db.repository.IdempotencyRequestRepository;
import com.db.repository.ParcelRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

@Service
public class ParcelCreationService {
    private final CellRepository cellRepository;
    private final ParcelRepository parcelRepository;
    private final IdempotencyRequestRepository idempotencyRequestRepository;

    public ParcelCreationService(CellRepository cellRepository,
                                 ParcelRepository parcelRepository,
                                 IdempotencyRequestRepository idempotencyRequestRepository) {
        this.cellRepository = cellRepository;
        this.parcelRepository = parcelRepository;
        this.idempotencyRequestRepository = idempotencyRequestRepository;
    }

    @Transactional
    public CreateParcelResponse create(
            String senderId,
            CreateParcelRequest request,
            IdempotencyRequestEntity idempotencyRequest
    ) {
        try {
            Thread.sleep(3000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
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

        idempotencyRequest.setParcelId(parcelId);
        idempotencyRequest.setStatus("COMPLETED");
        idempotencyRequestRepository.save(idempotencyRequest);

        return new CreateParcelResponse(
                parcelId,
                cell.getId(),
                "held",
                createdAt,
                expiresAt
        );
    }
}
