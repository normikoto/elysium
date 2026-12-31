package dev.biribiri.elysium.auth.internal;

import dev.biribiri.elysium.moderation.AccountWarning;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * Says what a warning was for in the same words in emails and on pages.
 */
final class WarningWording {

    private static final DateTimeFormatter TIME =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'", Locale.ROOT).withZone(ZoneOffset.UTC);

    private WarningWording() {
    }

    /**
     * A sentence to the account's owner.
     */
    static String describe(AccountWarning warning) {
        var publishedAt = warning.statusPublishedAt();
        return switch (warning.action()) {
            case NONE -> "You were given a warning. Nothing else was done to your account.";
            case DISABLE -> "Your account was disabled, so you can't log in. Your profile and posts are still public.";
            case DELETE_STATUSES -> publishedAt == null
                    ? "One of your posts was removed."
                    : "Your post from " + format(publishedAt) + " was removed.";
            case SENSITIVE -> "Media in your new and edited posts is now marked as sensitive.";
            case SILENCE -> "Your account was limited, so it's hidden from people who don't follow you.";
            case SUSPEND -> "Your account was suspended, so you can't log in, and your profile and posts are hidden.";
        };
    }

    /**
     * A few words for staff.
     */
    static String label(AccountWarning warning) {
        return switch (warning.action()) {
            case NONE -> "Warned";
            case DISABLE -> "Login disabled";
            case DELETE_STATUSES -> "Post removed";
            case SENSITIVE -> "Media marked sensitive";
            case SILENCE -> "Limited";
            case SUSPEND -> "Suspended";
        };
    }

    static String format(Instant time) {
        return TIME.format(time);
    }
}
