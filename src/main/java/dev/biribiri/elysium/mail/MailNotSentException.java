package dev.biribiri.elysium.mail;

import org.jspecify.annotations.Nullable;

/**
 * Thrown when an email couldn't be sent.
 */
public class MailNotSentException extends RuntimeException {

    public MailNotSentException(String message, @Nullable Throwable cause) {
        super(message, cause);
    }
}
