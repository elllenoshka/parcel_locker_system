
package com.service;

import com.db.entity.IdempotencyRequestEntity;
import com.db.repository.IdempotencyRequestRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class IdempotencyService {

    private final IdempotencyRequestRepository repository;

    public IdempotencyService(
            IdempotencyRequestRepository repository
    ) {
        this.repository = repository;
    }


    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public RegistrationResult registerOrGet(
            String senderId,
            String idempotencyKey,
            String requestHash
    ) {
        int inserted = repository.insertIfAbsent(
                senderId,
                idempotencyKey,
                requestHash
        );

        IdempotencyRequestEntity existing = repository
                .findBySenderIdAndIdempotencyKey(senderId, idempotencyKey)
                .orElseThrow(() -> new IllegalStateException(
                        "Idempotency record was not found"
                ));

        if (!existing.getRequestHash().equals(requestHash)) {
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "Idempotency-Key was used with a different request"
            );
        }

        return new RegistrationResult(inserted == 1, existing);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markFailed(String senderId, String idempotencyKey) {

        IdempotencyRequestEntity entity = repository
                .findBySenderIdAndIdempotencyKey(senderId, idempotencyKey)
                .orElseThrow(() -> new IllegalStateException(
                        "Idempotency record was not found"
                ));

        entity.setStatus("FAILED");

        repository.save(entity);
    }

    public record RegistrationResult(
            boolean created,
            IdempotencyRequestEntity entity
    ) {
    }

}
