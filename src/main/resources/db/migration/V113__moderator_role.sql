-- Which permissions each role has is decided in code, by auth.Role, so the database only needs to know the names.
ALTER TABLE account_credential DROP CONSTRAINT account_credential_role_check;
ALTER TABLE account_credential
    ADD CONSTRAINT account_credential_role_check CHECK (role IN ('USER', 'MODERATOR', 'ADMIN'));
