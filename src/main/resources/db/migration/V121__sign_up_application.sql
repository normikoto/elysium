-- The app that signed an account up, for the admin API's count of where sign-ups come from. Null is the website or the
-- command line, an app that's been removed since, or a sign-up from before this was recorded.
ALTER TABLE pending_sign_up
    ADD COLUMN application_id VARCHAR(100) REFERENCES oauth2_registered_client (id) ON DELETE SET NULL;
ALTER TABLE account_credential
    ADD COLUMN application_id VARCHAR(100) REFERENCES oauth2_registered_client (id) ON DELETE SET NULL;

-- Unused apps are removed regularly, and each removal looks for the accounts that name the app.
CREATE INDEX account_credential_application_idx ON account_credential (application_id) WHERE application_id IS NOT NULL;
