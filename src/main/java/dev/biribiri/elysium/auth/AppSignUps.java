package dev.biribiri.elysium.auth;

import jakarta.servlet.http.HttpServletRequest;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.Set;

/**
 * Signs people up from an app, through Mastodon's {@code POST /api/v1/accounts}, and sends their confirmation emails
 * again. It follows the sign-up page's rules, and
 * answers with a token for the new account, which only starts working once the account exists: see
 * {@code SignUpTokens}.
 */
public interface AppSignUps {

    /**
     * @param applicationId the application whose token made the request, which gets the new account's token
     * @throws SignUpRefusedException     if sign-ups without an invite are closed, no account exists yet, or an
     *                                    IP block stops sign-ups from this address
     * @throws InvalidSignUpException     if a field is invalid, the username or address is taken, or the invite doesn't
     *                                    work
     * @throws SignUpLimitException       if the request's address has signed up too often
     * @throws SignUpUnavailableException if the server is too busy, or couldn't send the email to confirm the address
     */
    SignedUp signUp(HttpServletRequest request, String applicationId, Form form);

    /**
     * Emails a new link to confirm a sign-up's address, through Mastodon's {@code POST /api/v1/emails/confirmations}, to a new
     * address if one's given. The earlier link stops working, and the new one expires when it would have. The sign-up is
     * the one whose token the request carries, which Spring Security doesn't check for this endpoint, since it refuses
     * tokens of sign-ups.
     *
     * @param email the address to use from now on, or null to keep the one the sign-up gave
     * @throws InvalidAccessTokenException  if the request's token doesn't work, or its sign-up expired or was removed
     * @throws ConfirmationRefusedException if the token has no user, or its account or sign-up isn't waiting for an address
     *                                      to be confirmed
     * @throws InvalidSignUpException       if the address is invalid or taken
     * @throws SignUpLimitException         if the sign-up has asked for too many emails, or, with an address, the request's
     *                                      address has signed up too often
     * @throws SignUpUnavailableException   if the email couldn't be sent, in which case the earlier link and address stay
     */
    void resendConfirmation(HttpServletRequest request, @Nullable String email);

    /**
     * What the person entered. Any of it can be null.
     *
     * @param agreement whether they accepted the server's rules
     */
    record Form(
            @Nullable String username,
            @Nullable String email,
            @Nullable String password,
            boolean agreement,
            @Nullable String reason,
            @Nullable String inviteCode) {

        @Override
        public String toString() {
            return "Form[username=" + username + "]";
        }
    }

    /**
     * The new account's token.
     */
    record SignedUp(String accessToken, Set<String> scopes, Instant createdAt) {

        @Override
        public String toString() {
            return "SignedUp[scopes=" + scopes + "]";
        }
    }
}
