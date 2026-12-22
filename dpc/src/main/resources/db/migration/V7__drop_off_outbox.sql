CREATE TABLE drop_off_outbox (
    drop_id text PRIMARY KEY REFERENCES drop_offs (drop_id),
    event_id uuid NOT NULL UNIQUE,
    event_type text NOT NULL CHECK (event_type IN (
        'drop_off.completed',
        'drop_off.failed',
        'drop_off.rejected'
    )),
    payload jsonb NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    published_at timestamptz
);

CREATE INDEX idx_drop_off_outbox_pending
    ON drop_off_outbox (created_at, drop_id)
    WHERE published_at IS NULL;
