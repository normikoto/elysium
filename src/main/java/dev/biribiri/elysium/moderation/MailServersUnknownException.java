package dev.biribiri.elysium.moderation;

/**
 * DNS didn't say which servers receive a domain's email, so whether it's blocked can't be decided. It can be tried again
 * later.
 */
public class MailServersUnknownException extends RuntimeException {

    public MailServersUnknownException(String message, Throwable cause) {
        super(message, cause);
    }
}
