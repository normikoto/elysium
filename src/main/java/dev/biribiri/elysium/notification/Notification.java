package dev.biribiri.elysium.notification;

import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.UUID;

/**
 * @param reportId   the report an {@code admin.report} is about, or null
 * @param reactionId the reaction a {@code pleroma:emoji_reaction} is about, or null
 * @param targetId   the account that the {@code accountId} of a {@code move} moved to, or null
 * @param severanceId what a {@code severed_relationships} is about, or null
 * @param warningId  the warning a {@code moderation_warning} is about, or null
 * @param seen       whether it was marked as seen on its own, which a notification at or before the notifications marker
 *                   is whether or not it was
 */
public record Notification(long id, String type, Instant createdAt, UUID accountId, @Nullable UUID statusId,
                           @Nullable String groupKey, @Nullable UUID reportId, @Nullable UUID reactionId,
                           @Nullable UUID targetId, @Nullable UUID severanceId, @Nullable UUID warningId,
                           boolean seen) {

    /**
     * Pleroma's name for it, which clients that show reactions look for.
     */
    public static final String REACTION = "pleroma:emoji_reaction";
}
