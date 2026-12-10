package dev.biribiri.elysium.actor;

/**
 * The server's name, short description, icon, or thumbnail can't be set as asked, for a reason an admin can be shown.
 */
public class InvalidBrandingException extends RuntimeException {

    public InvalidBrandingException(String message) {
        super(message);
    }
}
