package dev.biribiri.elysium.auth;

/**
 * Nobody can sign up this way right now: sign-ups need an invite, the server's first account has to come from the
 * command line, or an IP block stops sign-ups from their address.
 */
public class SignUpRefusedException extends RuntimeException {

    public SignUpRefusedException() {
        // Mastodon's message for registrations that are closed.
        super("This action is not allowed");
    }
}
