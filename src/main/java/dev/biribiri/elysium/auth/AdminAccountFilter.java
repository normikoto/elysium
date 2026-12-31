package dev.biribiri.elysium.auth;

import org.jspecify.annotations.Nullable;

import java.util.Set;

/**
 * Which accounts an admin lists, as Mastodon's admin API filters them. Deleted accounts are never listed. Pending sign-ups
 * are listed instead of accounts with {@link Status#PENDING}, and only then.
 *
 * @param local          only local accounts, if true, and only remote ones, if false. Null for both.
 * @param staffOnly      whether to only list accounts whose role has permissions
 * @param roleIds        only local accounts with one of these roles, where {@link Role#USER_ID} is those without one, or empty
 *                       for any account
 * @param usernamePrefix only accounts whose username starts with this, ignoring case, or null
 * @param displayName    only accounts whose display name contains this, ignoring case, or null
 * @param domain         only accounts whose actor URL is on this domain, or null
 * @param email          only accounts with this email address, ignoring case, or null
 */
public record AdminAccountFilter(
        @Nullable Boolean local,
        Status status,
        boolean staffOnly,
        Set<String> roleIds,
        @Nullable String usernamePrefix,
        @Nullable String displayName,
        @Nullable String domain,
        @Nullable String email
) {

    /**
     * Mastodon's account statuses, which overlap: a limited account can also be disabled.
     */
    public enum Status {
        ANY,
        /**
         * Not suspended, disabled, or limited.
         */
        ACTIVE,
        /**
         * Sign-ups that confirmed their address and wait for an admin, which aren't accounts yet.
         */
        PENDING,
        /**
         * Local accounts whose logins an admin has disabled.
         */
        DISABLED,
        /**
         * Accounts whose media an admin has marked sensitive.
         */
        SENSITIZED,
        /**
         * Limited by an admin, or by a limit on their server.
         */
        SILENCED,
        SUSPENDED
    }
}
