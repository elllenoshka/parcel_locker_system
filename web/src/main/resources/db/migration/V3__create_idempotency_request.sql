CREATE TABLE idempotency_request
(
    sender_id       text        NOT NULL REFERENCES app_user (id),
    operation       text        NOT NULL,
    idempotency_key text        NOT NULL,
    request_hash    text        NOT NULL,
    parcel_id       text REFERENCES parcel (id),
    status          varchar(20) NOT NULL DEFAULT 'IN_PROGRESS',
    response        jsonb,
    created_at      timestamptz NOT NULL DEFAULT now(),
    expires_at      timestamptz,

    PRIMARY KEY (sender_id, operation, idempotency_key),

    CONSTRAINT chk_idempotency_request_status
        CHECK (status IN ('IN_PROGRESS', 'COMPLETED', 'FAILED')),

    CONSTRAINT chk_idempotency_request_completed
        CHECK (
            status <> 'COMPLETED'
                OR (
                response IS NOT NULL
                    AND expires_at IS NOT NULL
                )
            )
);

CREATE INDEX idx_idempotency_request_expires_at
    ON idempotency_request (expires_at)
    WHERE expires_at IS NOT NULL;