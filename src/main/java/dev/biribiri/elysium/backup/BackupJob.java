package dev.biribiri.elysium.backup;

import dev.biribiri.elysium.jobs.QueuedJob;

import java.time.Instant;
import java.util.UUID;

/**
 * Makes a backup's archive.
 */
record BackupJob(UUID backupId, Instant queuedAt) implements QueuedJob {

    /**
     * The job as it's queued again while the account is suspended. Retries are timed from queuedAt, so the first failure
     * after a long suspension would otherwise be the last.
     */
    BackupJob requeued() {
        return new BackupJob(backupId, Instant.now());
    }
}
