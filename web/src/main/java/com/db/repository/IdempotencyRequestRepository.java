package com.db.repository;

import com.db.entity.IdempotencyRequestEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface IdempotencyRequestRepository extends JpaRepository<
        IdempotencyRequestEntity,
        IdempotencyRequestEntity.IdempotencyRequestId> {

    @Modifying
    @Query(value = """
        INSERT INTO idempotency_request (
            sender_id,
            idempotency_key,
            request_hash
        )
        VALUES (
            :senderId,
            :idempotencyKey,
            :requestHash
        )
        ON CONFLICT (sender_id, idempotency_key) DO NOTHING
        """, nativeQuery = true)
    int insertIfAbsent(
            @Param("senderId") String senderId,
            @Param("idempotencyKey") String idempotencyKey,
            @Param("requestHash") String requestHash
    );


    Optional<IdempotencyRequestEntity> findBySenderIdAndIdempotencyKey(
            String senderId,
            String idempotencyKey
    );
}