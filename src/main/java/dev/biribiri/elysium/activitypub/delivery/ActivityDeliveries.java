package dev.biribiri.elysium.activitypub.delivery;

import com.github.kagkarlsson.scheduler.SchedulerClient;
import com.github.kagkarlsson.scheduler.task.TaskDescriptor;
import dev.biribiri.elysium.activitypub.proof.ActivityProofs;
import dev.biribiri.elysium.jobs.Jobs;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.moderation.DomainBlocks;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Lazy;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.sql.Types;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Queues activities for sending to other servers, with one job for each inbox so that a failing server can't hold up the
 * others.
 */
@Service
public class ActivityDeliveries {

    static final TaskDescriptor<DeliveryJob> TASK = TaskDescriptor.of("activity-delivery", DeliveryJob.class);

    private final JdbcClient jdbc;
    private final SchedulerClient scheduler;
    private final DomainBlocks blocks;
    private final ActorService actors;
    private final ActivityProofs proofs;

    /**
     * @param scheduler lazy because the scheduler needs every task, and tasks need handlers, which queue activities here
     */
    ActivityDeliveries(
            JdbcClient jdbc, @Lazy SchedulerClient scheduler, DomainBlocks blocks, ActorService actors, ActivityProofs proofs) {
        this.actors = actors;
        this.proofs = proofs;
        this.jdbc = jdbc;
        this.scheduler = scheduler;
        this.blocks = blocks;
    }

    /**
     * Queues an activity, as part of the transaction making the change that caused it, so that one can't be saved without
     * the other. Doing this again for the same activity and inbox has no effect, as long as the first job is still queued,
     * so a listener that runs again after a crash is safe.
     *
     * @param inboxes where to send it. To have followers on a server share one delivery, pass its shared inbox for them.
     * @throws org.springframework.transaction.IllegalTransactionStateException if there's no transaction
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueue(OutboundActivity activity, Collection<URI> inboxes) {
        queue(activity, inboxes, null, null);
    }

    /**
     * Queues an activity to be sent again, as a new try for each inbox, for when something has asked for it again. A job from
     * an earlier try may have given up and been set aside, and queuing the same job wouldn't replace it. Doing this again
     * for the same try has no effect, so a listener that runs again after a crash is safe. Otherwise this is like
     * {@link #enqueue(OutboundActivity, Collection)}.
     *
     * @param attempt what identifies this try
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueue(OutboundActivity activity, Collection<URI> inboxes, String attempt) {
        queue(activity, inboxes, null, null, attempt);
    }

    /**
     * Queues an activity that shouldn't overtake one that's been {@linkplain #cancel cancelled}, as a {@code Delete} shouldn't
     * overtake its {@code Create}. Cancelling can't stop a request in progress, so each job waits while one of the cancelled
     * activity's jobs is running for its host. Otherwise this is like {@link #enqueue(OutboundActivity, Collection)}.
     *
     * <p>Cancel in the same transaction. A job that isn't running by the time these can see the cancel can't send anything.
     *
     * @param cancelledActivityId the activity to stay behind
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueueAfter(OutboundActivity activity, Collection<URI> inboxes, String cancelledActivityId) {
        queue(activity, inboxes, cancelledActivityId, null);
    }

    /**
     * Like {@link #enqueueAfter(OutboundActivity, Collection, String)}, but also stays behind each activity whose ID starts
     * with this, as a status's {@code Delete} shouldn't overtake its {@code Update}s, which
     * {@link #cancelStartingWith} cancels.
     *
     * @param cancelledActivityIdPrefix what the IDs of the other activities to stay behind start with
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueueAfter(
            OutboundActivity activity, Collection<URI> inboxes, String cancelledActivityId, String cancelledActivityIdPrefix) {
        queue(activity, inboxes, cancelledActivityId, cancelledActivityIdPrefix);
    }

    private void queue(
            OutboundActivity activity, Collection<URI> inboxes, @Nullable String staysBehind, @Nullable String staysBehindPrefix,
            String... extraIdParts) {
        var allowed = allowed(inboxes);
        if (allowed.isEmpty()) {
            return;
        }
        store(activity);
        var now = Instant.now();
        for (var inbox : allowed) {
            var job = new DeliveryJob(activity.id(), inbox.toString(), now, staysBehind, staysBehindPrefix, null);
            var idParts = Stream.concat(Stream.of(job.activityId(), job.inbox()), Stream.of(extraIdParts))
                    .toArray(String[]::new);
            Jobs.schedule(scheduler, TASK, job, idParts);
        }
    }

    /**
     * Leaves out inboxes on blocked servers, and those of suspended actors. One with no host stays in, so that its job fails where an admin can see it.
     */
    private Set<URI> allowed(Collection<URI> inboxes) {
        var blocked = blocks.blockedHosts(inboxes.stream().map(URI::getHost).toList());
        var allowed = new LinkedHashSet<>(inboxes);
        allowed.removeIf(inbox -> inbox.getHost() != null && blocked.contains(inbox.getHost()));
        allowed.removeAll(actors.suspendedInboxes(allowed));
        return allowed;
    }

