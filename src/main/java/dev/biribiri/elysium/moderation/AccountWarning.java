package dev.biribiri.elysium.moderation;

import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * A warning from staff to a local account.
 *
 * @param issuedBy          who sent it, or null once their account is gone
 * @param text              plain text, empty if staff wrote nothing
 * @param statusIds         the statuses it's about, which can be gone, or null if it isn't about any
 * @param statusPublishedAt when the status that was removed was posted, or null if none was
 * @param appeal            null unless the account appealed
 */
public record AccountWarning(UUID id, UUID targetId, @Nullable UUID issuedBy, WarningAction action, String text,
                             @Nullable List<UUID> statusIds, @Nullable Instant statusPublishedAt, Instant createdAt,
                             @Nullable WarningAppeal appeal) {

    /**
     * How long an account can appeal for, as on Mastodon.
     */
    public static final Duration APPEAL_WINDOW = Duration.ofDays(20);

    public Instant appealableUntil() {
        return createdAt.plus(APPEAL_WINDOW);
    }

    public boolean isAppealable(Instant now) {
        return appeal == null && now.isBefore(appealableUntil());
    }
}
