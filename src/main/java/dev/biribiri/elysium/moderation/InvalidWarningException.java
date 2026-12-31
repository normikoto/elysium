package dev.biribiri.elysium.moderation;

/**
 * A warning or an appeal can't be saved as asked. The message is written to be shown to whoever wrote it.
 */
public class InvalidWarningException extends RuntimeException {

    public InvalidWarningException(String message) {
        super(message);
    }
}
