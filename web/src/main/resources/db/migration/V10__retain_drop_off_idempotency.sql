ALTER TABLE idempotency_request
    DROP CONSTRAINT chk_idempotency_request_completed;

ALTER TABLE idempotency_request
    ADD CONSTRAINT chk_idempotency_request_completed
    CHECK (
        status <> 'COMPLETED'
        OR (
            response IS NOT NULL
            AND (expires_at IS NOT NULL OR operation IN (
                'POST:/v1/parcels/{id}/drop-off',
                'POST:/v1/parcels/{id}/drop-off:legacy'
            ))
        )
    );
