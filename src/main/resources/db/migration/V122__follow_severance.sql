-- What a local account lost when a domain block or a suspension ended its follows, for the notification that tells it.
-- target_name is the blocked domain or the suspended account's address as it was then, so that this still says what
-- happened once the block or the account is gone.
CREATE TABLE follow_severance
(
    id              UUID PRIMARY KEY,
    account_id      UUID        NOT NULL REFERENCES actor (id) ON DELETE CASCADE,
    cause           TEXT        NOT NULL CHECK (cause IN ('domain_block', 'user_domain_block', 'account_suspension')),
    target_name     TEXT        NOT NULL,
    followers_count INTEGER     NOT NULL,
    following_count INTEGER     NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    announced       BOOLEAN     NOT NULL DEFAULT FALSE
);
CREATE INDEX follow_severance_account_idx ON follow_severance (account_id);

-- A server's follows are removed in batches, which add to one row until the cleanup is done and the account is told.
CREATE UNIQUE INDEX follow_severance_waiting_idx ON follow_severance (account_id, cause, target_name) WHERE NOT announced;

ALTER TABLE notification ADD COLUMN severance_id UUID REFERENCES follow_severance (id) ON DELETE CASCADE;
CREATE INDEX notification_severance_idx ON notification (severance_id) WHERE severance_id IS NOT NULL;
ALTER TABLE notification DROP CONSTRAINT notification_type_check;
ALTER TABLE notification ADD CONSTRAINT notification_type_check
    CHECK (type IN ('mention', 'follow', 'follow_request', 'favourite', 'reblog', 'quote', 'quoted_update',
                    'admin.report', 'poll', 'pleroma:emoji_reaction', 'move', 'pending.quote', 'update', 'status',
                    'severed_relationships'));
