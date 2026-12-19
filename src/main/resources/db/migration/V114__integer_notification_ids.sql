-- pleroma-fe reads notification IDs, and the cursors of notifications and bookmarks, as integers, so both are numbered
-- in the order they were made. The numbers are dense rather than time-based, since a JavaScript number only holds 53
-- bits exactly.
ALTER TABLE notification ADD COLUMN number BIGINT;
UPDATE notification n SET number = numbered.number
FROM (SELECT id, row_number() OVER (ORDER BY id) AS number FROM notification) numbered
WHERE n.id = numbered.id;

-- The home marker keeps holding a status's UUID, and the notifications marker now holds a number. A marker can point at
-- a notification that's gone, or at any UUID a client sent, so it becomes the newest notification at or before it,
-- which keeps the same notifications on each side of it.
ALTER TABLE marker ALTER COLUMN last_read_id TYPE TEXT USING last_read_id::text;
UPDATE marker m SET last_read_id = coalesce((SELECT n.number FROM notification n WHERE n.id <= CAST(m.last_read_id AS uuid)
                                             ORDER BY n.id DESC LIMIT 1), 0)::text
WHERE m.timeline = 'notifications';

-- Events and jobs still waiting to run name notifications by their UUIDs. Those whose notification is gone would only
-- find nothing, but would now fail to be read, so they're removed. With events deleted once they complete, every
-- publication here is waiting.
UPDATE event_publication e
SET serialized_event = jsonb_set(CAST(e.serialized_event AS jsonb), '{notificationId}', to_jsonb(n.number))::text
FROM notification n
WHERE e.event_type = 'dev.biribiri.elysium.notification.NotificationAdded'
  AND n.id::text = CAST(e.serialized_event AS jsonb) ->> 'notificationId';
DELETE FROM event_publication
WHERE event_type = 'dev.biribiri.elysium.notification.NotificationAdded'
  AND jsonb_typeof(CAST(serialized_event AS jsonb) -> 'notificationId') = 'string';

UPDATE scheduled_tasks t
SET task_data = convert_to(jsonb_set(CAST(convert_from(t.task_data, 'UTF8') AS jsonb), '{notificationId}',
                                     to_jsonb(n.number))::text, 'UTF8')
FROM notification n
WHERE t.task_name = 'push'
  AND n.id::text = CAST(convert_from(t.task_data, 'UTF8') AS jsonb) ->> 'notificationId';
DELETE FROM scheduled_tasks
WHERE task_name = 'push'
  AND jsonb_typeof(CAST(convert_from(task_data, 'UTF8') AS jsonb) -> 'notificationId') = 'string';

-- Dropping the old column drops its primary key and the indexes on it, which are made again on the new one.
ALTER TABLE notification DROP COLUMN id;
ALTER TABLE notification RENAME COLUMN number TO id;
ALTER TABLE notification ALTER COLUMN id SET NOT NULL;
ALTER TABLE notification ADD PRIMARY KEY (id);
CREATE INDEX notification_page_idx ON notification (recipient_id, id DESC) WHERE NOT dismissed;
CREATE INDEX notification_group_idx ON notification (recipient_id, group_key, id DESC) WHERE NOT dismissed;
CREATE INDEX notification_filtered_idx ON notification (recipient_id, sender_id, id DESC) WHERE filtered AND NOT dismissed;

-- Still the checkpoint that numbers are taken from under the notification lock, so that they're in the order of commits
-- and never go back, even once the newest notifications are removed.
ALTER TABLE notification_sequence ALTER COLUMN last_id TYPE BIGINT USING 0;
UPDATE notification_sequence SET last_id = (SELECT coalesce(max(id), 0) FROM notification);

-- A bookmark is only ever paged by its own account, so its order needs no lock: an identity is enough.
ALTER TABLE status_bookmark ADD COLUMN number BIGINT;
UPDATE status_bookmark b SET number = numbered.number
FROM (SELECT id, row_number() OVER (ORDER BY id) AS number FROM status_bookmark) numbered
WHERE b.id = numbered.id;
ALTER TABLE status_bookmark DROP COLUMN id;
ALTER TABLE status_bookmark RENAME COLUMN number TO id;
ALTER TABLE status_bookmark ALTER COLUMN id SET NOT NULL;
ALTER TABLE status_bookmark ALTER COLUMN id ADD GENERATED ALWAYS AS IDENTITY;
SELECT setval(pg_get_serial_sequence('status_bookmark', 'id'), coalesce(max(id), 0) + 1, false) FROM status_bookmark;
ALTER TABLE status_bookmark ADD PRIMARY KEY (id);
CREATE INDEX status_bookmark_page_idx ON status_bookmark (actor_id, id DESC);
