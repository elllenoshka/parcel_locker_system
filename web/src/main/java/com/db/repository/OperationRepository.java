package com.db.repository;

import com.db.entity.OperationEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface OperationRepository extends JpaRepository<OperationEntity, String> {

    Optional<OperationEntity> findByOwnerIdAndOperationTypeAndIdempotencyKey(
            String ownerId,
            String operationType,
            String idempotencyKey
    );

    Optional<OperationEntity> findByIdAndOwnerId(
            String id,
            String ownerId
    );

    boolean existsByOwnerIdAndOperationTypeAndParcelIdAndStatusIn(
            String ownerId,
            String operationType,
            String parcelId,
            java.util.Collection<String> statuses
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT o FROM OperationEntity o
            WHERE o.id = :id
            """)
    Optional<OperationEntity> findByIdForUpdate(@Param("id") String id);
}