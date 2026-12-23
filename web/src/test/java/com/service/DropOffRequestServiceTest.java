package com.service;

import com.api.dto.DropOffRequest;
import com.api.dto.DropOffResult;
import com.db.entity.IdempotencyRequestEntity;
import com.db.entity.ParcelEntity;
import com.db.projection.ParcelListRow;
import com.db.repository.IdempotencyRequestRepository;
import com.db.repository.ParcelRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DropOffRequestServiceTest {
    private final ParcelRepository parcels = mock(ParcelRepository.class);
    private final IdempotencyRequestRepository requests = mock(IdempotencyRequestRepository.class);
    private final ObjectMapper mapper = new ObjectMapper();
    private final DropOffRequestService service = new DropOffRequestService(parcels, requests, mapper);
    private final ParcelEntity parcel = new ParcelEntity();
    private final ParcelListRow row = mock(ParcelListRow.class);
    private static final String OP = "POST:/v1/parcels/{id}/drop-off";

    @BeforeEach
    void setup() {
        parcel.setSenderId("sender");
        parcel.setStatus("held");
        parcel.setExpiresAt(Instant.now().plusSeconds(3600));
        when(parcels.findByIdForUpdate("p1")).thenReturn(Optional.of(parcel));
        when(parcels.findByIdForUpdate("p2")).thenReturn(Optional.of(parcel));
        when(parcels.findParcelForDropOff("p1", "sender")).thenReturn(Optional.of(row));
        when(row.getId()).thenReturn("p1");
        when(row.getLockerId()).thenReturn("locker");
        when(row.getSize()).thenReturn("S");
        when(requests.tryAdvisoryLock(anyString())).thenReturn(true);
    }

    private IdempotencyRequestEntity stored() {
        var captor = ArgumentCaptor.forClass(IdempotencyRequestEntity.class);
        verify(requests).save(captor.capture());
        return captor.getValue();
    }

    @Test
    void firstRequestStoresAndReplayReturnsIdenticalRequestEvenAfterCompletion() {
        DropOffRequest first = service.prepare("sender", "p1", "request-123");
        var record = stored();
        assertNull(record.getExpiresAt());
        assertNotNull(first.dropId());
        when(requests.findBySenderIdAndOperationAndIdempotencyKey("sender", OP, "request-123"))
                .thenReturn(Optional.of(record));
        parcel.setStatus("dropped");
        assertEquals(first, service.prepare("sender", "p1", "request-123"));
        verify(requests, times(1)).save(any());
    }

    @Test
    void operationIdIsUsedAsDropIdWhenCreatingRequest() {
        DropOffRequest request = service.prepare(
                "sender", "p1", "request-123", "operation-123"
        );

        assertEquals("operation-123", request.dropId());
        assertEquals("operation-123", mapperValue(stored()).dropId());
    }

    private DropOffRequest mapperValue(IdempotencyRequestEntity record) {
        try {
            return mapper.readValue(record.getResponse(), DropOffRequest.class);
        } catch (Exception ex) {
            throw new AssertionError(ex);
        }
    }

    @Test
    void sameKeyForAnotherParcelIsRejected() {
        service.prepare("sender", "p1", "request-123");
        var record = stored();
        when(requests.findBySenderIdAndOperationAndIdempotencyKey("sender", OP, "request-123"))
                .thenReturn(Optional.of(record));
        var ex = assertThrows(ResponseStatusException.class,
                () -> service.prepare("sender", "p2", "request-123"));
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, ex.getStatusCode());
        verify(requests, times(1)).save(any());
    }

    @Test
    void anotherSenderCannotReplay() {
        var ex = assertThrows(ResponseStatusException.class,
                () -> service.prepare("other", "p1", "request-123"));
        assertEquals(HttpStatus.NOT_FOUND, ex.getStatusCode());
        verify(requests, never()).save(any());
    }

    @Test
    void concurrentPreparationCanReturnConflict() {
        when(requests.tryAdvisoryLock(anyString())).thenReturn(false);
        var ex = assertThrows(ResponseStatusException.class,
                () -> service.prepare("sender", "p1", "request-123"));
        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        verify(requests, never()).save(any());
    }

    @Test
    void timeoutKeepsPreparedRequestForRetry() {
        var first = service.prepare("sender", "p1", "request-123");
        var record = stored();
        when(requests.findBySenderIdAndOperationAndIdempotencyKey("sender", OP, "request-123"))
                .thenReturn(Optional.of(record));
        var client = mock(DropOffClient.class);
        when(client.submit(first)).thenThrow(new ResourceAccessException("timeout"))
                .thenReturn(new DropOffResult(first.dropId(), "p1", "locker", "S", "queued", null));
        var parcelsService = new ParcelService(parcels, null, null, client, service,null,null);
        var ex = assertThrows(ResponseStatusException.class,
                () -> parcelsService.dropOffParcel("sender", "p1", "request-123"));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, ex.getStatusCode());
        parcelsService.dropOffParcel("sender", "p1", "request-123");
        verify(client, times(2)).submit(first);
        verify(requests, times(1)).save(any());
    }

    @Test
    void expiredReservationDoesNotCreateRequest() {
        parcel.setExpiresAt(Instant.now().minusSeconds(1));
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class,
                () -> service.prepare("sender", "p1", "request-123")).getStatusCode());
        verify(requests, never()).save(any());
    }
}
