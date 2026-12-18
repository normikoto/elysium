-- A link emailed to reset a forgotten password. An account has at most one, and asking again replaces it.
CREATE TABLE password_reset
(
    actor_id   UUID PRIMARY KEY REFERENCES account_credential (actor_id) ON DELETE CASCADE,
    -- Only a hash, so that reading the database doesn't give anyone a working link.
    token_hash TEXT        NOT NULL UNIQUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
