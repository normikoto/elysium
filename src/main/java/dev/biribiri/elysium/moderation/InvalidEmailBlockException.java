package dev.biribiri.elysium.moderation;

/**
 * A block on an email provider or address can't be saved as requested. The message is written to be shown to the admin.
 */
public class InvalidEmailBlockException extends RuntimeException {

    InvalidEmailBlockException(String message) {
        super(message);
    }
}
