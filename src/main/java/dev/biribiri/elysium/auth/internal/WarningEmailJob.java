package dev.biribiri.elysium.auth.internal;

import dev.biribiri.elysium.jobs.QueuedJob;

import java.time.Instant;
import java.util.UUID;

/**
 * Sends one email about a warning.
 *
 * @param recipientId the account to email, which is a member of staff for a new appeal
 */
record WarningEmailJob(Kind kind, UUID warningId, UUID recipientId, Instant queuedAt) implements QueuedJob {

    enum Kind {
        WARNING, APPEAL_FILED, APPEAL_DECIDED
    }
}
