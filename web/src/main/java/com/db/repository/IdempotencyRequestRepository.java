
package com.db.repository;

import com.db.entity.IdempotencyRequestEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface IdempotencyRequestRepository extends JpaRepository<
        IdempotencyRequestEntity,
        IdempotencyRequestEntity.IdempotencyRequestId> {

    Optional<IdempotencyRequestEntity>
    findBySenderIdAndOperationAndIdempotencyKey(
            String senderId,
            String operation,
            String idempotencyKey
    );

    List<IdempotencyRequestEntity> findByExpiresAtBefore(
            Instant expiresAt
    );

    @Query(value = """
        SELECT pg_try_advisory_xact_lock(
            hashtextextended(:lockKey, 0)
        )
        """, nativeQuery = true)
    boolean tryAdvisoryLock(@Param("lockKey") String lockKey);

    @Query("""
    SELECT CASE WHEN COUNT(r) > 0 THEN true ELSE false END
    FROM IdempotencyRequestEntity r
    WHERE r.parcelId = :parcelId
      AND r.operation IN (
          'POST:/v1/parcels/{id}/drop-off',
          'POST:/v1/parcels/{id}/drop-off:legacy'
      )
    """)
    boolean existsDropOffRequestForParcel(
            @Param("parcelId") String parcelId
    );
}
