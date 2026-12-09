package dev.biribiri.elysium.auth.internal;

import org.springframework.security.oauth2.server.resource.introspection.BadOpaqueTokenException;

/**
 * A user token whose account can't use it for now: one issued by {@code POST /api/v1/accounts} for an account that's still a
 * pending sign-up, or one for an account whose logins an admin has disabled. Mastodon answers 403 with these messages, and apps
 * show a waiting screen while they get it, rather than logging out as they would on a 401.
 */
class UnusableLoginTokenException extends BadOpaqueTokenException {

    static final String UNCONFIRMED = "Your login is missing a confirmed e-mail address";
    static final String AWAITING_APPROVAL = "Your login is currently pending approval";
    static final String DISABLED = "Your login is currently disabled";

    private UnusableLoginTokenException(String message) {
        super(message);
    }

    static UnusableLoginTokenException pending(SignUps.Waiting waiting) {
        return new UnusableLoginTokenException(waiting == SignUps.Waiting.FOR_APPROVAL ? AWAITING_APPROVAL : UNCONFIRMED);
    }

    static UnusableLoginTokenException disabled() {
        return new UnusableLoginTokenException(DISABLED);
    }
}