    /**
     * The proof is added here, so that every activity gets one, and it's stored with the body it covers. A repeat keeps
     * the body that was stored first.
     */
    private void store(OutboundActivity activity) {
        jdbc.sql("""
                        INSERT INTO outbound_activity (activity_id, actor_id, body, while_suspended)
                        VALUES (:id, :actorId, :body, :whileSuspended)
                        ON CONFLICT (activity_id) DO UPDATE SET created_at = now()
                        """)
                .param("id", activity.id())
                .param("actorId", activity.actorId(), Types.OTHER)
                .param("body", proofs.sign(activity.body(), activity.actorId()))
                .param("whileSuspended", activity.whileSuspended().name())
                .update();
    }

    /**
     * Whether an activity is still waiting to be sent to an inbox, or failing there, rather than delivered or given up on.
     */
    public boolean isQueued(String activityId, URI inbox) {
        return Jobs.isQueued(scheduler, TASK, activityId, inbox.toString());
    }

    /**
     * Stops any further sending of an activity, so that a status deleted soon after it was posted isn't then delivered.
     * Its jobs finish without sending the next time they run and get a slot for their host.
     */
    public void cancel(String activityId) {
        jdbc.sql("DELETE FROM outbound_activity WHERE activity_id = :id").param("id", activityId).update();
    }

    /**
     * Stops any further sending of every activity whose ID starts with this, such as each edit's {@code Update} of a status
     * that's been deleted.
     */
    public void cancelStartingWith(String activityIdPrefix) {
        if (activityIdPrefix.isEmpty()) {
            throw new IllegalArgumentException("The prefix can't be empty");
        }
        // A range, rather than starts_with or LIKE, so that it can use the index in a prepared statement's generic plan. Every
        // ID that starts with the prefix sorts before the prefix with its last character increased, when comparing bytes.
        var last = activityIdPrefix.length() - 1;
        var after = activityIdPrefix.substring(0, last) + (char) (activityIdPrefix.charAt(last) + 1);
        jdbc.sql("""
                        DELETE FROM outbound_activity
                        WHERE activity_id COLLATE "C" >= :prefix AND activity_id COLLATE "C" < :after
                        """)
                .param("prefix", activityIdPrefix)
                .param("after", after)
                .update();
    }

    /**
     * Changes what an activity says, for the deliveries that haven't been sent yet, which read it when they send. A
     * status's {@code Create} then carries its latest edit, since a server that doesn't have the status yet can ignore the
     * {@code Update}, as Mastodon does. Does nothing if the activity isn't queued any more. The new body gets a proof of
     * its own, from the same actor.
     */
    public void replaceBody(String activityId, String body) {
        var stored = jdbc.sql("SELECT actor_id FROM outbound_activity WHERE activity_id = :id")
                .param("id", activityId)
                .query((row, n) -> Optional.ofNullable(row.getObject("actor_id", UUID.class)))
                .optional();
        if (stored.isEmpty()) {
            return;
        }
        jdbc.sql("UPDATE outbound_activity SET body = :body WHERE activity_id = :id")
                .param("id", activityId)
                .param("body", proofs.sign(body, stored.get().orElse(null)))
                .update();
    }

    /**
     * Stops any further sending of an actor's activities, and removes what they said, for when the actor has been deleted.
     *
     * @param keptId the activity that says so, because a listener that runs again mustn't cancel its own
     */
    public void cancelAllBy(UUID actorId, String keptId) {
        jdbc.sql("DELETE FROM outbound_activity WHERE actor_id = :actorId AND activity_id <> :keptId")
                .param("actorId", actorId)
                .param("keptId", keptId)
                .update();
    }
}
