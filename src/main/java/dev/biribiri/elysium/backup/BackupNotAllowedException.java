package dev.biribiri.elysium.backup;

/**
 * An account can't start a backup yet. The message says why, for the account's owner.
 */
public class BackupNotAllowedException extends RuntimeException {

    public BackupNotAllowedException(String message) {
        super(message);
    }
}
