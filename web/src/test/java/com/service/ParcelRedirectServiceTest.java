package com.service;

import com.db.entity.CellEntity;
import com.db.entity.IdempotencyRequestEntity;
import com.db.entity.ParcelEntity;
import com.db.repository.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class ParcelRedirectServiceTest {
    private final ParcelRepository parcels = mock(ParcelRepository.class);
    private final CellRepository cells = mock(CellRepository.class);
    private final LockerRepository lockers = mock(LockerRepository.class);
    private final IdempotencyRequestRepository requests = mock(IdempotencyRequestRepository.class);
    private final ParcelRedirectHistoryRepository redirectHistory = mock(ParcelRedirectHistoryRepository.class);
    private final AppUserRepository appUserRepository = mock(AppUserRepository.class);
    private final ParcelRedirectService service = new ParcelRedirectService(parcels, cells,
            lockers, requests, new ObjectMapper().findAndRegisterModules(), redirectHistory, appUserRepository, true);
    private final ParcelEntity parcel = new ParcelEntity();
    private final CellEntity source = new CellEntity();
    private final CellEntity target = new CellEntity();

    @BeforeEach
    void setUp() {
        parcel.setId("parcel");
        parcel.setSenderId("sender");
        parcel.setCellId("source");
        parcel.setSize("M");
        parcel.setStatus("held");
        parcel.setVersion(3L);
        parcel.setCreatedAt(Instant.now());
        parcel.setExpiresAt(Instant.now().plusSeconds(3600));
        source.setId("source");
        source.setLockerId("old-locker");
        source.setStatus("reserved");
        source.setVersion(4L);
        target.setId("target");
        target.setLockerId("new-locker");
        target.setStatus("free");
        target.setVersion(6L);
        when(requests.tryAdvisoryLock(anyString())).thenReturn(true);
        when(parcels.findByIdForUpdate("parcel")).thenReturn(Optional.of(parcel));
        when(cells.findByIdForUpdate("source")).thenReturn(Optional.of(source));
        when(lockers.existsById("new-locker")).thenReturn(true);
        when(cells.findAvailableCellForUpdate("new-locker", "M")).thenReturn(Optional.of(target));
    }

    private void redirect() {
        service.redirect("sender", "parcel", "new-locker", "request-123", 3);
    }

    @Test
    void movesReservationAndIncrementsVersions() {
        var result = service.redirect("sender", "parcel", "new-locker", "request-123", 3);
        assertEquals("target", result.response().cellId());
        assertEquals(4L, result.version().longValue());
        assertEquals("free", source.getStatus());
        assertEquals(5L, source.getVersion().longValue());
        assertEquals("reserved", target.getStatus());
        assertEquals(7L, target.getVersion().longValue());
        verify(requests).save(any());
        var history = ArgumentCaptor.forClass(com.db.entity.ParcelRedirectHistoryEntity.class);
        verify(redirectHistory).save(history.capture());
        assertEquals("source", history.getValue().getSourceCellId());
        assertEquals("target", history.getValue().getTargetCellId());
        assertEquals(3L, history.getValue().getPreviousParcelVersion());
        assertEquals(4L, history.getValue().getNewParcelVersion());
    }


    @Test
    void redirectionCanBeDisabledByFeatureFlag() {
        var disabled = new ParcelRedirectService(parcels, cells, lockers, requests,
                new ObjectMapper().findAndRegisterModules(), redirectHistory, appUserRepository, false);
        var error = assertThrows(ResponseStatusException.class,
                () -> disabled.redirect("sender", "parcel", "new-locker", "request-123", 3));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, error.getStatusCode());
        verify(parcels).findByIdForUpdate("parcel");
        verify(requests).findBySenderIdAndOperationAndIdempotencyKey(
                "sender", "POST:/v1/parcels/{id}/redirect", "request-123");
        verifyNoInteractions(cells, lockers, redirectHistory);
    }


    @Test
    void disabledFeatureStillReplaysPreviouslyCommittedRedirect() {
        redirect();
        var saved = ArgumentCaptor.forClass(IdempotencyRequestEntity.class);
        verify(requests).save(saved.capture());
        when(requests.findBySenderIdAndOperationAndIdempotencyKey(
                "sender", "POST:/v1/parcels/{id}/redirect", "request-123"))
                .thenReturn(Optional.of(saved.getValue()));

        var disabled = new ParcelRedirectService(parcels, cells, lockers, requests,
                new ObjectMapper().findAndRegisterModules(), redirectHistory, appUserRepository, false);
        var replay = disabled.redirect("sender", "parcel", "new-locker", "request-123", 3);

        assertEquals(4L, replay.version().longValue());
        verify(redirectHistory, times(1)).save(any());
        verify(parcels, times(1)).save(any());
    }

    @Test
    void noCapacityLeavesReservationUntouched() {
        when(cells.findAvailableCellForUpdate("new-locker", "M")).thenReturn(Optional.empty());
        var error = assertThrows(RedirectConflictException.class, this::redirect);
        assertEquals("NO_AVAILABLE_CELL", error.getCode());
        assertEquals("source", parcel.getCellId());
        assertEquals("reserved", source.getStatus());
        verify(cells, never()).save(any());
    }

    @Test
    void expiredOrNonHeldReservationIsRejected() {
        parcel.setExpiresAt(Instant.now().minusSeconds(1));
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class,
                this::redirect).getStatusCode());
        parcel.setExpiresAt(Instant.now().plusSeconds(3600));
        parcel.setStatus("dropped");
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class,
                this::redirect).getStatusCode());
        verify(cells, never()).save(any());
    }

    @Test
    void staleVersionIsRejected() {
        parcel.setVersion(4L);
        assertEquals(HttpStatus.PRECONDITION_FAILED, assertThrows(ResponseStatusException.class,
                this::redirect).getStatusCode());
        verify(cells, never()).save(any());
    }

    @Test
    void replaysStoredResponseAndRejectsChangedRequest() {
        redirect();
        var saved = ArgumentCaptor.forClass(IdempotencyRequestEntity.class);
        verify(requests).save(saved.capture());
        when(requests.findBySenderIdAndOperationAndIdempotencyKey(anyString(), anyString(), anyString()))
                .thenReturn(Optional.of(saved.getValue()));
        var replay = service.redirect("sender", "parcel", "new-locker", "request-123", 3);
        assertEquals(4L, replay.version().longValue());
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, assertThrows(ResponseStatusException.class,
                () -> service.redirect("sender", "parcel", "other-locker", "request-123", 3))
                .getStatusCode());
        verify(parcels, times(1)).save(any());
    }

    @Test
    void concurrentKeyIsReported() {
        when(requests.tryAdvisoryLock(anyString())).thenReturn(false);
        assertEquals("IDEMPOTENCY_IN_PROGRESS", assertThrows(RedirectConflictException.class,
                this::redirect).getCode());
        verifyNoInteractions(parcels, cells);
    }

    @Test
    void idempotencyReplayDoesNotBypassOwnershipCheck() {
        redirect();

        var saved = ArgumentCaptor.forClass(IdempotencyRequestEntity.class);
        verify(requests).save(saved.capture());

        when(requests.findBySenderIdAndOperationAndIdempotencyKey(
                "sender", "POST:/v1/parcels/{id}/redirect", "request-123"))
                .thenReturn(Optional.of(saved.getValue()));

        parcel.setSenderId("another-sender");

        var error = assertThrows(ResponseStatusException.class,
                () -> service.redirect("sender", "parcel", "new-locker", "request-123", 3));

        assertEquals(HttpStatus.NOT_FOUND, error.getStatusCode());
    }
}
