-- The language of an account's new statuses when its client doesn't say, as Mastodon's source[language]. Null for none,
-- which leaves such statuses without a language.
ALTER TABLE posting_default ADD COLUMN language TEXT;
