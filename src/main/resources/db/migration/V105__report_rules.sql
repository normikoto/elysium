-- Reports can cite the server's rules, as Mastodon's do when their category is violation. A rule that's deleted is kept,
-- marked with deleted_at, so that the reports citing it still say what was broken. Only rules that haven't been deleted
-- are listed, ordered, or cited by new reports.
ALTER TABLE report DROP CONSTRAINT report_category_check;
ALTER TABLE report ADD CONSTRAINT report_category_check
    CHECK (category IN ('spam', 'legal', 'violation', 'other'));

ALTER TABLE instance_rule ADD COLUMN deleted_at TIMESTAMPTZ;

CREATE TABLE report_rule
(
    report_id UUID NOT NULL REFERENCES report (id) ON DELETE CASCADE,
    rule_id   UUID NOT NULL REFERENCES instance_rule (id),
    PRIMARY KEY (report_id, rule_id)
);
CREATE INDEX report_rule_rule_idx ON report_rule (rule_id);
