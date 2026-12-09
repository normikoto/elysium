-- How a local account wants statuses shown, as Mastodon's reading:expand:media and reading:expand:spoilers. Apps read
-- them from the preferences, and the server's pages follow them for the signed-in account. An account without a row
-- has Mastodon's defaults.
CREATE TABLE reading_preference
(
    actor_id        UUID PRIMARY KEY REFERENCES actor (id) ON DELETE CASCADE,
    expand_media    TEXT    NOT NULL DEFAULT 'default' CHECK (expand_media IN ('default', 'show_all', 'hide_all')),
    expand_spoilers BOOLEAN NOT NULL DEFAULT false
);
