-- The servers whose public posts the bubble timeline lists along with this server's own. Unlike a domain block or allow,
-- each one is only that domain, not its subdomains.
CREATE TABLE bubble_domain
(
    id         UUID PRIMARY KEY,
    domain     TEXT        NOT NULL UNIQUE,
    created_at TIMESTAMPTZ NOT NULL
);
