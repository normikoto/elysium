package dev.biribiri.elysium.backup;

import java.util.Locale;

/**
 * How far a backup has got, named as Pleroma's API names it.
 */
public enum BackupState {
    PENDING,
    RUNNING,
    COMPLETE,
    FAILED;

    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }
}
