-- The settings that apps keep with an account, as Pleroma's pleroma_settings_store: an object with one value for each app,
-- which only the app understands. It's JSON rather than JSONB, which refuses the \u0000 that a string in it can have.
CREATE TABLE app_settings
(
    actor_id UUID PRIMARY KEY REFERENCES actor (id) ON DELETE CASCADE,
    settings JSON NOT NULL
);
