-- The server's name, short description, icon, and thumbnail, which admins set. The table always has its one row, so
-- that a change can lock it even while nothing is set, and the primary key's check keeps it to one. An empty name or
-- short description means the domain, or an excerpt of the extended description, is shown instead. The image names
-- are files in the media directory.
CREATE TABLE instance_branding
(
    singleton             BOOLEAN PRIMARY KEY DEFAULT true CHECK (singleton),
    name                  TEXT NOT NULL DEFAULT '',
    short_description     TEXT NOT NULL DEFAULT '',
    icon_name             TEXT,
    icon_static_name      TEXT,
    thumbnail_name        TEXT,
    thumbnail_static_name TEXT,
    updated_at            TIMESTAMPTZ,
    CHECK ((icon_name IS NULL) = (icon_static_name IS NULL)),
    CHECK ((thumbnail_name IS NULL) = (thumbnail_static_name IS NULL))
);

INSERT INTO instance_branding DEFAULT VALUES;
