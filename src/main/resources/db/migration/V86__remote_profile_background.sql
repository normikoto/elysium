-- Backgrounds now federate, as Sharkey's and Akkoma's backgroundUrl, so an account on another server's profile can have
-- one too. It's downloaded, linked to, and removed after elysium.attachments.remote-cache-retention as its header is.
ALTER TABLE profile
    ADD COLUMN background_remote_url     TEXT,
    ADD COLUMN background_cache_given_up BOOLEAN NOT NULL DEFAULT false,
    ADD COLUMN background_cached_at      TIMESTAMPTZ;

CREATE INDEX profile_background_cached_idx ON profile (background_cached_at)
    WHERE note_html IS NOT NULL AND background IS NOT NULL;
