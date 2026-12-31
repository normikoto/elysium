package dev.biribiri.elysium.auth.internal;

/**
 * A role can't be saved or deleted as requested. The message is written to be shown to whoever asked.
 */
class InvalidRoleException extends RuntimeException {

    InvalidRoleException(String message) {
        super(message);
    }
}
