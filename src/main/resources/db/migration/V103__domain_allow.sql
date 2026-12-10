-- The servers an admin lets this one federate with, which only matter while allowlist mode is on. An allow on a domain
-- covers its subdomains, as a block does.
CREATE TABLE domain_allow
(
    id         UUID PRIMARY KEY,
    domain     TEXT        NOT NULL UNIQUE,
    created_at TIMESTAMPTZ NOT NULL
);

-- One row, so that SQL that hides servers can read whether allowlist mode is on.
CREATE TABLE allowlist_mode
(
    singleton  BOOLEAN PRIMARY KEY DEFAULT true CHECK (singleton),
    enabled    BOOLEAN     NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);

INSERT INTO allowlist_mode (enabled) VALUES (false);
