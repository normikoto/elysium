-- Who can see the accounts an account endorses. By default that's whoever can see who it follows, since only followed
-- accounts can be endorsed, and endorsements could only be seen by their owner before this.
ALTER TABLE local_account
    ADD COLUMN endorsement_visibility TEXT NOT NULL DEFAULT 'same_as_follows'
        CHECK (endorsement_visibility IN ('same_as_follows', 'show', 'hide'));
