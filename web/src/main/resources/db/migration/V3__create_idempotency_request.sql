CREATE TABLE idempotency_request
(
    idempotency_key text        NOT NULL,
    sender_id       text        NOT NULL REFERENCES app_user (id),
    request_hash    text        NOT NULL,
    parcel_id       text REFERENCES parcel (id),
    created_at      timestamptz NOT NULL DEFAULT now(),

    PRIMARY KEY (sender_id, idempotency_key)
);