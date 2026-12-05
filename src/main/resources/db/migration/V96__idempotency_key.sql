-- The Idempotency-Key that a client sent when posting a status, so that a retry gets what the first request made rather
-- than posting it twice. Mastodon keeps them for an hour, and so does this, after which a cleanup job removes them.
CREATE TABLE idempotency_key
(
    actor_id   UUID        NOT NULL REFERENCES actor (id) ON DELETE CASCADE,
    -- SHA-256 of the key, since a key can be as long as a header, which is longer than an index entry can be.
    key_hash   BYTEA       NOT NULL,
    -- The status or scheduled status that the key made. It's only null inside the transaction that's making it, since
    -- the key is claimed first, so that a concurrent request with the same key waits for that transaction to commit.
    -- It isn't a foreign key, as either table can have it, and a retry after it's gone gets 404, as on Mastodon.
    target_id  UUID,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (actor_id, key_hash)
);

CREATE INDEX idempotency_key_created_idx ON idempotency_key (created_at);
