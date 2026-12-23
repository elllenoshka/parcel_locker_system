package com.db.repository;

import com.db.entity.WsTicketEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;

public interface WsTicketRepository
        extends JpaRepository<WsTicketEntity, String> {

    @Modifying
    @Query(value = """
        UPDATE ws_ticket
        SET consumed_at = :now
        WHERE token_hash = :tokenHash
          AND consumed_at IS NULL
          AND expires_at > :now
        """, nativeQuery = true)
    int consume(
            @Param("tokenHash") String tokenHash,
            @Param("now") Instant now
    );


    @Modifying
    @Query(value = """
        UPDATE ws_ticket
        SET consumed_at = :now
        WHERE session_id = :sessionId
          AND consumed_at IS NULL
        """, nativeQuery = true)
    int revokeOutstandingForSession(
            @Param("sessionId") String sessionId,
            @Param("now") Instant now
    );

    Optional<WsTicketEntity> findByTokenHash(String tokenHash);
}
