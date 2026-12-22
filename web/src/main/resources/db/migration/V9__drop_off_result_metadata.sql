ALTER TABLE processed_message
    ADD COLUMN event_type TEXT,
    ADD COLUMN drop_id TEXT,
    ADD COLUMN parcel_id TEXT,
    ADD COLUMN locker_id TEXT,
    ADD COLUMN cell_size TEXT,
    ADD COLUMN reason_code TEXT,
    ADD COLUMN disposition TEXT;

CREATE INDEX processed_message_drop_id_idx
    ON processed_message (drop_id, processed_at)
    WHERE handler = 'drop-off-result';

CREATE INDEX processed_message_parcel_id_idx
    ON processed_message (parcel_id, processed_at)
    WHERE handler = 'drop-off-result';
