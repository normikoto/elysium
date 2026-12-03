package dev.biribiri.elysium.timeline;

/**
 * Thrown when another request changes a marker while this one is saving it. The API answers it with a 409, as Mastodon
 * does, and the client can try again.
 */
public class MarkerConflictException extends RuntimeException {
    public MarkerConflictException() {
        super("Conflict during update, please try again");
    }
}
