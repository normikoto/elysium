-- The visibility of an account's new statuses and boosts when its client doesn't say, as Mastodon's source[privacy].
-- Direct can't be the default, as on Mastodon, since a boost can't be direct.
ALTER TABLE posting_default
    ADD COLUMN visibility TEXT NOT NULL DEFAULT 'public' CHECK (visibility IN ('public', 'unlisted', 'private'));
