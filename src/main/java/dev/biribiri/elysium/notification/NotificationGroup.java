package dev.biribiri.elysium.notification;

import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record NotificationGroup(
        String groupKey, long notificationsCount, String type, UUID mostRecentNotificationId,
        @Nullable UUID pageMinId, @Nullable UUID pageMaxId, @Nullable Instant latestPageNotificationAt,
        List<UUID> sampleAccountIds, @Nullable UUID statusId, UUID paginationId, @Nullable UUID reportId) {
}
