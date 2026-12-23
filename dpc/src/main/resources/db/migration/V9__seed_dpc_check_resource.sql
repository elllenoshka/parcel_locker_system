-- Тестовий ресурс для перевірки DPC API.
-- Велика місткість дозволяє виконувати
-- навантажувальні тести без вичерпання ресурсу.

INSERT INTO locker_cells (locker_id, size, total, used)
VALUES ('locker-check', 'M', 100000, 0)
    ON CONFLICT (locker_id, size) DO NOTHING;