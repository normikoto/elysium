-- The activitypub module became the federation module, since it also serves WebFinger and NodeInfo.
--
-- Event publications are stored with the names of their event's class and their listener's method, so ones that hadn't
-- completed would otherwise never be retried, since neither name exists any more.
UPDATE event_publication
SET listener_id = replace(listener_id, 'dev.biribiri.elysium.activitypub.', 'dev.biribiri.elysium.federation.'),
    event_type  = replace(event_type, 'dev.biribiri.elysium.activitypub.', 'dev.biribiri.elysium.federation.');
