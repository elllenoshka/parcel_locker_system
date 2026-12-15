
CREATE TABLE operation (
                           id TEXT PRIMARY KEY,
                           owner_id TEXT NOT NULL REFERENCES app_user(id),
                           operation_type VARCHAR(50) NOT NULL,
                           parcel_id TEXT NOT NULL REFERENCES parcel(id),
                           idempotency_key VARCHAR(128) NOT NULL,
                           request_hash VARCHAR(64) NOT NULL,
                           status VARCHAR(20) NOT NULL DEFAULT 'pending',
                           version BIGINT NOT NULL DEFAULT 1,
                           result JSONB,
                           error_code VARCHAR(100),
                           error_message TEXT,
                           created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
                           updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
                           started_at TIMESTAMPTZ,
                           finished_at TIMESTAMPTZ,

                           CONSTRAINT operation_status_check
                               CHECK (status IN ('pending', 'running', 'succeeded', 'failed')),

                           CONSTRAINT operation_version_check
                               CHECK (version > 0),

                           CONSTRAINT operation_idempotency_unique
                               UNIQUE (owner_id, operation_type, idempotency_key)
);

CREATE INDEX operation_owner_created_idx
    ON operation (owner_id, created_at DESC, id DESC);

CREATE INDEX operation_status_created_idx
    ON operation (status, created_at);


CREATE TABLE outbox_event (
                              id TEXT PRIMARY KEY,
                              operation_id TEXT REFERENCES operation(id),
                              event_type VARCHAR(100) NOT NULL,
                              entity_type VARCHAR(50) NOT NULL,
                              entity_id TEXT NOT NULL,
                              entity_version BIGINT NOT NULL,
                              payload JSONB NOT NULL,
                              created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
                              published_at TIMESTAMPTZ,
                              attempts INTEGER NOT NULL DEFAULT 0,
                              next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
                              last_error TEXT,

                              CONSTRAINT outbox_attempts_check CHECK (attempts >= 0),
                              CONSTRAINT outbox_entity_version_check CHECK (entity_version > 0)
);

CREATE INDEX outbox_unpublished_idx
    ON outbox_event (next_attempt_at, created_at)
    WHERE published_at IS NULL;

CREATE INDEX outbox_entity_idx
    ON outbox_event (entity_type, entity_id, entity_version);


CREATE TABLE processed_message (
                                   handler VARCHAR(100) NOT NULL,
                                   event_id TEXT NOT NULL REFERENCES outbox_event(id),
                                   processed_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

                                   PRIMARY KEY (handler, event_id)
);


CREATE TABLE notification (
                              id TEXT PRIMARY KEY,
                              user_id TEXT NOT NULL REFERENCES app_user(id),
                              event_id TEXT NOT NULL REFERENCES outbox_event(id),
                              type VARCHAR(100) NOT NULL,
                              payload JSONB NOT NULL,
                              created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
                              read_at TIMESTAMPTZ,

                              CONSTRAINT notification_user_event_type_unique
                                  UNIQUE (user_id, event_id, type)
);

CREATE INDEX notification_user_feed_idx
    ON notification (user_id, created_at DESC, id DESC);
