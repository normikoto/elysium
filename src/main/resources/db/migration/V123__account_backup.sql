-- A local account's backups. The archive is in the media directory's backups folder, named after the ID, while the state is
-- complete. An expired one has no archive, and is only kept to say when the account can make another. processed_number
-- counts the posts written so far. finished_at is null until it's complete or has failed.
CREATE TABLE account_backup
(
    id               UUID PRIMARY KEY,
    account_id       UUID        NOT NULL REFERENCES actor (id) ON DELETE CASCADE,
    state            TEXT        NOT NULL CHECK (state IN ('pending', 'running', 'complete', 'failed', 'expired')),
    processed_number INTEGER     NOT NULL DEFAULT 0,
    file_size        BIGINT      NOT NULL DEFAULT 0,
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    finished_at      TIMESTAMPTZ
);

CREATE INDEX account_backup_account_idx ON account_backup (account_id);
CREATE UNIQUE INDEX account_backup_unfinished_idx ON account_backup (account_id) WHERE state IN ('pending', 'running');
