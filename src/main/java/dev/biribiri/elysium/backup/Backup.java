package dev.biribiri.elysium.backup;

import java.time.Instant;
import java.util.UUID;

/**
 * @param processedNumber how many posts have been written to it so far
 * @param fileSize        in bytes, or 0 until it's complete
 */
public record Backup(UUID id, BackupState state, int processedNumber, long fileSize, Instant createdAt) {

    /**
     * Where its owner downloads it, once they're logged in to the website, relative to the server's base URL.
     */
    public String path() {
        return Backups.PATH + "/" + id;
    }

    public boolean isComplete() {
        return state == BackupState.COMPLETE;
    }
}
