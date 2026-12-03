package dev.biribiri.elysium.federation.inbound;

import com.github.kagkarlsson.scheduler.SchedulerClient;
import com.github.kagkarlsson.scheduler.task.CompletionHandler;
import com.github.kagkarlsson.scheduler.task.Task;
import com.github.kagkarlsson.scheduler.task.TaskDescriptor;
import dev.biribiri.elysium.federation.http.HostBusyException;
import dev.biribiri.elysium.federation.signature.ActivityDocuments;
import dev.biribiri.elysium.federation.signature.DocumentFetchException;
import dev.biribiri.elysium.content.QuoteService;
import dev.biribiri.elysium.content.RemoteStatuses;
import dev.biribiri.elysium.jobs.Jobs;
import dev.biribiri.elysium.moderation.DomainBlocks;
import dev.biribiri.elysium.jobs.TemporaryJobFailure;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * Carries out a {@code Delete} that can't be shown to come from its actor, once the object's own server says the object is
 * gone. That's how a {@code Delete} is checked when it's forwarded and its origin doesn't serve it, as Mastodon doesn't, and
 * when its signature can't be checked because its actor's key went with the actor. Nothing in the {@code Delete} is trusted,
 * since the object's server is what decides.
 */
@Component
class DeletionChecks {

    static final TaskDescriptor<DeletionCheckJob> TASK = TaskDescriptor.of("deletion-check", DeletionCheckJob.class);

    private static final Logger log = LoggerFactory.getLogger(DeletionChecks.class);

    private final SchedulerClient scheduler;
    private final ActivityDocuments documents;
    private final DomainBlocks blocks;
    private final Deletions deletions;
    private final RemoteStatuses statuses;
    private final TargetFetchTurns turns;
    private final QuoteService quotes;

    DeletionChecks(
            SchedulerClient scheduler,
            ActivityDocuments documents,
            DomainBlocks blocks,
            Deletions deletions,
            RemoteStatuses statuses,
            TargetFetchTurns turns,
            QuoteService quotes) {
        this.quotes = quotes;
        this.scheduler = scheduler;
        this.documents = documents;
        this.blocks = blocks;
        this.deletions = deletions;
        this.statuses = statuses;
        this.turns = turns;
    }

    /**
     * Queues a check, unless one for the same object is already queued.
     *
     * @param object an object on the actor's server, which is charged for the fetch, since it's the actor's own
     */
    void queue(URI object, URI actor) {
        queue(object, actor, Instant.now().truncatedTo(ChronoUnit.MICROS), TargetFetchTurns.senderOf(actor));
    }

    /**
     * @param queuedAt when the {@code Delete} arrived, for one that has already waited in another job, so that retries are
     *                 timed from then
     * @param sender   who {@link TargetFetchTurns} charges for the fetch, or null if that isn't known
     */
    void queue(URI object, URI actor, Instant queuedAt, @Nullable String sender) {
        Jobs.schedule(scheduler, TASK, new DeletionCheckJob(object.toString(), actor.toString(), queuedAt, null, sender),
                "deletion-check", object.toString(), actor.toString());
    }

    @Bean
    static Task<DeletionCheckJob> deletionCheck(ObjectProvider<DeletionChecks> deletionChecks) {
        return Jobs.task(TASK, job -> deletionChecks.getObject().run(job));
    }

    /**
     * Runs {@link #confirm} once the object's host has a turn in {@link TargetFetchTurns}, since the object comes from
     * whoever sent the {@code Delete}.
     *
     * @return what to do with the job, which is to wait for its turn if it hasn't come yet
     */
    CompletionHandler<DeletionCheckJob> run(DeletionCheckJob job) {
        var object = URI.create(job.objectId());
        // confirm checks again, but a blocked host shouldn't use up turns or wait for one.
        if (blocks.isBlocked(object.getHost())) {
            return Jobs.done();
        }
        var now = Instant.now();
        var turn = turns.take(object, job.sender(), job.turn(), now);
        if (turn.isEmpty()) {
            log.debug("Ignoring a Delete of {}, since too many fetches are waiting for its server", object);
            return Jobs.done();
        }
        if (turn.get().isAfter(now)) {
            return Jobs.waitUntil(turn.get(), job.withTurn(turn.get()));
        }
        try {
            confirm(object, URI.create(job.actorId()));
        } catch (HostBusyException e) {
            return Jobs.waitForHost(job, job::withTurn);
        }
        return Jobs.done();
    }

    /**
     * Fetches the object, and deletes it here if its server says it's gone, with a {@code Tombstone}, or with a 404 or a 410
     * for the actor or for a status that anyone could see. This has to be called with no transaction open, because it waits
     * on another server.
     *
     * @param object an object on the actor's server
     * @throws TemporaryJobFailure if the object's server couldn't be reached, which is worth trying again
     */
    void confirm(URI object, URI actor) {
        // A block can have been added since this was queued.
        if (blocks.isBlocked(object.getHost())) {
            return;
        }
        try {
            var document = documents.fetch(object);
            var isTombstone = ActivityJson.types(document.path("type")).contains("Tombstone")
                    && object.toString().equals(ActivityJson.text(document.path("id")));
            if (!isTombstone) {
                log.debug("Ignoring a Delete of {}, which its server still serves", object);
                return;
            }
        } catch (DocumentFetchException e) {
            if (e.isTemporary()) {
                throw new TemporaryJobFailure(e.getMessage(), e);
            }
            if (!e.isGone()) {
                log.debug("Ignoring a Delete of {}, which couldn't be checked: {}", object, e.getMessage());
                return;
            }
            // Servers such as Mastodon answer the instance actor with a 404 for a followers-only status too, so that only
            // shows a status is gone if anyone could have fetched it. Otherwise anyone could forward a Delete of one.
            // A QuoteAuthorization is named in its quote, so saying it's gone tells nobody anything.
            if (!object.equals(actor) && !statuses.isPublicRemote(object, actor) && !quotes.isKnownApproval(object)) {
                log.debug("Ignoring a Delete of {}, which its server might only be hiding", object);
                return;
            }
        }
        deletions.apply(object, actor);
    }
}
