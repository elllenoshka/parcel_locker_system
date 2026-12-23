
package com.service;

import com.db.entity.WsTicketEntity;
import com.db.repository.WsTicketRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;

@Service
public class WsTicketService {

    private static final long TICKET_LIFETIME_SECONDS = 30;

    private final WsTicketRepository repository;
    private final SecureRandom secureRandom = new SecureRandom();

    public WsTicketService(WsTicketRepository repository) {
        this.repository = repository;
    }


    @Transactional
    public TicketPrincipal consumeTicket(String token) {
        if (token == null || token.isBlank()) {
            return null;
        }

        String tokenHash = sha256(token);
        Instant now = Instant.now();

        int updated = repository.consume(tokenHash, now);

        if (updated != 1) {
            return null;
        }

        WsTicketEntity ticket = repository.findByTokenHash(tokenHash)
                .orElse(null);

        if (ticket == null) {
            return null;
        }

        return new TicketPrincipal(
                ticket.getUserId(),
                ticket.getSessionId()
        );
    }

    @Transactional
    public void revokeOutstandingForSession(String sessionId) {
        repository.revokeOutstandingForSession(sessionId, Instant.now());
    }

    public record TicketPrincipal(String userId, String sessionId) {
    }



    @Transactional
    public CreatedTicket createTicket(String userId, String sessionId) {
        byte[] randomBytes = new byte[32];
        secureRandom.nextBytes(randomBytes);

        String token = Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(randomBytes);

        Instant now = Instant.now();
        Instant expiresAt = now.plusSeconds(TICKET_LIFETIME_SECONDS);

        String tokenHash = sha256(token);

        WsTicketEntity ticket = new WsTicketEntity(
                tokenHash,
                userId,
                sessionId,
                now,
                expiresAt
        );

        repository.save(ticket);

        return new CreatedTicket(token, expiresAt);
    }

    private String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(
                    value.getBytes(StandardCharsets.UTF_8)
            );
            return HexFormat.of().formatHex(hash);
        } catch (Exception e) {
            throw new IllegalStateException(
                    "Unable to hash WebSocket ticket", e
            );
        }
    }

    public record CreatedTicket(String ticket, Instant expiresAt) {
    }
}
