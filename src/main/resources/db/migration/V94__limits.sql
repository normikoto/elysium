-- A block can also limit a server (silence), which hides its actors from whoever doesn't follow them, as Mastodon's
-- limits do.
ALTER TABLE domain_block DROP CONSTRAINT domain_block_severity_check;
ALTER TABLE domain_block
    ADD CONSTRAINT domain_block_severity_check CHECK (severity IN ('suspend', 'silence', 'noop'));

-- When an admin limited the account, or null if they haven't. A limit on its server counts too, and isn't copied here.
ALTER TABLE actor ADD COLUMN limited_at TIMESTAMPTZ;
