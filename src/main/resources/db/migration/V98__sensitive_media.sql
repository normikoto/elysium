-- An account can have all its media marked sensitive, as Mastodon's source[sensitive] does. Unlike Mastodon, the server
-- enforces it rather than leaving it to clients, so that it holds whichever client posts.
ALTER TABLE posting_default ADD COLUMN sensitive BOOLEAN NOT NULL DEFAULT false;

-- When an admin had the account's media marked sensitive, or null if they haven't, as Mastodon's sensitized accounts.
-- It applies to remote accounts too, whose incoming media gets marked.
ALTER TABLE actor ADD COLUMN sensitized_at TIMESTAMPTZ;
