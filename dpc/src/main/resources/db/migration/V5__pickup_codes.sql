CREATE TABLE pickup_codes (
    parcel_id text PRIMARY KEY,

    pickup_code text NOT NULL UNIQUE
        CHECK (pickup_code ~ '^[0-9]{6}$'),

    created_at timestamptz NOT NULL DEFAULT now(),

    UNIQUE (parcel_id, pickup_code)
);

CREATE TABLE pickup_code_operations (
    operation_id text PRIMARY KEY,

    request_event_id text NOT NULL UNIQUE,

    parcel_id text NOT NULL,

    status text NOT NULL
        CHECK (status IN ('succeeded', 'failed')),

    pickup_code text,

    error_code text,

    error_message text,

    response_event_id text NOT NULL UNIQUE,

    created_at timestamptz NOT NULL DEFAULT now(),

    published_at timestamptz,

    FOREIGN KEY (parcel_id, pickup_code)
        REFERENCES pickup_codes (parcel_id, pickup_code),

    CHECK (
        (
            status = 'succeeded'
            AND pickup_code IS NOT NULL
            AND error_code IS NULL
            AND error_message IS NULL
        )
        OR
        (
            status = 'failed'
            AND pickup_code IS NULL
            AND error_code IS NOT NULL
            AND error_message IS NOT NULL
        )
    )
);
CREATE INDEX idx_pickup_operations_unpublished
    ON pickup_code_operations (created_at)
    WHERE published_at IS NULL;
