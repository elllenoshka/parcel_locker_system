ALTER TABLE processed_message
    DROP CONSTRAINT processed_message_event_id_fkey;

ALTER TABLE notification
    DROP CONSTRAINT notification_event_id_fkey;
