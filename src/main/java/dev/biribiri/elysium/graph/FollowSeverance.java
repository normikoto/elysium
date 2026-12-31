package dev.biribiri.elysium.graph;

import java.time.Instant;
import java.util.Locale;
import java.util.UUID;

/**
 * Follows that a local account lost to a block or a suspension, rather than to anyone unfollowing. Requests to follow
 * that were still waiting aren't counted.
 *
 * @param targetName     the domain that was blocked, or the address of the account that was suspended
 * @param followersCount how many followers the account lost
 * @param followingCount how many accounts it no longer follows
 */
public record FollowSeverance(UUID id, Cause cause, String targetName, int followersCount, int followingCount,
                              Instant createdAt) {

    /**
     * What ended the follows. The names are Mastodon's in uppercase, so renaming one changes the API and the database.
     */
    public enum Cause {
        /** An admin suspended a server. */
        DOMAIN_BLOCK,
        /** The account blocked a server itself. */
        USER_DOMAIN_BLOCK,
        /** Someone who manages accounts suspended an account on another server. */
        ACCOUNT_SUSPENSION;

        /**
         * How the API and the database name it.
         */
        public String value() {
            return name().toLowerCase(Locale.ROOT);
        }

        /**
         * @throws IllegalArgumentException if no cause has this name
         */
        public static Cause fromValue(String value) {
            return valueOf(value.toUpperCase(Locale.ROOT));
        }
    }
}
