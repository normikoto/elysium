package dev.biribiri.elysium.content;

/**
 * Thrown when a bookmark folder breaks a validation rule. The message is safe to show to the client.
 */
public class InvalidBookmarkFolderException extends RuntimeException {

    InvalidBookmarkFolderException(String message) {
        super(message);
    }
}
