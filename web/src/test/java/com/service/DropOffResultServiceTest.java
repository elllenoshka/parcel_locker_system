package com.service;

import com.api.dto.DropOffResultType;
import com.db.entity.CellEntity;
import com.db.entity.ParcelEntity;
import com.db.entity.OperationEntity;
import com.db.repository.CellRepository;
import com.db.repository.ParcelRepository;
import com.db.repository.ProcessedMessageRepository;
import com.db.repository.OperationRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.time.OffsetDateTime;
import java.util.Optional;

import static com.api.dto.DropOffResultType.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class DropOffResultServiceTest {
    private final ParcelRepository parcels = mock(ParcelRepository.class);
    private final CellRepository cells = mock(CellRepository.class);
    private final ProcessedMessageRepository messages = mock(ProcessedMessageRepository.class);
    private final OperationRepository operations = mock(OperationRepository.class);
    private final DropOffResultService service = new DropOffResultService(
            parcels, cells, messages, operations, new ObjectMapper(), mock(NotificationCreationService.class));
    private final ParcelEntity parcel = new ParcelEntity();
    private final CellEntity cell = new CellEntity();

    @BeforeEach
    void setUp() {
        parcel.setId("parcel");
        parcel.setCellId("cell");
        parcel.setStatus("held");
        parcel.setVersion(3L);
        cell.setId("cell");
        cell.setLockerId("locker");
        cell.setSize("M");
        cell.setStatus("reserved");
        cell.setVersion(7L);
        when(parcels.findByIdForUpdate("parcel")).thenReturn(Optional.of(parcel));
        when(cells.findByIdForUpdate("cell")).thenReturn(Optional.of(cell));
        when(messages.recordDropOffResult(eq("drop-off-result"), eq("event"),
                any(OffsetDateTime.class), anyString(), eq("drop"), eq("parcel"),
                eq("locker"), eq("M"), nullable(String.class))).thenReturn(1);
    }

    private void process(DropOffResultType type, String reason) {
        service.process("event", type, "drop", "parcel", "locker", "M", reason);
    }

    @Test
    void completionAppliesOnce() {
        process(COMPLETED, null);
        assertEquals("dropped", parcel.getStatus());
        assertEquals("occupied", cell.getStatus());
        assertEquals(4L, parcel.getVersion());
        assertEquals(8L, cell.getVersion());
        verify(messages).setDisposition("drop-off-result", "event", "applied");
    }

    @Test
    void completionMarksMatchingOperationSucceeded() {
        OperationEntity operation = new OperationEntity();
        operation.setId("drop");
        operation.setOperationType("drop_off.submit");
        operation.setParcelId("parcel");
        operation.setStatus("pending");
        operation.setVersion(1L);
        when(operations.findByIdForUpdate("drop")).thenReturn(Optional.of(operation));

        process(COMPLETED, null);

        assertEquals("succeeded", operation.getStatus());
        assertEquals(2L, operation.getVersion());
        assertNotNull(operation.getFinishedAt());
        assertNotNull(operation.getResult());
        verify(operations).save(operation);
    }

    @Test
    void failureMarksMatchingOperationFailed() {
        OperationEntity operation = new OperationEntity();
        operation.setId("drop");
        operation.setOperationType("drop_off.submit");
        operation.setParcelId("parcel");
        operation.setStatus("pending");
        operation.setVersion(1L);
        when(operations.findByIdForUpdate("drop")).thenReturn(Optional.of(operation));

        process(FAILED, "DPC_FAILURE");

        assertEquals("failed", operation.getStatus());
        assertEquals("DPC_FAILURE", operation.getErrorCode());
        assertEquals(2L, operation.getVersion());
        verify(operations).save(operation);
    }

    @ParameterizedTest
    @EnumSource(value = DropOffResultType.class, names = {"FAILED", "REJECTED"})
    void failureRecordsReasonWithoutChangingState(DropOffResultType type) {
        process(type, "REASON");
        verify(messages).recordDropOffResult(eq("drop-off-result"), eq("event"),
                any(OffsetDateTime.class), eq(type.eventType()), eq("drop"), eq("parcel"),
                eq("locker"), eq("M"), eq("REASON"));
        assertEquals("held", parcel.getStatus());
        assertEquals("reserved", cell.getStatus());
        assertEquals(3L, parcel.getVersion());
        assertEquals(7L, cell.getVersion());
        verify(parcels, never()).save(any());
        verify(cells, never()).save(any());
        verify(messages, never()).setDisposition(anyString(), anyString(), anyString());
    }

    @ParameterizedTest
    @EnumSource(value = DropOffResultType.class, names = {"FAILED", "REJECTED"})
    void failureAfterCompletionIsConflict(DropOffResultType type) {
        parcel.setStatus("dropped");
        cell.setStatus("occupied");
        process(type, "REASON");
        verify(messages).setDisposition("drop-off-result", "event", "conflict");
        assertEquals(3L, parcel.getVersion());
        assertEquals(7L, cell.getVersion());
        verify(parcels, never()).save(any());
        verify(cells, never()).save(any());
    }

    @Test
    void anotherCompletionIsRecordedWithoutVersionChanges() {
        parcel.setStatus("dropped");
        cell.setStatus("occupied");
        process(COMPLETED, null);
        assertEquals(3L, parcel.getVersion());
        assertEquals(7L, cell.getVersion());
        verify(parcels, never()).save(any());
        verify(cells, never()).save(any());
        verify(messages, never()).setDisposition(anyString(), anyString(), anyString());
    }

    @Test
    void duplicateEventDoesNotTouchParcel() {
        when(messages.recordDropOffResult(eq("drop-off-result"), eq("event"),
                any(OffsetDateTime.class), eq("drop_off.completed"), eq("drop"), eq("parcel"),
                eq("locker"), eq("M"), isNull())).thenReturn(0);
        process(COMPLETED, null);
        verifyNoInteractions(parcels, cells);
        verify(messages, never()).setDisposition(anyString(), anyString(), anyString());
    }

    @Test
    void completionAfterFailureCanApply() {
        process(FAILED, "REASON");
        when(messages.recordDropOffResult(eq("drop-off-result"), eq("next"),
                any(OffsetDateTime.class), eq("drop_off.completed"), eq("drop"), eq("parcel"),
                eq("locker"), eq("M"), isNull())).thenReturn(1);
        service.process("next", COMPLETED, "drop", "parcel", "locker", "M", null);
        assertEquals("dropped", parcel.getStatus());
        verify(messages).setDisposition("drop-off-result", "next", "applied");
    }

    @Test
    void aNewDropIdCanCompleteAfterAnEarlierAttemptFailed() {
        process(REJECTED, "REASON");
        when(messages.recordDropOffResult(eq("drop-off-result"), eq("next"),
                any(OffsetDateTime.class), eq("drop_off.completed"), eq("new-drop"), eq("parcel"),
                eq("locker"), eq("M"), isNull())).thenReturn(1);
        service.process("next", COMPLETED, "new-drop", "parcel", "locker", "M", null);
        assertEquals("dropped", parcel.getStatus());
        assertEquals("occupied", cell.getStatus());
        verify(messages).setDisposition("drop-off-result", "next", "applied");
    }

    @Test
    void failureRequiresReasonAndMismatchedCellDoesNotApply() {
        assertThrows(IllegalArgumentException.class, () -> process(FAILED, " "));
        when(messages.recordDropOffResult(eq("drop-off-result"), eq("event"),
                any(OffsetDateTime.class), eq("drop_off.completed"), eq("drop"), eq("parcel"),
                eq("other-locker"), eq("M"), isNull())).thenReturn(1);
        assertThrows(IllegalStateException.class, () -> service.process(
                "event", COMPLETED, "drop", "parcel", "other-locker", "M", null));
        assertEquals("held", parcel.getStatus());
        verify(parcels, never()).save(any());
        verify(cells, never()).save(any());
    }
}
