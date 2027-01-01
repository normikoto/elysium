package dev.biribiri.elysium.api.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import dev.biribiri.elysium.notification.NotificationGroup;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

import java.util.List;

/**
 * Mastodon's NotificationGroup entity.
 */
@Schema(name = "NotificationGroup")
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
record NotificationGroupResponse(
        String groupKey,
        long notificationsCount,
        String type,
        String mostRecentNotificationId,
        @Nullable String pageMinId,
        @Nullable String pageMaxId,
        @Nullable String latestPageNotificationAt,
        List<String> sampleAccountIds,
        @Nullable String statusId,
        @Nullable ReportResponse report,
        @Nullable SeveranceEventResponse event,
        @Nullable AccountWarningResponse moderationWarning) {
    static NotificationGroupResponse from(NotificationGroup group, List<String> accounts, @Nullable ReportResponse report,
                                          @Nullable SeveranceEventResponse event,
                                          @Nullable AccountWarningResponse warning) {
        return new NotificationGroupResponse(group.groupKey(), group.notificationsCount(), group.type(),
                Long.toString(group.mostRecentNotificationId()), group.pageMinId() == null ? null : group.pageMinId().toString(),
                group.pageMaxId() == null ? null : group.pageMaxId().toString(),
                group.latestPageNotificationAt() == null ? null : ApiTimestamps.format(group.latestPageNotificationAt()),
                accounts, group.statusId() == null ? null : group.statusId().toString(), report, event, warning);
    }
}
