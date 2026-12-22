-- When a local account's block ends, or null if it doesn't. A remote actor's block never has one, since its server sends an
-- Undo instead. An expired block is ignored until it's removed, which is when its own Undo is sent.
ALTER TABLE account_block ADD COLUMN expires_at TIMESTAMPTZ;
CREATE INDEX account_block_expires_at_idx ON account_block (expires_at) WHERE expires_at IS NOT NULL;
