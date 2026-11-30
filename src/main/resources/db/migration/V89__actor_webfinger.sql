ALTER TABLE actor ADD COLUMN webfinger TEXT;

CREATE INDEX actor_webfinger_idx ON actor (lower(webfinger)) WHERE NOT is_local;
