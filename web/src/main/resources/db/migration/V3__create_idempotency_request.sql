CREATE TABLE idempotency_request
(
    idempotency_key text        NOT NULL,
    sender_id       text        NOT NULL REFERENCES app_user (id),
    request_hash    text        NOT NULL,
    parcel_id       text REFERENCES parcel (id),
    status          varchar(20) NOT NULL DEFAULT 'IN_PROGRESS',
    created_at      timestamptz NOT NULL DEFAULT now(),

    PRIMARY KEY (sender_id, idempotency_key),

    CONSTRAINT chk_idempotency_request_status
        CHECK (status IN ('IN_PROGRESS', 'COMPLETED', 'FAILED'))
);