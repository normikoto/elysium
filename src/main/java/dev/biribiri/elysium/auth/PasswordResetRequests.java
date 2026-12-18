package dev.biribiri.elysium.auth;

import jakarta.servlet.http.HttpServletRequest;
import org.jspecify.annotations.Nullable;

/**
 * Emails a link to reset a forgotten password, through Pleroma's {@code POST /auth/password}, which pleroma-fe's
 * "forgot password" page calls. It answers the same whether or not the address belongs to an account, and sends nothing
 * when the server can't send email.
 */
public interface PasswordResetRequests {

    /**
     * Sends the link in the background, so that how long this takes doesn't say whether the address has an account.
     *
     * @param email the address, which may be missing or invalid, since that has the same answer as an unknown one
     * @throws PasswordResetLimitException if too many requests came from the request's address
     */
    void request(HttpServletRequest request, @Nullable String email);
}
