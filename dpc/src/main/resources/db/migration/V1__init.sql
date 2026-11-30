-- Ресурс: комірки поштомата за розмірами
CREATE TABLE locker_cells (
    locker_id text    NOT NULL,
    size      text    NOT NULL CHECK (size IN ('S', 'M', 'L')),
    total     integer NOT NULL CHECK (total >= 0),
    used      integer NOT NULL CHECK (used >= 0),
    PRIMARY KEY (locker_id, size),
    CHECK (used <= total)
);

-- Журнал запитів на закладання посилок
CREATE TABLE drop_offs (
    drop_id    text PRIMARY KEY,
    parcel_id  text NOT NULL,
    locker_id  text NOT NULL,
    size       text NOT NULL CHECK (size IN ('S', 'M', 'L')),
    state      text NOT NULL CHECK (state IN ('queued', 'processing', 'done', 'rejected', 'failed')),
    reason     text,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (locker_id, size)
    REFERENCES locker_cells (locker_id, size)
);

CREATE INDEX idx_drop_offs_state ON drop_offs (state);

