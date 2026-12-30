package dev.biribiri.elysium.backup.internal;

import dev.biribiri.elysium.actor.ActorDataRemoval;
import dev.biribiri.elysium.backup.Backups;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Removes deleted accounts' backups.
 */
@Component
class BackupRemoval implements ActorDataRemoval {

    private final Backups backups;

    BackupRemoval(Backups backups) {
        this.backups = backups;
    }

    @Override
    public void removeForDeleted(UUID actorId) {
        backups.removeFor(actorId);
    }

    /**
     * Only local accounts have backups.
     */
    @Override
    public void removeForDomain(String domain) {
    }
}
