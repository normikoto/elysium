package dev.biribiri.elysium.notification;

import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Notifications that Mastodon's grouped notifications API shows as one, such as the favourites of one status.
 *
 * @param pageMinId                the oldest of the group's notifications in the page it was found in, or null for a
 *                                 group found on its own
 * @param pageMaxId                the newest of them, or null for a group found on its own
 * @param latestPageNotificationAt when the newest of them was made, or null for a group found on its own
 * @param sampleAccountIds         a few of the accounts behind the notifications, most recent first
 */
public record NotificationGroup(
        String groupKey, long notificationsCount, String type, long mostRecentNotificationId,
        @Nullable Long pageMinId, @Nullable Long pageMaxId, @Nullable Instant latestPageNotificationAt,
        List<UUID> sampleAccountIds, @Nullable UUID statusId, long paginationId, @Nullable UUID reportId,
        @Nullable UUID severanceId, @Nullable UUID warningId) {
}
