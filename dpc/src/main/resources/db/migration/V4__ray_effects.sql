CREATE TABLE drop_off_effects (
    drop_id text PRIMARY KEY
        REFERENCES drop_offs (drop_id),

    decision text NOT NULL
        CHECK (decision IN ('done', 'rejected')),

    reason text,

    committed_at timestamptz NOT NULL DEFAULT now(),

    CHECK (
        (decision = 'done' AND reason IS NULL)
        OR
        (decision = 'rejected' AND reason IS NOT NULL)
    )
);
