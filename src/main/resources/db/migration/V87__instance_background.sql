-- The server's background, which admins set and pleroma-fe shows behind everything. The table always has its one row,
-- so that a change can lock it even while there's no background, and the primary key's check keeps it to one.
-- image_name and static_name are files in the media directory.
CREATE TABLE instance_background
(
    singleton   BOOLEAN PRIMARY KEY DEFAULT true CHECK (singleton),
    image_name  TEXT,
    static_name TEXT,
    updated_at  TIMESTAMPTZ,
    CHECK ((image_name IS NULL) = (static_name IS NULL))
);

INSERT INTO instance_background DEFAULT VALUES;
