-- Ознака ресурсів, отриманих із Web Backend.

ALTER TABLE locker_cells
ADD COLUMN web_managed boolean NOT NULL DEFAULT false;
