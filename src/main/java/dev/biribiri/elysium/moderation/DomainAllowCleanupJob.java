package dev.biribiri.elysium.moderation;

import dev.biribiri.elysium.jobs.QueuedJob;

import java.time.Instant;

/**
 * Removes what's stored from servers that allowlist mode doesn't allow.
 */
record DomainAllowCleanupJob(Instant queuedAt) implements QueuedJob {
}
