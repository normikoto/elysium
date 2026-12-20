-- An account's settings for all of its push subscriptions, which Pleroma keeps with the account rather than with each
-- one. An account without a row has the defaults.
CREATE TABLE push_setting
(
    account_id    UUID PRIMARY KEY REFERENCES actor (id) ON DELETE CASCADE,
    -- Whether messages leave out who sent a notification and what it says, so a locked phone doesn't show them
    hide_contents BOOLEAN NOT NULL
);
