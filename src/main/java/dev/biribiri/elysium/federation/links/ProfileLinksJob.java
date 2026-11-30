package dev.biribiri.elysium.federation.links;

import dev.biribiri.elysium.jobs.QueuedJob;

import java.time.Instant;
import java.util.UUID;

/**
 * Checks the links in an account's profile fields.
 */
record ProfileLinksJob(UUID actorId, Instant queuedAt) implements QueuedJob {
}
