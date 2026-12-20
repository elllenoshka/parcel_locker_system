ALTER TABLE notification ADD COLUMN position BIGINT;

WITH ranked AS (
    SELECT id, row_number() OVER (
        PARTITION BY user_id ORDER BY created_at, id
    ) AS position
    FROM notification
)
UPDATE notification n
SET position = ranked.position
FROM ranked
WHERE n.id = ranked.id;

ALTER TABLE notification
    ALTER COLUMN position SET NOT NULL,
    ADD CONSTRAINT notification_position_positive CHECK (position > 0),
    ADD CONSTRAINT notification_user_position_unique UNIQUE (user_id, position);

-- The unique constraint's btree index also supports history reads by user and position.
CREATE TABLE notification_position_counter (
    user_id TEXT PRIMARY KEY REFERENCES app_user(id),
    last_position BIGINT NOT NULL CHECK (last_position > 0)
);

INSERT INTO notification_position_counter (user_id, last_position)
SELECT user_id, max(position)
FROM notification
GROUP BY user_id;

-- Pending notification events must refer to a stored notification and an object payload.
DO $$
BEGIN
    IF EXISTS (
        SELECT 1
        FROM outbox_event e
        LEFT JOIN notification n ON n.id = e.entity_id
        WHERE e.event_type = 'notification.created'
          AND e.published_at IS NULL
          AND (e.entity_type <> 'notification' OR n.id IS NULL
               OR jsonb_typeof(e.payload) <> 'object'
               OR e.payload ->> 'notificationId' IS DISTINCT FROM n.id
               OR e.payload ->> 'userId' IS DISTINCT FROM n.user_id)
    ) THEN
        RAISE EXCEPTION 'Pending notification outbox event does not match a notification';
    END IF;
END $$;

UPDATE outbox_event e
SET payload = jsonb_set(e.payload, '{position}', to_jsonb(n.position), true)
FROM notification n
WHERE e.event_type = 'notification.created'
  AND e.published_at IS NULL
  AND e.entity_type = 'notification'
  AND e.entity_id = n.id;
