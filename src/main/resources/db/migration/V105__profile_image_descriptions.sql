-- Alt text for a profile's images, as Mastodon's avatar_description and header_description and Akkoma's
-- background_image_description. An account on another server's comes from the name of its actor document's images.
ALTER TABLE profile
    ADD COLUMN avatar_description     TEXT,
    ADD COLUMN header_description     TEXT,
    ADD COLUMN background_description TEXT;
