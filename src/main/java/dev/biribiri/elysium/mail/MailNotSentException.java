package dev.biribiri.elysium.mail;

import org.jspecify.annotations.Nullable;

public class MailNotSentException extends RuntimeException {

    public MailNotSentException(String message, @Nullable Throwable cause) {
        super(message, cause);
    }
}
