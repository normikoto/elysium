-- The URI of what each earlier version quoted, or null if it quoted nothing or is from before this. Only the URI, since a
-- quote's approval is kept in status_quote, and a version shows its quote only while the status still quotes the same.
ALTER TABLE status_edit ADD COLUMN quoted_uri TEXT;
