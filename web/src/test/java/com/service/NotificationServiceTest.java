package com.service;

import com.db.entity.NotificationEntity;
import com.db.repository.NotificationRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;

import java.time.OffsetDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class NotificationServiceTest {
    private final NotificationRepository repository = mock(NotificationRepository.class);
    private final NotificationService service = new NotificationService(repository, new ObjectMapper());

    private NotificationEntity notification(long position) {
        var entity = new NotificationEntity();
        entity.setId("notification-" + position);
        entity.setPosition(position);
        entity.setType("pickup_code.issued");
        entity.setPayload("{\"value\":1}");
        entity.setCreatedAt(OffsetDateTime.parse("2026-01-01T00:00:00Z"));
        return entity;
    }

    @Test
    void headAndEmptyHistory() {
        when(repository.findHeadPosition("user")).thenReturn(0L);
        when(repository.findByUserIdAndPositionGreaterThanAndPositionLessThanEqualOrderByPositionAsc(
                "user", 0, 0, PageRequest.of(0, 51))).thenReturn(List.of());
        assertEquals("0", service.head("user").position());
        var page = service.history("user", 0, null, 50);
        assertTrue(page.items().isEmpty());
        assertEquals("0", page.nextAfter());
        assertFalse(page.hasMore());
    }

    @Test
    void historyUsesOwnerAndBoundsAndReturnsNextPage() {
        when(repository.findByUserIdAndPositionGreaterThanAndPositionLessThanEqualOrderByPositionAsc(
                "user-a", 42, 75, PageRequest.of(0, 3)))
                .thenReturn(List.of(notification(43), notification(44), notification(45)));
        var page = service.history("user-a", 42, 75L, 2);
        assertEquals(List.of("43", "44"), page.items().stream().map(item -> item.position()).toList());
        assertEquals("44", page.nextAfter());
        assertTrue(page.hasMore());
        assertEquals(1, page.items().getFirst().payload().path("value").asInt());
        verify(repository).findByUserIdAndPositionGreaterThanAndPositionLessThanEqualOrderByPositionAsc(
                "user-a", 42, 75, PageRequest.of(0, 3));
        verifyNoMoreInteractions(repository);
    }

    @Test
    void preservesBigintPrecision() {
        long position = 9007199254740993L;
        when(repository.findByUserIdAndPositionGreaterThanAndPositionLessThanEqualOrderByPositionAsc(
                "user", position - 1, position, PageRequest.of(0, 2)))
                .thenReturn(List.of(notification(position)));
        var page = service.history("user", position - 1, position, 1);
        assertEquals("9007199254740993", page.items().getFirst().position());
        assertEquals("9007199254740993", page.nextAfter());
        assertFalse(page.hasMore());
    }

    @Test
    void rejectsInvalidBoundsAndLimit() {
        assertThrows(IllegalArgumentException.class, () -> service.history("user", -1, 5L, 50));
        assertThrows(IllegalArgumentException.class, () -> service.history("user", 6, 5L, 50));
        assertThrows(IllegalArgumentException.class, () -> service.history("user", 0, 5L, 0));
        assertThrows(IllegalArgumentException.class, () -> service.history("user", 0, 5L, 101));
        verifyNoInteractions(repository);
    }
}
