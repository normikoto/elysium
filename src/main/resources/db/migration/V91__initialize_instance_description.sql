-- Keep the saved timestamp when browser line endings are normalized.
UPDATE instance_description
SET text = replace(replace(text, chr(13) || chr(10), chr(10)), chr(13), chr(10))
WHERE strpos(text, chr(13)) > 0;

INSERT INTO instance_description (text) VALUES ('') ON CONFLICT (singleton) DO NOTHING;
