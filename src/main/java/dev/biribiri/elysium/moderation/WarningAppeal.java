package dev.biribiri.elysium.moderation;

import org.jspecify.annotations.Nullable;

import java.time.Instant;

/**
 * What an account said against a warning.
 *
 * @param text     plain text
 * @param approved what staff decided, or null while it waits for them
 */
public record WarningAppeal(String text, Instant createdAt, @Nullable Boolean approved) {

    public boolean isPending() {
        return approved == null;
    }

    /**
     * Mastodon's name for how far along it is.
     */
    public String state() {
        if (approved == null) {
            return "pending";
        }
        return approved ? "approved" : "rejected";
    }
}
