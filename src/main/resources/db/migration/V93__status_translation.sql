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
