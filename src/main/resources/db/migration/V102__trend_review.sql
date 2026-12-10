-- Admins' decisions on whether a tag, link, or status may trend. Without a row, elysium.trends.review-required decides.
-- Tags and links are keyed as status_tag and status_link store them, since neither has a table of its own. Their
-- decisions say nothing about any actor, so they're kept when accounts or servers are removed. A status's decision goes
-- with the status.
CREATE TABLE tag_trend_review
(
    name        TEXT PRIMARY KEY,
    trendable   BOOLEAN     NOT NULL,
    reviewed_at TIMESTAMPTZ NOT NULL
);

CREATE TABLE link_trend_review
(
    url         TEXT PRIMARY KEY,
    trendable   BOOLEAN     NOT NULL,
    reviewed_at TIMESTAMPTZ NOT NULL
);

CREATE TABLE status_trend_review
(
    status_id   UUID PRIMARY KEY REFERENCES status (id) ON DELETE CASCADE,
    trendable   BOOLEAN     NOT NULL,
    reviewed_at TIMESTAMPTZ NOT NULL
);
