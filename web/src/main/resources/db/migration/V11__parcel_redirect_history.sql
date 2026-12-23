-- Expand-only migration for the parcel-redirection rollout.
-- Existing application versions can ignore this table safely.
CREATE TABLE parcel_redirect_history (
    id TEXT PRIMARY KEY,
    parcel_id TEXT NOT NULL REFERENCES parcel(id),
    sender_id TEXT NOT NULL REFERENCES app_user(id),
    source_cell_id TEXT NOT NULL REFERENCES cell(id),
    target_cell_id TEXT NOT NULL REFERENCES cell(id),
    idempotency_key VARCHAR(128) NOT NULL,
    previous_parcel_version BIGINT NOT NULL CHECK (previous_parcel_version > 0),
    new_parcel_version BIGINT NOT NULL,
    redirected_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CONSTRAINT parcel_redirect_version_step
        CHECK (new_parcel_version = previous_parcel_version + 1),
    CONSTRAINT parcel_redirect_cells_differ
        CHECK (source_cell_id <> target_cell_id)
);

CREATE INDEX parcel_redirect_history_parcel_idx
    ON parcel_redirect_history (parcel_id, redirected_at DESC);
