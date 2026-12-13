package dev.biribiri.elysium.actor;

/**
 * The server's name, description, icon, or thumbnail can't be set as asked, for a reason an admin can be shown.
 */
public class InvalidBrandingException extends RuntimeException {

    public InvalidBrandingException(String message) {
        super(message);
    }
}
