CREATE TABLE instance_description
(
    singleton  BOOLEAN PRIMARY KEY DEFAULT true CHECK (singleton),
    text       TEXT NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);
