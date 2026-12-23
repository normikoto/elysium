-- Email providers that admins refuse sign-ups from, as Mastodon's email domain blocks do.
CREATE TABLE email_domain_block
(
    id                  UUID PRIMARY KEY,
    domain              TEXT        NOT NULL UNIQUE,
    -- Makes sign-ups wait for an admin instead of refusing them.
    allow_with_approval BOOLEAN     NOT NULL DEFAULT false,
    created_at          TIMESTAMPTZ NOT NULL
);

-- Email addresses that can't be used, as Mastodon's canonical email blocks. Only a hash is kept, since a block can outlast
-- the account that had the address.
CREATE TABLE canonical_email_block
(
    id         UUID PRIMARY KEY,
    email_hash TEXT        NOT NULL UNIQUE,
    -- The suspended account whose address this is, so that ending the suspension can lift the block. Null for one that an
    -- admin added, or whose account has been deleted.
    actor_id   UUID REFERENCES actor (id),
    created_at TIMESTAMPTZ NOT NULL
);

CREATE INDEX canonical_email_block_actor ON canonical_email_block (actor_id) WHERE actor_id IS NOT NULL;
