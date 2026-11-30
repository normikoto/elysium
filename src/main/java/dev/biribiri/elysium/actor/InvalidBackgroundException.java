package dev.biribiri.elysium.actor;

/**
 * The server's background can't be set to an upload, for a reason an admin can be shown.
 */
public class InvalidBackgroundException extends RuntimeException {

    public InvalidBackgroundException(String message) {
        super(message);
    }
}
