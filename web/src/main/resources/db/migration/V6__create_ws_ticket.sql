CREATE TABLE ws_ticket (
                           token_hash CHAR(64) PRIMARY KEY,
                           user_id TEXT NOT NULL REFERENCES app_user(id),
                           session_id VARCHAR(100) NOT NULL,
                           created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
                           expires_at TIMESTAMPTZ NOT NULL,
                           consumed_at TIMESTAMPTZ,

                           CONSTRAINT ws_ticket_expiry_check
                               CHECK (expires_at > created_at),

                           CONSTRAINT ws_ticket_consumed_check
                               CHECK (consumed_at IS NULL OR consumed_at >= created_at)
);

CREATE INDEX ws_ticket_session_idx
    ON ws_ticket (session_id);

CREATE INDEX ws_ticket_expiry_idx
    ON ws_ticket (expires_at);
