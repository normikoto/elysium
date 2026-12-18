-- An address that an invited account gave when signing up. It stays here, holding on to the address, until its link is
-- opened, and only then moves to account_credential. It's removed when the link expires, as an unconfirmed sign-up is.
CREATE TABLE unconfirmed_email
(
    -- Deferred, since the address is held in the transaction that creates the account, before its credential exists.
    actor_id   UUID PRIMARY KEY REFERENCES account_credential (actor_id) ON DELETE CASCADE DEFERRABLE INITIALLY DEFERRED,
    email      TEXT        NOT NULL,
    -- Only a hash, so that reading the database doesn't give anyone a working link.
    token_hash TEXT        NOT NULL UNIQUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX unconfirmed_email_email ON unconfirmed_email (lower(email));
