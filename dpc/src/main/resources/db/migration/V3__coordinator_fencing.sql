CREATE TABLE coordinator_generation (
    role_name text PRIMARY KEY,
    owner text NOT NULL,
    generation bigint NOT NULL CHECK (generation >= 0)
);

INSERT INTO coordinator_generation (role_name, owner, generation)
VALUES ('cell-allocator', '', 0);

CREATE TABLE coordinator_history (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    owner text NOT NULL,
    generation bigint NOT NULL,
    registered_generation bigint NOT NULL,
    event_type text NOT NULL CHECK (
        event_type IN ('registered', 'accepted', 'rejected')
    ),
    drop_id text,
    locker_id text,
    size text,
    reason text,
    created_at timestamptz NOT NULL DEFAULT now()
);
