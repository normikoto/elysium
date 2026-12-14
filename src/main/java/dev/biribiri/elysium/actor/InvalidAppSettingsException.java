package dev.biribiri.elysium.actor;

/**
 * App settings that can't be saved. The message says why, for whoever sent them.
 */
public class InvalidAppSettingsException extends RuntimeException {

    public InvalidAppSettingsException(String message) {
        super(message);
    }
}
