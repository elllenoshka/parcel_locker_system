-- Stable demo resource used by the teacher's DPC checker (checks.yaml).
-- A large capacity allows the checker to submit a load without exhausting the resource.
INSERT INTO locker_cells (locker_id, size, total, used)
VALUES ('locker-check', 'M', 100000, 0)
ON CONFLICT (locker_id, size) DO NOTHING;
