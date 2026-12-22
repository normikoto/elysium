-- Addresses that admins keep off this server, or keep from signing up, as Mastodon's IP blocks do.
CREATE TABLE ip_block
(
    id         UUID PRIMARY KEY,
    ip         CIDR        NOT NULL UNIQUE,
    severity   TEXT        NOT NULL CHECK (severity IN ('sign_up_requires_approval', 'sign_up_block', 'no_access')),
    comment    TEXT        NOT NULL DEFAULT '',
    created_at TIMESTAMPTZ NOT NULL,
    -- Null for one that lasts until it's removed.
    expires_at TIMESTAMPTZ
);

-- A block can make an invited sign-up wait for an admin too, and an invite doesn't need an email address. Without an
-- address there's nothing to confirm, so such a sign-up only ever waits for the admin.
ALTER TABLE pending_sign_up
    ALTER COLUMN email DROP NOT NULL,
    ADD CONSTRAINT pending_sign_up_email_to_confirm CHECK (email IS NOT NULL OR verified_at IS NOT NULL),
    -- Used an invite, so it can be confirmed even while sign-ups without one are closed.
    ADD COLUMN invited BOOLEAN NOT NULL DEFAULT false,
    -- Came from an address whose sign-ups need approval, whatever the registration mode. It's kept here because the block
    -- can be gone, or the address different, by the time the link is opened.
    ADD COLUMN requires_approval BOOLEAN NOT NULL DEFAULT false;
