
package com.db.repository;

import com.db.entity.OperationEntity;
import org.springframework.data.jpa.repository.JpaRepository;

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
}
