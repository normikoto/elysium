package dev.biribiri.elysium.auth;

/**
 * A request's bearer token is missing, unknown, expired, or revoked, or its account or sign-up no longer exists. Most
 * endpoints never see this, since Spring Security refuses such tokens first, so it's only for one that reads its own token.
 */
public class InvalidAccessTokenException extends RuntimeException {

    public InvalidAccessTokenException() {
        // Mastodon's message for a token that doesn't work.
        super("The access token is invalid");
    }
}
