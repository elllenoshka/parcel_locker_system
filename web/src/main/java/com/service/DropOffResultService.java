package com.service;

import com.db.entity.ParcelEntity;
import com.db.entity.CellEntity;
import com.db.repository.ParcelRepository;
import com.db.repository.CellRepository;
import com.db.repository.ProcessedMessageRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;

@Service
public class DropOffResultService {

    private static final String HANDLER = "drop-off-result";

    private final ParcelRepository parcelRepository;
    private final CellRepository cellRepository;
    private final ProcessedMessageRepository processedMessageRepository;

    public DropOffResultService(
            ParcelRepository parcelRepository,
            CellRepository cellRepository,
            ProcessedMessageRepository processedMessageRepository
    ) {
        this.parcelRepository = parcelRepository;
        this.cellRepository = cellRepository;
        this.processedMessageRepository = processedMessageRepository;
    }

    @Transactional
    public void process(
            String eventId,
            String dropId,
            String parcelId,
            String lockerId,
            String cellSize
    ) {
        if (isBlank(eventId)
                || isBlank(dropId)
                || isBlank(parcelId)
                || isBlank(lockerId)
                || isBlank(cellSize)) {
            throw new IllegalArgumentException(
                    "Drop-off completion event has missing required fields"
            );
        }

        int inserted = processedMessageRepository.markProcessed(
                HANDLER,
                eventId,
                OffsetDateTime.now(ZoneOffset.UTC)
        );

        if (inserted == 0) {
            return;
        }

        ParcelEntity parcel = parcelRepository
                .findByIdForUpdate(parcelId)
                .orElseThrow(() -> new IllegalStateException(
                        "Parcel not found: " + parcelId
                ));

        CellEntity cell = cellRepository
                .findByIdForUpdate(parcel.getCellId())
                .orElseThrow(() -> new IllegalStateException(
                        "Cell not found: " + parcel.getCellId()
                ));

        if (!lockerId.equals(cell.getLockerId())
                || !cellSize.equals(cell.getSize())) {
            throw new IllegalStateException(
                    "Drop-off event does not match parcel cell: " + parcelId
            );
        }

        if ("dropped".equals(parcel.getStatus())
                && "occupied".equals(cell.getStatus())) {
            return;
        }

        if (!"held".equals(parcel.getStatus())) {
            throw new IllegalStateException(
                    "Parcel is not in held state: " + parcel.getId()
            );
        }

        if (!"reserved".equals(cell.getStatus())) {
            throw new IllegalStateException(
                    "Cell is not in reserved state: " + cell.getId()
            );
        }

        parcel.setStatus("dropped");
        parcel.setVersion(parcel.getVersion() + 1);

        cell.setStatus("occupied");
        cell.setVersion(cell.getVersion() + 1);

        parcelRepository.save(parcel);
        cellRepository.save(cell);
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}