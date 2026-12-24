package com.service;

import com.api.dto.DropOffResultType;
import com.db.entity.CellEntity;
import com.db.entity.OperationEntity;
import com.db.entity.ParcelEntity;
import com.db.repository.CellRepository;
import com.db.repository.OperationRepository;
import com.db.repository.ParcelRepository;
import com.db.repository.ProcessedMessageRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.Map;

@Service
public class DropOffResultService {

    private static final String HANDLER = "drop-off-result";
    private static final String OPERATION_TYPE = "drop_off.submit";

    private final ParcelRepository parcelRepository;
    private final CellRepository cellRepository;
    private final ProcessedMessageRepository processedMessageRepository;
    private final OperationRepository operationRepository;
    private final ObjectMapper objectMapper;
    private final NotificationCreationService notificationCreationService;

    public DropOffResultService(
            ParcelRepository parcelRepository,
            CellRepository cellRepository,
            ProcessedMessageRepository processedMessageRepository,
            OperationRepository operationRepository,
            ObjectMapper objectMapper,
            NotificationCreationService notificationCreationService
    ) {
        this.parcelRepository = parcelRepository;
        this.cellRepository = cellRepository;
        this.processedMessageRepository = processedMessageRepository;
        this.operationRepository = operationRepository;
        this.objectMapper = objectMapper;
        this.notificationCreationService = notificationCreationService;
    }

    @Transactional
    public void process(
            String eventId,
            DropOffResultType resultType,
            String dropId,
            String parcelId,
            String lockerId,
            String cellSize,
            String reasonCode
    ) {
        if (isBlank(eventId)
                || resultType == null
                || isBlank(dropId)
                || isBlank(parcelId)
                || isBlank(lockerId)
                || isBlank(cellSize)
                || (resultType.isFailure() && isBlank(reasonCode))) {
            throw new IllegalArgumentException(
                    "Drop-off result event has missing required fields"
            );
        }

        int inserted = processedMessageRepository.recordDropOffResult(
                HANDLER,
                eventId,
                OffsetDateTime.now(ZoneOffset.UTC),
                resultType.eventType(),
                dropId,
                parcelId,
                lockerId,
                cellSize,
                resultType.isFailure() ? reasonCode : null
        );

        if (inserted == 0) {
            return;
        }

        OperationEntity operation = operationRepository.findByIdForUpdate(dropId)
                .orElse(null);

        if (operation != null
                && (!OPERATION_TYPE.equals(operation.getOperationType())
                || !parcelId.equals(operation.getParcelId()))) {
            throw new IllegalStateException(
                    "Drop-off event does not match operation: " + dropId
            );
        }

        ParcelEntity parcel = parcelRepository.findByIdForUpdate(parcelId)
                .orElseThrow(() -> new IllegalStateException(
                        "Parcel not found: " + parcelId
                ));

        CellEntity cell = cellRepository.findByIdForUpdate(parcel.getCellId())
                .orElseThrow(() -> new IllegalStateException(
                        "Cell not found: " + parcel.getCellId()
                ));

        if (!lockerId.equals(cell.getLockerId())
                || !cellSize.equals(cell.getSize())) {
            throw new IllegalStateException(
                    "Drop-off event does not match parcel cell: " + parcelId
            );
        }

        if (operation != null && isTerminal(operation.getStatus())) {
            processedMessageRepository.setDisposition(
                    HANDLER, eventId, "conflict"
            );
            return;
        }

        if (resultType.isFailure()) {
            if (!"held".equals(parcel.getStatus())
                    || !"reserved".equals(cell.getStatus())) {
                processedMessageRepository.setDisposition(
                        HANDLER, eventId, "conflict"
                );
                return;
            }

            finishOperation(
                    operation,
                    eventId,
                    "failed",
                    resultType,
                    dropId,
                    parcelId,
                    lockerId,
                    cellSize,
                    reasonCode
            );

            if (operation != null) {
                processedMessageRepository.setDisposition(
                        HANDLER, eventId, "applied"
                );
            }

            return;
        }

        if ("dropped".equals(parcel.getStatus())
                && "occupied".equals(cell.getStatus())) {

            finishOperation(
                    operation,
                    eventId,
                    "succeeded",
                    resultType,
                    dropId,
                    parcelId,
                    lockerId,
                    cellSize,
                    null
            );

            if (operation != null) {
                processedMessageRepository.setDisposition(
                        HANDLER, eventId, "applied"
                );
            }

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

        finishOperation(
                operation,
                eventId,
                "succeeded",
                resultType,
                dropId,
                parcelId,
                lockerId,
                cellSize,
                null
        );

        processedMessageRepository.setDisposition(
                HANDLER, eventId, "applied"
        );
    }

    private void finishOperation(
            OperationEntity operation,
            String eventId,
            String status,
            DropOffResultType resultType,
            String dropId,
            String parcelId,
            String lockerId,
            String cellSize,
            String reasonCode
    ) {
        if (operation == null) {
            return;
        }

        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("dropId", dropId);
        result.put("parcelId", parcelId);
        result.put("lockerId", lockerId);
        result.put("cellSize", cellSize);
        result.put("eventType", resultType.eventType());

        if (reasonCode != null) {
            result.put("reasonCode", reasonCode);
        }

        JsonNode resultNode = objectMapper.valueToTree(result);

        try {
            operation.setResult(
                    objectMapper.writeValueAsString(result)
            );
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException(
                    "Could not serialize drop-off operation result", ex
            );
        }

        operation.setStatus(status);
        operation.setVersion(operation.getVersion() + 1);
        operation.setUpdatedAt(now);

        if (operation.getStartedAt() == null) {
            operation.setStartedAt(now);
        }

        operation.setFinishedAt(now);

        operation.setErrorCode(
                "failed".equals(status) ? reasonCode : null
        );

        operation.setErrorMessage(
                "failed".equals(status) ? reasonCode : null
        );

        operationRepository.save(operation);

        notificationCreationService.create(
                operation.getOwnerId(),
                eventId,
                resultType.eventType(),
                operation.getId(),
                resultNode
        );
    }

    private boolean isTerminal(String status) {
        return "succeeded".equals(status)
                || "failed".equals(status);
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}