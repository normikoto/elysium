package dev.biribiri.elysium.translation;

/**
 * The provider couldn't be reached, refused the request, or is over its quota. Trying again later may work.
 */
public class TranslationUnavailableException extends RuntimeException {

    public TranslationUnavailableException(Throwable cause) {
        super("The translation service isn't available", cause);
    }
}
