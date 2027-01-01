-- What staff told a local account when they acted on it, or as a plain warning. status_ids has no foreign key, because a
-- warning about removed statuses still names them, and status_published_at tells the owner which one is meant once it's gone.
CREATE TABLE account_warning
(
    id                  UUID PRIMARY KEY,
    target_id           UUID        NOT NULL REFERENCES actor (id) ON DELETE CASCADE,
    issued_by           UUID REFERENCES actor (id) ON DELETE SET NULL,
    action              TEXT        NOT NULL
        CHECK (action IN ('none', 'disable', 'delete_statuses', 'sensitive', 'silence', 'suspend')),
    text                TEXT        NOT NULL DEFAULT '',
    status_ids          UUID[],
    status_published_at TIMESTAMPTZ,
    report_id           UUID REFERENCES report (id) ON DELETE SET NULL,
    created_at          TIMESTAMPTZ NOT NULL
);
CREATE INDEX account_warning_target_idx ON account_warning (target_id);
CREATE INDEX account_warning_issued_by_idx ON account_warning (issued_by) WHERE issued_by IS NOT NULL;
CREATE INDEX account_warning_report_idx ON account_warning (report_id) WHERE report_id IS NOT NULL;

-- One appeal for each warning, as on Mastodon. It waits for staff until decided_at is set.
CREATE TABLE warning_appeal
(
    warning_id UUID PRIMARY KEY REFERENCES account_warning (id) ON DELETE CASCADE,
    text       TEXT        NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    approved   BOOLEAN,
    decided_by UUID REFERENCES actor (id) ON DELETE SET NULL,
    decided_at TIMESTAMPTZ,
    CHECK ((approved IS NULL) = (decided_at IS NULL))
);
CREATE INDEX warning_appeal_waiting_idx ON warning_appeal (created_at) WHERE decided_at IS NULL;
CREATE INDEX warning_appeal_decided_by_idx ON warning_appeal (decided_by) WHERE decided_by IS NOT NULL;

-- The emailed link to a warning, for an account that can't log in to appeal.
CREATE TABLE warning_link
(
    warning_id UUID PRIMARY KEY REFERENCES account_warning (id) ON DELETE CASCADE,
    token_hash TEXT        NOT NULL UNIQUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

ALTER TABLE notification ADD COLUMN warning_id UUID REFERENCES account_warning (id) ON DELETE CASCADE;
CREATE INDEX notification_warning_idx ON notification (warning_id) WHERE warning_id IS NOT NULL;
ALTER TABLE notification DROP CONSTRAINT notification_type_check;
ALTER TABLE notification ADD CONSTRAINT notification_type_check
    CHECK (type IN ('mention', 'follow', 'follow_request', 'favourite', 'reblog', 'quote', 'quoted_update',
                    'admin.report', 'poll', 'pleroma:emoji_reaction', 'move', 'pending.quote', 'update', 'status',
                    'severed_relationships', 'moderation_warning'));
