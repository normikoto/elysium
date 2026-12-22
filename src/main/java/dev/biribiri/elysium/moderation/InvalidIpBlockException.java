package dev.biribiri.elysium.moderation;

/**
 * An IP block can't be saved as requested. The message is written to be shown to the admin.
 */
public class InvalidIpBlockException extends RuntimeException {

    InvalidIpBlockException(String message) {
        super(message);
    }
}
