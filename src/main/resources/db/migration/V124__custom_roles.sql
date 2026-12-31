-- Roles become data, so that admins can add their own. Which permissions exist is still decided in code, by
-- auth.Permission, and one that code no longer knows is ignored. The admin role always has every permission, so its own
-- aren't stored. The built-in IDs are what the API has always returned for them.
CREATE TABLE account_role (
    id          TEXT        PRIMARY KEY,
    name        TEXT        NOT NULL,
    color       TEXT        NOT NULL DEFAULT '' CHECK (color ~ '^(#[0-9a-f]{6})?$'),
    position    INTEGER     NOT NULL CHECK (CASE WHEN id = 'admin' THEN position = 100 ELSE position BETWEEN 1 AND 99 END),
    badge       BOOLEAN     NOT NULL DEFAULT true,
    permissions TEXT[]      NOT NULL DEFAULT '{}',
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX account_role_name_idx ON account_role (lower(name));

INSERT INTO account_role (id, name, position, permissions)
VALUES ('admin', 'Admin', 100, '{}'),
       ('moderator', 'Moderator', 10, '{MANAGE_REPORTS,MANAGE_USERS,MANAGE_TAXONOMIES,VIEW_DASHBOARD}');

-- Null for a regular user, which is also what deleting a role makes its accounts.
ALTER TABLE account_credential
    ADD COLUMN role_id TEXT REFERENCES account_role (id) ON DELETE SET NULL;

UPDATE account_credential SET role_id = lower(role) WHERE role <> 'USER';

ALTER TABLE account_credential DROP COLUMN role;

CREATE INDEX account_credential_role_id_idx ON account_credential (role_id) WHERE role_id IS NOT NULL;
