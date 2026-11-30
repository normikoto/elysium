package dev.biribiri.elysium.federation.media;

import dev.biribiri.elysium.jobs.QueuedJob;

import java.time.Instant;
import java.util.UUID;

/**
 * Downloads one of another server's attachments, through {@link MediaDownloads}.
 */
record MediaDownloadJob(UUID attachmentId, Instant queuedAt) implements QueuedJob {
}
