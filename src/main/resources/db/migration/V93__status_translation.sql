-- A status's text in languages other than its own, which stays in status. Each edit replaces them, so status_edit doesn't
-- keep them.
CREATE TABLE status_translation
(
    status_id    UUID NOT NULL REFERENCES status (id) ON DELETE CASCADE,
    language     TEXT NOT NULL,
    text         TEXT NOT NULL,
    content      TEXT NOT NULL,
    spoiler_text TEXT NOT NULL DEFAULT '',
    -- Ordered as the author or the remote note gave them, which is the order they're sent in.
    position     INT  NOT NULL,
    PRIMARY KEY (status_id, language)
);

-- When a remote status's translations were last replaced, going by its server's updated. Updates can arrive out of order,
-- and one that changes only translations doesn't move edited_at, since it doesn't show as an edit.
ALTER TABLE status ADD COLUMN translations_updated_at TIMESTAMPTZ;
