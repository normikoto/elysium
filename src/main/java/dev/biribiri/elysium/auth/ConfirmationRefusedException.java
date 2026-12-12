package dev.biribiri.elysium.auth;

/**
 * A token that can't ask for its sign-up's confirmation email again, because it isn't the one an app got for a sign-up that's
 * still waiting for its address to be confirmed. The message is Mastodon's, which apps may show.
 */
public class ConfirmationRefusedException extends RuntimeException {

    private static final String NOT_SIGNING_UP_APP =
            "This method is only available to the application the user originally signed-up with";
    private static final String NOT_AWAITING_CONFIRMATION =
            "This method is only available while the e-mail is awaiting confirmation";

    private ConfirmationRefusedException(String message) {
        super(message);
    }

    /**
     * For a token with no user, which no sign-up can belong to.
     */
    public static ConfirmationRefusedException notSigningUpApp() {
        return new ConfirmationRefusedException(NOT_SIGNING_UP_APP);
    }

    /**
     * For a token whose account exists, or whose sign-up has already confirmed its address.
     */
    public static ConfirmationRefusedException notAwaitingConfirmation() {
        return new ConfirmationRefusedException(NOT_AWAITING_CONFIRMATION);
    }
}
