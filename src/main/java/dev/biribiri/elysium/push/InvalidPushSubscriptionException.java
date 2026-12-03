package dev.biribiri.elysium.push;

/**
 * Thrown when a client's Web Push subscription is missing something or has a malformed key. The message says which part,
 * for the client to be told.
 */
public class InvalidPushSubscriptionException extends RuntimeException {

    public InvalidPushSubscriptionException(String message) {
        super(message);
    }
}
