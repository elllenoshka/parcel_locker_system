CREATE FUNCTION enqueue_drop_off_result()
RETURNS trigger
LANGUAGE plpgsql
AS $$
DECLARE
    result_type text;
    result_payload jsonb;
    reason_code text;
BEGIN
    IF OLD.state IN ('done', 'failed', 'rejected') THEN
        RAISE EXCEPTION 'Drop-off % already has a final state: %',
            OLD.drop_id, OLD.state
            USING ERRCODE = '23514';
    END IF;

    CASE NEW.state
        WHEN 'done' THEN
            result_type := 'drop_off.completed';
        WHEN 'failed' THEN
            result_type := 'drop_off.failed';
            reason_code := 'INTERNAL_ERROR';
        WHEN 'rejected' THEN
            result_type := 'drop_off.rejected';
            reason_code := CASE NEW.reason
                WHEN 'no free cells' THEN 'NO_FREE_CELLS'
                WHEN 'invalid coordinator generation' THEN 'STALE_COORDINATOR'
                ELSE 'REJECTED'
            END;
        ELSE
            RETURN NEW;
    END CASE;

    result_payload := jsonb_build_object(
        'dropId', NEW.drop_id,
        'parcelId', NEW.parcel_id,
        'lockerId', NEW.locker_id,
        'cellSize', NEW.size
    );

    IF reason_code IS NOT NULL THEN
        result_payload := result_payload
            || jsonb_build_object('reasonCode', reason_code);
    END IF;

    INSERT INTO drop_off_outbox (drop_id, event_id, event_type, payload)
    VALUES (NEW.drop_id, gen_random_uuid(), result_type, result_payload);

    RETURN NEW;
END;
$$;

CREATE TRIGGER enqueue_drop_off_result_on_state_change
AFTER UPDATE OF state ON drop_offs
FOR EACH ROW
WHEN (OLD.state IS DISTINCT FROM NEW.state)
EXECUTE FUNCTION enqueue_drop_off_result();
