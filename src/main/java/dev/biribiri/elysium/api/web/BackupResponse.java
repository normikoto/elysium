package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.actor.InstanceProperties;
import dev.biribiri.elysium.backup.Backup;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

/**
 * Pleroma's Backup entity.
 */
@Schema(name = "Backup")
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
record BackupResponse(
        String id,
        String contentType,
        @Schema(description = """
                Where the user can download it in a browser, which needs them to log in to the website. Null until it's \
                complete.""")
        @Nullable String url,
        @Schema(description = "In bytes, or 0 until it's complete.")
        long fileSize,
        @Schema(description = "Whether it's complete.")
        boolean processed,
        @Schema(allowableValues = {"pending", "running", "complete", "failed"})
        String state,
        @Schema(description = "How many posts have been written to it so far.")
        int processedNumber,
        String insertedAt) {

    static BackupResponse from(Backup backup, InstanceProperties instance) {
        return new BackupResponse(
                backup.id().toString(),
                "application/zip",
                backup.isComplete() ? instance.resolve(backup.path()).toString() : null,
                backup.fileSize(),
                backup.isComplete(),
                backup.state().key(),
                backup.processedNumber(),
                ApiTimestamps.format(backup.createdAt()));
    }
}
