package dev.biribiri.elysium.moderation;

/**
 * An allow can't be saved as requested. The message is written to be shown to the admin.
 */
public class InvalidDomainAllowException extends RuntimeException {

    /**
     * For a domain that {@link DomainName#parse} refused, whose messages are written for either.
     */
    InvalidDomainAllowException(InvalidDomainBlockException cause) {
        super(cause.getMessage(), cause);
    }
}
