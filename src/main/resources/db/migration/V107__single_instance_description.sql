UPDATE instance_description
SET text = instance_branding.short_description, updated_at = clock_timestamp()
FROM instance_branding
WHERE instance_description.text = '' AND instance_branding.short_description <> '';

ALTER TABLE instance_branding DROP COLUMN short_description;
