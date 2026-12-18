-- Whether the account shows its role as a badge on its profile. Off until its user turns it on, since it tells everyone
-- who runs the server. It's kept whatever the role is, and only shows anything while the account is an admin.
ALTER TABLE account_credential
    ADD COLUMN show_role BOOLEAN NOT NULL DEFAULT false;
