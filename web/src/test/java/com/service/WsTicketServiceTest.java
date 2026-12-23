package com.service;

import com.db.repository.WsTicketRepository;
import org.junit.jupiter.api.Test;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class WsTicketServiceTest {

    @Test
    void logoutRevokesUnconsumedTicketsForThatSession() {
        WsTicketRepository repository = mock(WsTicketRepository.class);
        WsTicketService service = new WsTicketService(repository);

        service.revokeOutstandingForSession("session-123");

        verify(repository).revokeOutstandingForSession(
                eq("session-123"), any(java.time.Instant.class));
    }
}
