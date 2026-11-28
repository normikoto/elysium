package dev.biribiri.elysium.activitypub.inbound;

import dev.biribiri.elysium.jobs.QueuedJob;
import org.jspecify.annotations.Nullable;

import java.time.Instant;

/**
 * Checks with the object's server that a {@code Delete} is true, through {@link DeletionChecks}.
 *
 * @param objectId the deleted object, which is where it's fetched from
 * @param actorId  the {@code Delete}'s actor, which a status has to be by to be removed
 * @param turn     the turn {@link TargetFetchTurns} gave it to fetch the object, or null if it hasn't waited for one
 * @param sender   who {@link TargetFetchTurns} charges for the fetch, or null for a job queued before senders were counted
 */
record DeletionCheckJob(String objectId, String actorId, Instant queuedAt, @Nullable Instant turn, @Nullable String sender)
        implements QueuedJob {

    DeletionCheckJob withTurn(Instant turn) {
        return new DeletionCheckJob(objectId, actorId, queuedAt, turn, sender);
    }
}
