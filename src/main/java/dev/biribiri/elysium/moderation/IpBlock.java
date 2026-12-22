package dev.biribiri.elysium.moderation;

import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.Locale;
import java.util.UUID;

/**
 * Addresses that an admin keeps off this server, or keeps from signing up.
 *
 * @param comment   a note for admins, empty if there's none
 * @param expiresAt when it stops applying, or null for never
 */
public record IpBlock(
        UUID id, IpRange range, Severity severity, String comment, Instant createdAt, @Nullable Instant expiresAt) {

    /**
     * Mastodon's severities, from the least strict.
     */
    public enum Severity {
        /** Sign-ups wait for an admin, whatever the registration mode, and even with an invite. */
        SIGN_UP_REQUIRES_APPROVAL,
        /** Nobody can sign up, even with an invite. */
        SIGN_UP_BLOCK,
        /** Every request is refused, including those from other servers. */
        NO_ACCESS;

        public String value() {
            return name().toLowerCase(Locale.ROOT);
        }

        /**
         * @throws InvalidIpBlockException for anything else, or null
         */
        public static Severity fromValue(@Nullable String value) {
            return switch (value) {
                case "sign_up_requires_approval" -> SIGN_UP_REQUIRES_APPROVAL;
                case "sign_up_block" -> SIGN_UP_BLOCK;
                case "no_access" -> NO_ACCESS;
                case null, default -> throw new InvalidIpBlockException(
                        "Severity has to be sign_up_requires_approval, sign_up_block, or no_access.");
            };
        }
    }

    boolean appliesAt(Instant now) {
        return expiresAt == null || expiresAt.isAfter(now);
    }
}
