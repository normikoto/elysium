-- Folders are as private as the bookmarks in them. A custom emoji is kept as its shortcode in colons rather than as a
-- reference, so that a folder outlives an emoji that an admin removes.
CREATE TABLE bookmark_folder
(
    id         UUID PRIMARY KEY,
    actor_id   UUID        NOT NULL REFERENCES actor (id) ON DELETE CASCADE,
    name       TEXT        NOT NULL,
    emoji      TEXT,
    created_at TIMESTAMPTZ NOT NULL,
    UNIQUE (actor_id, name)
);

-- Deleting a folder keeps its bookmarks.
ALTER TABLE status_bookmark ADD COLUMN folder_id UUID REFERENCES bookmark_folder (id) ON DELETE SET NULL;
CREATE INDEX status_bookmark_folder_idx ON status_bookmark (folder_id, id DESC) WHERE folder_id IS NOT NULL;
