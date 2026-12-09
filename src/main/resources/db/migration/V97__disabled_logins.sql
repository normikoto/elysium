-- An admin can stop someone logging in without suspending their account, which stays public and keeps federating, as
-- Mastodon's disabled accounts do. Only local accounts have credentials, so only they can be disabled.
ALTER TABLE account_credential ADD COLUMN disabled_at timestamptz;
