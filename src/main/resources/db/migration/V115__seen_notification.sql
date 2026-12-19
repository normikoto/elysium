-- Pleroma clients mark a notification as seen on its own when it's clicked, which can be past the notifications marker.
-- The marker still decides for everything at or before it, so this only matters for notifications after it.
ALTER TABLE notification ADD COLUMN seen BOOLEAN NOT NULL DEFAULT FALSE;
